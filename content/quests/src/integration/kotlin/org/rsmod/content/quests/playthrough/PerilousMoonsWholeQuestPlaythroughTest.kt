@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.interfaces.bank.scripts.BankInvScript
import org.rsmod.content.interfaces.bank.scripts.BankOpenScript
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Perilous Moons from stage 0 to complete in one strict playthrough, on the real map with every live script:
 * - Walked: the only teleport is the start at the gates (where Twilight's Promise leaves a player). Every other move is
 *   the strict walker's, through the passages' own ops, or the game's own (a Moon's chamber, her kill's camp).
 * - No stage set: the requirements are met in the setup (Twilight's Promise marked done and the Wiki's levels), the
 *   rest moves by the quest's own talks, ops and kills.
 * - Items: the kit a player brings (the end game melee set and three anglerfish, put on piece by piece) and a bank
 *   stocked once in the setup ([KitBank], ordinary supplies only: anglerfish, a crush and a stab weapon). Every quest item
 *   comes from the quest: the building supplies and tools from the crates, the talismans from Jessamine, Nahta and the
 *   blacksmith, the ritual's paste, scales and tail gathered at the camps.
 * - The fights for real: the quest's Sulphur Nagua, then each Moon by RealFight (Attack clicked, food eaten, nothing
 *   refilled in a fight) with what a player does of their own against her ([BlueMoonRouteTest.Glyph],
 *   [BloodMoonRouteTest.Moves], [EclipseMoonRouteTest.Moves]); none of her health is held up (the route tests' hold is off, and
 *   each kill fails if it lifted her once). Their kits are the route tests' (Wiki, Moons of Peril/Strategies: the end
 *   game melee set), restocked at Cam Torum's bank before each Moon: this proves the quest can be finished, not that it
 *   can be done at its lowest levels.
 * - Each chapter has a chat closed part-way and a relog after its stage moves.
 * No pick in this quest is random (the search spot and the camps are fixed): nothing is pinned.
 *
 * Isolated, same-thread: the quest framework's registries and TransportPassages are global.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsWholeQuestPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`strict - perilous moons from the gates to the quest's end`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val scope = { checkNotNull(world) { "no game scope yet" } }
        fun varbit(name: String): VarBitType = cacheTypes.varbits.types.values.first { it.internalName == name }
        val bank = KitBank(STOCK, cacheTypes.invs[invs.bank], scope)
        val braziers = BlueMoonRouteTest.BRAZIERS.map { (at, name) -> at to varbit(name) }
        val moons =
            listOf(
                MoonFight(Moon.Blood, BloodMoonRouteTest.MAIN, varbit(BloodMoonRouteTest.SUBDUED), BloodMoonRouteTest.EAT_BELOW, BloodMoonRouteTest.MAX_TICKS) { s, script, npc ->
                    val moves = BloodMoonRouteTest.Moves(s, script, npc, hold = false)
                    Reactor(moves::react) { moves.floored }
                },
                // Her Glyph has no hold on her health.
                MoonFight(Moon.Blue, BlueMoonRouteTest.MAIN, varbit(BlueMoonRouteTest.SUBDUED), BlueMoonRouteTest.EAT_BELOW, BlueMoonRouteTest.MAX_TICKS) { s, script, npc ->
                    Reactor(BlueMoonRouteTest.Glyph(s, script, npc, braziers)::react) { 0 }
                },
                MoonFight(Moon.Eclipse, EclipseMoonRouteTest.MAIN, varbit(EclipseMoonRouteTest.SUBDUED), EclipseMoonRouteTest.EAT_BELOW, EclipseMoonRouteTest.MAX_TICKS) { s, script, npc ->
                    val moves = EclipseMoonRouteTest.Moves(s, script, npc, hold = false)
                    Reactor(moves::react) { moves.floored }
                },
            )
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class, ChildInjectorProbe::class, BankBooth::class, BankOpenScript::class, BankInvScript::class) {
                combat = true
                setup(bank)
                gates()
                camTorum()
                camps()
                talismans()
                search()
                ritual()
                moons(bank, moons, scope)
                end()
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * The requirements (Wiki Quest details: Twilight's Promise, 48 Slayer, 20 Hunter, Fishing and Runecrafting, 10
     * Construction), the kit worn, the bank stocked, the boss as the Wiki has her, the cast's world spawns, and the start
     * at the gates.
     */
    private fun PlaythroughBuilder.setup(bank: KitBank) {
        completeOtherQuest(CHILDREN_OF_THE_SUN)
        completeOtherQuest(TWILIGHTS_PROMISE)
        setLevel("slayer", 48)
        setLevel("hunter", 20)
        setLevel("fishing", 20)
        setLevel("runecrafting", 20)
        setLevel("construction", 10)
        // The Moons' route tests' setting: auto retaliate off, so a hit from afar never walks the player off the glyph.
        setVarp("option_nodef", 1)
        // The end game melee set (its 99s), worn piece by piece, and its three anglerfish.
        putOn(CombatGear.END_GAME_MELEE)
        with(bank) {
            ownWorn()
            stockBank()
        }
        server("the bosses as the Wiki has them, no prayer flicked for the player") { player ->
            player.setBossDifficulty(BossDifficulty.Normal)
            player.setBossAutoPrayer(false)
        }
        // Playthroughs load no world spawns: the quests' npcs.toml cast, staged at their spawns.
        for ((npc, at) in CAST) worldNpc(npc, at)
        standAt(ATTALA_GATES.translate(0, -1), teleport = true)
    }

    /** 0 -> 5: the start, the quest's Sulphur Nagua, back to Attala. */
    private fun PlaythroughBuilder.gates() {
        talk(BUILDERS_GATES_VIS, at = BUILDERS_GATES, options = listOf("Goodbye."))
        expectState(0)
        // The door at the surface below 5: Attala's lines, still outside.
        standAt(SURFACE_STAND)
        locOp(BOX, PASS, near = SURFACE, radius = 0, expectDialogue = true)
        expectNear(SURFACE_STAND, radius = 0, walkable = true)
        // The start closed before "Yes.": still 0.
        talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA_GATES)
        expectState(0)
        talk(ATTALA_VIS, at = ATTALA_GATES, options = listOf("Yes."))
        expectState(PerilousMoons.STARTED)
        relogHere()
        expectState(PerilousMoons.STARTED)
        talk(ZUMA_VIS, at = ZUMA_GATES)
        // No world spawn: their own Sulphur Nagua (the spec's pm_nagua) is there as they come near the spring.
        standAt(NAGUA_SPAWN.translate(-1, -1))
        // A relog beside her: she is back at once, and the fight below finds the game's own one or goes red.
        expectNpc(NAGUA, NAGUA_SPAWN, radius = 2)
        relogHere()
        fightToDeath(NAGUA, CombatStats.END_GAME, at = NAGUA_SPAWN, spawned = true)
        expectState(PerilousMoons.NAGUA_DEAD)
        relogHere()
        expectState(PerilousMoons.NAGUA_DEAD)
        // Back to Attala, closed before the builder's line on Jess: still 4, and it plays again.
        talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA_GATES)
        expectState(PerilousMoons.NAGUA_DEAD)
        talk(ATTALA_VIS, at = ATTALA_GATES)
        expectState(PerilousMoons.CAM_TORUM)
        relogHere()
        expectState(PerilousMoons.CAM_TORUM)
    }

    /** 5 -> 10: through the surface passage, Jessamine in Cam Torum, into the ruins, the murals. */
    private fun PlaythroughBuilder.camTorum() {
        standAt(SURFACE_STAND)
        locOp(BOX, PASS, near = SURFACE, radius = 0)
        expectState(PerilousMoons.CAM_TORUM_2)
        relogHere()
        expectState(PerilousMoons.CAM_TORUM_2)
        talkAndClose(JESS_VIS, closeAfter = 3, at = JESS_CAMTORUM)
        expectState(PerilousMoons.CAM_TORUM_2)
        // The menu comes back after her offer: every option read, then Goodbye.
        talk(
            JESS_VIS,
            at = JESS_CAMTORUM,
            options = listOf("Can I be of any help with the dig?", "How come the dwarves let you in?", "Goodbye."),
        )
        expectState(PerilousMoons.TO_NEYPOTZLI)
        relogHere()
        expectState(PerilousMoons.TO_NEYPOTZLI)
        standAt(RUINS_STAND)
        locOp(BOX, PASS, near = RUINS, radius = 0)
        expectState(PerilousMoons.MURALS)
        relogHere()
        expectState(PerilousMoons.MURALS)
        // Attala's mural closed before her last line, then heard; Zuma's.
        talkAndClose(ATTALA_VIS, closeAfter = 3, at = ATTALA)
        expectVarbit(MURALS_VAR, 0)
        talk(ATTALA_VIS, at = ATTALA)
        expectVarbit(MURALS_VAR, 1)
        talk(ZUMA_VIS, at = ZUMA)
        expectVarbit(MURALS_VAR, 2)
        talk(JESS_VIS, at = JESS)
        expectState(PerilousMoons.CAMPS)
        relogHere()
        expectState(PerilousMoons.CAMPS)
    }

    /** 10 -> 12: the crate's supplies, hammer and saw, each camp's stove; a corner passage opens with a supply held. */
    private fun PlaythroughBuilder.camps() {
        locOp(CAMP_CRATE, "Take-from", near = CRATE, radius = 0, expectDialogue = true)
        expectCarrying(SUPPLIES, 3)
        // Each camp's cavern by its passage: the ruins' south-west corner, then the caverns' own ways on.
        for ((i, camp) in CAMPS.withIndex()) {
            through(CAMP_WAYS[i])
            standAt(camp.stand)
            useOnLoc(SUPPLIES, STOVE, near = camp.stove)
            expectVarbit(camp.varbit, 1)
            // Counted at once: a relog straight after the first camp keeps it.
            if (i == 0) {
                relogHere()
                expectVarbit(camp.varbit, 1)
                expectState(PerilousMoons.CAMPS)
            }
        }
        expectState(PerilousMoons.CAMPS_BUILT)
        relogHere()
        expectState(PerilousMoons.CAMPS_BUILT)
        through(STREAM_TO_RUINS)
        talk(BUILDERS_VIS, at = BUILDERS)
    }

    /**
     * Through the Neypotzli passage at [at] (NeypotzliPassagesTest's table) as a player goes: walked to its stand, its
     * Pass-through, and on its landing. The strict walker takes stairs and ladders, not these, so each leg names them.
     */
    private fun PlaythroughBuilder.through(at: CoordGrid) {
        val p = NeypotzliPassagesTest.PASSAGES.single { it.at == at }
        standAt(p.stand)
        locOp(p.loc, PASS, near = p.at, radius = 0)
        expectNear(p.land, radius = 0, walkable = true)
    }

    /** 12 -> 17: Jessamine's talismans, Nahta's enchanting, the blacksmith's infusing, Attala told. */
    private fun PlaythroughBuilder.talismans() {
        // Closed on her "Thanks." line, before the menu: nothing changes; then every mural and Goodbye, still 12.
        talkAndClose(JESS_VIS, closeAfter = 2, at = JESS)
        expectState(PerilousMoons.CAMPS_BUILT)
        talk(JESS_VIS, at = JESS, options = MURALS)
        expectState(PerilousMoons.CAMPS_BUILT)
        talk(JESS_VIS, at = JESS, options = INSCRIPTION)
        expectState(PerilousMoons.NAHTA)
        expectCarrying("earth_talisman")
        expectCarrying("water_talisman")
        through(RUINS_TO_CAM_TORUM)
        talk(NAHTA_NPC, at = NAHTA, options = listOf("Actually, I've been sent by Attala.", "Okay, thanks for the help."))
        expectState(PerilousMoons.BLACKSMITH)
        relogHere()
        expectState(PerilousMoons.BLACKSMITH)
        talk(SMITH_NPC, at = SMITH, options = listOf("I need your help with these talismans.", "Can you help?"))
        expectState(PerilousMoons.SEARCH)
        expectCarrying(EARTH)
        expectCarrying(WATER)
        relogHere()
        expectState(PerilousMoons.SEARCH)
        through(RUINS)
        talk(ATTALA_VIS, at = ATTALA, options = listOf("Goodbye."))
        expectVarbit(RETURN_VAR, 1)
    }

    /** 17 -> 23: the talismans to the spot, Eyatlalli, Jessamine and Attala on to the ritual. */
    private fun PlaythroughBuilder.search() {
        heldOp(EARTH, "Locate")
        expectMessage("The talisman pulls you to the east.")
        through(RUINS_TO_STREAM)
        through(STREAM_TO_SHRINE)
        standAt(SPOT)
        // Eyatlalli's scene closed on its first page: 18, and Locate plays it again.
        heldOp(WATER, "Locate", expectDialogue = true, closeAt = CloseAt.AfterPages(1))
        expectState(PerilousMoons.EYATLALLI_FOUND)
        relogHere()
        expectState(PerilousMoons.EYATLALLI_FOUND)
        heldOp(WATER, "Locate", expectDialogue = true)
        expectState(PerilousMoons.SHAKING)
        relogHere()
        expectState(PerilousMoons.SHAKING)
        through(SHRINE_TO_STREAM)
        through(STREAM_TO_RUINS)
        // Jessamine closed after "Zuma did something": 21; Attala picks up there.
        talkAndClose(JESS_VIS, closeAfter = ZUMA_GONE_PAGE, at = JESS)
        expectState(PerilousMoons.SHAKING_3)
        relogHere()
        expectState(PerilousMoons.SHAKING_3)
        talk(ATTALA_VIS, at = ATTALA)
        expectState(PerilousMoons.RITUAL_ITEMS)
    }

    /** 23 -> 28: the Streambound camp's paste and scales, the Earthbound camp's tail, Eyatlalli's ritual. */
    private fun PlaythroughBuilder.ritual() {
        through(RUINS_TO_STREAM)
        locOp(SUPPLY_CRATE, "Take-from", near = STREAM_CRATE, options = listOf("Take herblore supplies."), expectDialogue = true)
        expectCarrying("pestle_and_mortar")
        locOp(SUPPLY_CRATE, "Take-from", near = STREAM_CRATE, options = listOf("Take fishing supplies."), expectDialogue = true)
        expectCarrying("knife")
        expectCarrying("big_net")
        locOp(SUPPLY_CRATE, "Take-from", near = STREAM_CRATE, options = listOf("Take hunting supplies."), expectDialogue = true)
        expectCarrying("rope")
        locOp("pmoon_grub_sapling", "Collect-from", near = STREAM_SAPLING)
        useOnHeld("pestle_and_mortar", "moonlight_grub")
        expectCarrying("moonlight_grub_paste")
        locOp("river_fishing_spot", "Fish", near = STREAM_FISHING)
        useOnHeld("knife", "bream_fish_raw")
        expectCarrying("pmoon_fish_scales")
        through(STREAM_TO_EARTH)
        locOp("pmoon_lizard_rock", "Trap", near = EARTH_ROCK)
        expectVarbit("pmoon_lizard_trap_set_1", 1)
        locOp("pmoon_lizard_bush", "Rustle", near = EARTH_BUSH)
        pickUp("raw_lizard", near = EARTH_TRAP, radius = 1, placeIfMissing = false)
        useOnHeld("knife", "raw_lizard")
        expectCarrying("pmoon_lizard_tail")
        through(EARTH_TO_RUINS)
        // "I have the items.", "Good. Arrange them...", the sun line, its box, then the tail line: the scales placed.
        talkAndClose(EYATLALLI_VIS, closeAfter = 5, at = EYATLALLI)
        expectState(PerilousMoons.SCALES_PLACED)
        relogHere()
        expectState(PerilousMoons.SCALES_PLACED)
        talk(EYATLALLI_VIS, at = EYATLALLI, options = RITUAL_MENU)
        expectState(PerilousMoons.TO_MOONS)
        for (obj in RITUAL) expectNotCarrying(obj)
        relogHere()
        expectState(PerilousMoons.TO_MOONS)
    }

    /**
     * 28: each Moon subdued, from Cam Torum's bank: the Blood Moon, the Blue Moon (the crush weapon worn at the bank) and
     * the Eclipse Moon (the stab weapon back). Each kill leaves the player in a camp (Wiki "Moons of Peril": the next one
     * along); each way to a door and back to the bank goes through its passages ([through]).
     */
    private fun PlaythroughBuilder.moons(bank: KitBank, moons: List<MoonFight>, world: () -> GameTestScope) {
        // The quest's own things go into the bank and stay there; the kit's food comes out, the set stays worn.
        through(RUINS_TO_CAM_TORUM)
        with(bank) {
            visit(
                BANK_TABLE,
                BANK_TABLE_AT,
                "the Blood Moon's food",
                radius = 0,
                carried = QUEST_LEFTOVERS,
                take = listOf(FOOD to TRIP_FOOD),
                leave = QUEST_LEFTOVERS.map { it.first },
                keepWorn = true,
            )
        }
        // The Blood Moon's door is in the Ancient Prison's cavern.
        through(RUINS)
        through(RUINS_TO_PRISON)
        through(BLOOD_DOOR)
        fightMoon(moons[0], MoonsOfPerilScript.EARTHBOUND_CAMP, world)
        through(EARTH_TO_RUINS)
        through(RUINS_TO_CAM_TORUM)
        with(bank) {
            visit(
                BANK_TABLE,
                BANK_TABLE_AT,
                "the Blue Moon's crush weapon and food",
                radius = 0,
                take = listOf(CRUSH to 1),
                toWear = listOf(CRUSH),
                takeAfter = listOf(FOOD to TRIP_FOOD),
                keepWorn = true,
            )
        }
        // The Blue Moon's door is in the Earthbound cavern; her kill with the Blood Moon's done: the Streambound camp.
        through(RUINS)
        through(RUINS_TO_EARTH)
        through(BLUE_DOOR)
        fightMoon(moons[1], MoonsOfPerilScript.STREAMBOUND_CAMP, world)
        through(STREAM_TO_RUINS)
        through(RUINS_TO_CAM_TORUM)
        with(bank) {
            visit(
                BANK_TABLE,
                BANK_TABLE_AT,
                "the Eclipse Moon's stab weapon and food",
                radius = 0,
                take = listOf(STAB to 1),
                toWear = listOf(STAB),
                takeAfter = listOf(FOOD to TRIP_FOOD),
                keepWorn = true,
            )
        }
        // The Eclipse Moon's door is in the Streambound cavern.
        through(RUINS)
        through(RUINS_TO_STREAM)
        through(ECLIPSE_DOOR)
        fightMoon(moons[2], MoonsOfPerilScript.STREAMBOUND_CAMP, world)
        expectState(PerilousMoons.TO_MOONS)
    }

    /** Into [moon]'s chamber by her statue, her kill, and the camp it leads to ([camp]). */
    private fun PlaythroughBuilder.fightMoon(moon: MoonFight, camp: CoordGrid, world: () -> GameTestScope) {
        val (antechamber, statue, statueAt, land) =
            when (moon.moon) {
                Moon.Blood -> Entry(BloodMoonRouteTest.ANTECHAMBER, BloodMoonRouteTest.STATUE, BloodMoonRouteTest.STATUE_AT, BloodMoonRouteTest.CHAMBER_LAND)
                Moon.Blue -> Entry(BlueMoonRouteTest.ANTECHAMBER, BlueMoonRouteTest.STATUE, BlueMoonRouteTest.STATUE_AT, BlueMoonRouteTest.CHAMBER_LAND)
                Moon.Eclipse -> Entry(EclipseMoonRouteTest.ANTECHAMBER, EclipseMoonRouteTest.STATUE, EclipseMoonRouteTest.STATUE_AT, EclipseMoonRouteTest.CHAMBER_LAND)
            }
        standAt(antechamber)
        locOp(statue, "Use", near = statueAt, radius = 0)
        expectNear(land, radius = 0, walkable = true)
        server("the ${moon.moon.label} killed as a player kills her: counted, subdued, and the player in the next camp") { player ->
            val scope = world()
            var boss: Npc? = null
            for (t in 1..SPAWN_TICKS) {
                boss = scope.npcRepo.findAll(ZoneKey.from(moon.moon.southWest), 2).firstOrNull { it.type.internalName == moon.main && it.hitpoints > 0 }
                if (boss != null) break
                scope.advance()
            }
            val npc = checkNotNull(boss) { "the ${moon.moon.label} never came at ${moon.moon.southWest}" }
            npc.infoProtocol = ShownNpcInfo
            val script = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }
            val kills = player.collectionLog.kills[moon.moon.kcName] ?: 0
            val reactor = moon.reactor(scope, script, npc)
            val fight = RealFight(scope, food = FOOD, react = reactor.react, eatBelow = moon.eatBelow)
            try {
                fight.fight(npc, null, maxTicks = moon.maxTicks)
            } finally {
                println("PM-WHOLE-MOON ${moon.moon.label}: ${fight.result}; food left ${player.inv.count(fight.obj(FOOD))}; hp ${player.hitpoints}")
            }
            // A plain kill: the route tests' hold on her health never lifted her here.
            check(reactor.floored() == 0) { "the ${moon.moon.label}'s health was held up ${reactor.floored()} times: the floor is on" }
            var waited = 0
            while (player.collectionLog.kills[moon.moon.kcName] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
            check(player.collectionLog.kills[moon.moon.kcName] == kills + 1) { "the ${moon.moon.label}'s kill didn't count: ${player.collectionLog.kills}" }
            check(player.vars[moon.subdued] == 1) { "the ${moon.moon.label} isn't subdued" }
            waited = 0
            while (player.coords != camp && waited++ < CAMP_TICKS) scope.advance()
            check(player.coords == camp) { "after the ${moon.moon.label}'s kill the player is at ${player.coords}, not $camp" }
        }
        relogHere()
        expectVarbit(checkNotNull(moon.subdued.internalName), 1)
    }

    /** 28 -> 36: Jessamine, Zuma and Eyatlalli; the end's talks closed part-way and a relog. */
    private fun PlaythroughBuilder.end() {
        through(STREAM_TO_RUINS)
        // Closed on Jessamine's first line: 30 already.
        talkAndClose(JESS_VIS, closeAfter = 1, at = JESS)
        expectState(PerilousMoons.MOONS_DONE)
        relogHere()
        expectState(PerilousMoons.MOONS_DONE)
        talk(ATTALA_VIS, at = ATTALA)
        talk(ZUMA_VIS, at = ZUMA)
        expectState(PerilousMoons.ZUMA_DONE)
        // Eyatlalli closed part-way: not complete, and her next talk completes it.
        talkAndClose(EYATLALLI_VIS, closeAfter = 2, at = EYATLALLI)
        expectState(PerilousMoons.ZUMA_DONE)
        relogHere()
        expectState(PerilousMoons.ZUMA_DONE)
        talk(EYATLALLI_VIS, at = EYATLALLI)
        expectComplete()
        relogHere()
        expectComplete()
    }

    /** One Moon's fight: her npc, her mark, how the player eats, and what they do of their own ([reactor]). */
    private class MoonFight(
        val moon: Moon,
        val main: String,
        val subdued: VarBitType,
        val eatBelow: Int,
        val maxTicks: Int,
        val reactor: (GameTestScope, MoonsOfPerilScript, Npc) -> Reactor,
    )

    /** What the player does each tick ([react], as RealFight takes it) and how often her health was held up. */
    private class Reactor(val react: (Npc) -> Boolean, val floored: () -> Int)

    /** A Moon's way in: her antechamber, her statue and where its Use lands. */
    private data class Entry(val antechamber: CoordGrid, val statue: String, val statueAt: CoordGrid, val land: CoordGrid)

    /** A camp: its varbit, its stove (the cache map's pmoon_range) and a tile beside it. */
    private data class Camp(val varbit: String, val stove: CoordGrid, val stand: CoordGrid)

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val PASS = "Pass-through"

        /** The Neypotzli passages walked (each its `at` in NeypotzliPassagesTest.PASSAGES). */
        val RUINS_TO_CAM_TORUM = CoordGrid(1439, 9612, 1)
        val RUINS_TO_PRISON = CoordGrid(1421, 9613, 1)
        val RUINS_TO_EARTH = CoordGrid(1421, 9650, 1)
        val RUINS_TO_STREAM = CoordGrid(1458, 9650, 1)
        val PRISON_TO_EARTH = CoordGrid(1345, 9590, 0)
        val EARTH_TO_STREAM = CoordGrid(1389, 9674, 0)
        val STREAM_TO_EARTH = CoordGrid(1521, 9720, 0)
        val EARTH_TO_RUINS = CoordGrid(1404, 9716, 0)
        val STREAM_TO_RUINS = CoordGrid(1480, 9667, 0)
        val STREAM_TO_SHRINE = CoordGrid(1527, 9670, 0)
        val SHRINE_TO_STREAM = CoordGrid(1512, 9597, 0)
        val BLOOD_DOOR = CoordGrid(1388, 9589, 0)
        val BLUE_DOOR = CoordGrid(1404, 9703, 0)
        val ECLIPSE_DOOR = CoordGrid(1509, 9673, 0)
        /** The way into each camp's cavern, in [CAMPS]' order: from the ruins, then from the camp before. */
        val CAMP_WAYS = listOf(RUINS_TO_PRISON, PRISON_TO_EARTH, EARTH_TO_STREAM)
        const val BOX = "pmoon_telebox"
        const val NAGUA = "pmoon_quest_nagua"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val JESS_VIS = "pmoon_jessica_vis"
        const val EYATLALLI_VIS = "pmoon_eyatlalli_vis"
        /**
         * Her menu at the ritual's end, every option read: six options, so the client shows four and "More...", and it
         * comes back at its first page after each answer; then Goodbye.
         */
        val RITUAL_MENU =
            listOf(
                "Could you remind me what your glyphs look like?",
                "What should I expect from the Blood Moon?",
                "What should I expect from the Blue Moon?",
                "What should I expect from the Eclipse Moon?",
                "More...",
                "Anything else I should know?",
                "More...",
                "Goodbye.",
            )
        const val BUILDERS_GATES_VIS = "pmoon_digsite_workers_plank_vis"
        const val BUILDERS_VIS = "pmoon_digsite_workers_noplank_vis"
        const val NAHTA_NPC = "cam_torum_shop_magic"
        const val SMITH_NPC = "cam_torum_shop_blacksmith"
        const val MURALS_VAR = "pmoon_murals_inspected"
        const val RETURN_VAR = "pmoon_talisman_return_dialogue"
        const val CAMP_CRATE = "pmoon_camp_supplies_3"
        const val SUPPLIES = "pmoon_camp_supplies"
        const val STOVE = "pmoon_range"
        const val SUPPLY_CRATE = "pmoon_supply_crate"
        const val EARTH = "infused_earth_talisman"
        const val WATER = "infused_water_talisman"
        val INSCRIPTION = listOf("What does the inscription say?", "What do we do now?")
        /** The camps-built menu's other options in order (the eastern one has its own menu), then Goodbye. */
        val MURALS =
            listOf(
                "What does the western mural depict?",
                "What does the eastern mural depict?",
                "Maybe we should focus on something else.",
                "What does the northern mural depict?",
                "Goodbye.",
            )
        val RITUAL = listOf("pmoon_fish_scales", "pmoon_lizard_tail", "moonlight_grub_paste")

        /** "Talking to Jessamine after meeting Eyatlalli" up to "Zuma did something..." (its 11th line). */
        const val ZUMA_GONE_PAGE = 11

        /** The gates (the quests' npcs.toml spawns) and the quest nagua's. */
        val ATTALA_GATES = CoordGrid(1435, 3124, 0)
        val ZUMA_GATES = CoordGrid(1434, 3124, 0)
        val BUILDERS_GATES = CoordGrid(1436, 3122, 0)
        val NAGUA_SPAWN = CoordGrid(1453, 3129, 0)

        /** The surface passage and the ruins' (loc_transports_hand.tsv pmoon_telebox rows). */
        val SURFACE = CoordGrid(1435, 3129, 0)
        val SURFACE_STAND = CoordGrid(1435, 3128, 0)
        val RUINS = CoordGrid(1439, 9600, 1)
        val RUINS_STAND = CoordGrid(1439, 9599, 1)

        /** Cam Torum and the ruins' antechamber (the quests' npcs.toml spawns). */
        val JESS_CAMTORUM = CoordGrid(1441, 9596, 1)
        val ATTALA_CAMTORUM = CoordGrid(1438, 9596, 1)
        val ZUMA_CAMTORUM = CoordGrid(1441, 9593, 1)
        val JESS = CoordGrid(1440, 9639, 1)
        val ATTALA = CoordGrid(1433, 9632, 1)
        val ZUMA = CoordGrid(1447, 9632, 1)
        val BUILDERS = CoordGrid(1433, 9637, 1)
        /** Quest Helper: Eyatlalli by the monolith (a temp spawn of the quest's). */
        val EYATLALLI = CoordGrid(1445, 9639, 1)
        /** The shops' npcs.toml spawns. */
        val NAHTA = CoordGrid(1424, 9568, 1)
        val SMITH = CoordGrid(1448, 9585, 1)

        val CAST =
            listOf(
                "pmoon_attala_gates" to ATTALA_GATES,
                "pmoon_zuma_gates" to ZUMA_GATES,
                "pmoon_digsite_workers_plank" to BUILDERS_GATES,
                "pmoon_jessica_camtorum" to JESS_CAMTORUM,
                "pmoon_attala_camtorum" to ATTALA_CAMTORUM,
                "pmoon_zuma_camtorum" to ZUMA_CAMTORUM,
                "pmoon_jessica_dungeon" to JESS,
                "pmoon_attala_dungeon" to ATTALA,
                "pmoon_zuma_dungeon" to ZUMA,
                "pmoon_digsite_workers_noplank" to BUILDERS,
                NAHTA_NPC to NAHTA,
                SMITH_NPC to SMITH,
            )

        /** PmBuild's crate by Jessamine (Quest Helper's takeBuildingSupplies tile). */
        val CRATE = CoordGrid(1436, 9637, 1)

        /** The camps, in the order walked: the Ancient Prison's, the Earthbound's, the Streambound's. */
        val CAMPS =
            listOf(
                Camp("pmoon_camp_1", CoordGrid(1349, 9580, 0), CoordGrid(1349, 9582, 0)),
                Camp("pmoon_camp_2", CoordGrid(1374, 9710, 0), CoordGrid(1375, 9709, 0)),
                Camp("pmoon_camp_3", CoordGrid(1510, 9693, 0), CoordGrid(1512, 9692, 0)),
            )

        /** Quest Helper's spot (the middle of its 3x3). */
        val SPOT = CoordGrid(1525, 9580, 0)

        /** The Streambound camp's crate, sapling and fishing spot; the Earthbound camp's rock, bush and trap. */
        val STREAM_CRATE = CoordGrid(1511, 9695, 0)
        val STREAM_SAPLING = CoordGrid(1517, 9690, 0)
        val STREAM_FISHING = CoordGrid(1521, 9689, 0)
        val EARTH_ROCK = CoordGrid(1377, 9682, 0)
        val EARTH_BUSH = CoordGrid(1380, 9684, 0)
        val EARTH_TRAP = CoordGrid(1378, 9681, 0)

        /** Cam Torum's bank: a bank table (loc 51515, Bank) by the banker; the cache map's west table. */
        const val BANK_TABLE = "cam_torum_bank_table"
        val BANK_TABLE_AT = CoordGrid(1450, 9566, 1)

        /** The kit's food, a crush weapon for the Blue Moon and the set's stab weapon back for the Eclipse Moon. */
        const val FOOD = "anglerfish"
        const val CRUSH = "inquisitors_mace"
        const val STAB = "ghrazi_rapier"

        /** The route tests' food a Moon (their estimate of a trip). */
        const val TRIP_FOOD = 20

        /**
         * The bank, stocked once: three trips' food, the crush weapon and a stab weapon (each with its spare). The set worn
         * from the start is the player's own and stays on.
         */
        val STOCK = listOf(FOOD to 3 * TRIP_FOOD + 1, CRUSH to 2, STAB to 2)

        /**
         * What the quest has left in the pack at 28, in inventory order (the kit's three anglerfish are first, and stock):
         * the infused talismans (Jessamine's, swapped in place by Nahta and the blacksmith), the herblore crate's pestle,
         * the camps crate's hammer and saw, the herblore crate's two vials, the fishing crate's knife and big net, the
         * hunting crate's rope and insect net.
         */
        val QUEST_LEFTOVERS =
            listOf(
                EARTH to 1,
                WATER to 1,
                "pestle_and_mortar" to 1,
                "hammer" to 1,
                "poh_saw" to 1,
                "vial_water" to 2,
                "knife" to 1,
                "big_net" to 1,
                "rope" to 1,
                "hunting_butterfly_net" to 1,
            )

        const val SPAWN_TICKS = 10
        const val DEATH_TICKS = 30
        const val CAMP_TICKS = 15
    }
}
