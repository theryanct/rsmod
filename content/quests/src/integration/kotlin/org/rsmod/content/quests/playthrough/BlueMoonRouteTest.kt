@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Blue Moon on the real map with every live script (bosses specs/blue_moon.toml, moons/MoonsOfPeril.kt,
 * moons/BlueMoon.kt and its Lunar Chest): from the Neypotzli antechamber by the blue statue's Use into her chamber,
 * where the arena spawns her (on_entry) with her numbers as the spec has them, and out by the stairs' Quick-escape, and
 * in and out again by their Escape. In again, she is killed as a player kills her ([RealFight]: Attack clicked, food
 * eaten, nothing refilled), standing on Eyatlalli's glyph as it moves, punching the weapon free of the glyph's ice and
 * lighting the braziers in her storms. Her kill counts, the player stands in the next camp, and the Lunar Chest's Claim
 * pays her once. Prints BLUE-MOON-ROUTE-FIGHT with the kill's ticks and food.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class BlueMoonRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into her chamber and out, a real kill on the glyph, and the Lunar Chest`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        val subdued = cacheTypes.varbits.types.values.first { it.internalName == SUBDUED }
        val braziers = BRAZIERS.map { (at, name) -> at to cacheTypes.varbits.types.values.first { it.internalName == name } }
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                server("the boss as the Wiki has her, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                // Her cold runs from entry: a death on the way to the stairs must read as a death, and each way out
                // starts from full health (the fight's own food stays for the fight).
                fun stairs(way: String) {
                    server("alive in her chamber before the stairs' $way") { player ->
                        println("BLUE-MOON-ROUTE-STAIRS $way hp ${player.hitpoints} at ${player.coords}")
                        check(player.hitpoints > 0) { "dead before the stairs' $way" }
                        check(MoonsOfPerilScript.live?.fightOf(player) != null) { "not in her chamber at ${player.coords}" }
                    }
                    locOp(STAIRS, way, near = STAIRS_AT, radius = 2)
                    expectNear(ESCAPE_LAND, radius = 0, walkable = true)
                    server("health back after the stairs' $way") { player ->
                        with(checkNotNull(world)) { player.setCurrentLevel(stats.hitpoints, player.baseHitpointsLvl) }
                    }
                }
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                stairs("Quick-escape")
                // The stairs' other option, Escape, leads to the same landing.
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                stairs("Escape")
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                server("she is killed as a player kills her, her kill counts and the player stands in the next camp") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(Moon.Blue.southWest), 2).firstOrNull { it.type.internalName == MAIN && it.hitpoints > 0 }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "she never came at ${Moon.Blue.southWest}" }
                    npc.infoProtocol = ShownNpcInfo
                    assertEquals(Moon.Blue.southWest, npc.coords, "her spawn")
                    // Her numbers as the spec has them (specs/blue_moon.toml [stats.normal]).
                    assertEquals(HITPOINTS, npc.hitpoints, "her hitpoints before the fight")
                    assertEquals(DEFENCE, npc.defenceLvl, "her defence before the fight")
                    val script = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }
                    val kills = player.collectionLog.kills[KC_KEY] ?: 0
                    val glyph = Glyph(scope, script, npc, braziers)
                    val fight = RealFight(scope, food = KIT.gear.food, react = glyph::react, eatBelow = EAT_BELOW)
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        println("BLUE-MOON-ROUTE-SUPPLIES ${fight.result}; food left ${player.inv.count(fight.obj(KIT.gear.food))}; " +
                            "glyph steps ${glyph.steps}, punches ${glyph.punches}, wields ${glyph.wields}, braziers lit ${glyph.lit}; " +
                            "chains ${glyph.chains}, specials ${glyph.specials} (freezes ${glyph.freezes}, ${glyph.freezesDone} done, " +
                            "${glyph.freezesAnswered} punched; storms ${glyph.storms}, ${glyph.stormsDone} done, ${glyph.stormsAnswered} lit); " +
                            "hp ${player.hitpoints}; her south-west ${npc.coords}")
                    }
                    // The glyph tiles are fixed from her spawn: she never left it.
                    assertEquals(Moon.Blue.southWest, npc.coords, "her south-west at the fight's end")
                    var waited = 0
                    while (player.collectionLog.kills[KC_KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[KC_KEY] == kills + 1) { "her kill didn't count: ${player.collectionLog.kills}" }
                    check(player.vars[subdued] == 1) { "she isn't subdued" }
                    waited = 0
                    while (player.coords != MoonsOfPerilScript.ANCIENT_PRISON_CAMP && waited++ < CAMP_TICKS) scope.advance()
                    check(player.coords == MoonsOfPerilScript.ANCIENT_PRISON_CAMP) { "after her kill the player is at ${player.coords}" }
                    // Her specials come after every six of her chains, Weapon Freeze first, then Frost Storm, in turn
                    // (moons/MoonsOfPeril.kt). On every seed: each special her chains started came (the last may start as
                    // she dies); each one that ran to its end was answered (punched, lit); one of six more chains after it
                    // ran to its end.
                    val after = MoonsOfPerilScript.SPECIAL_AFTER
                    check(glyph.chains >= after) { "only ${glyph.chains} chains of hers in the kill: she never fought" }
                    check(glyph.specials >= glyph.chains / after - 1) { "${glyph.specials} specials seen after ${glyph.chains} chains" }
                    check(glyph.freezesAnswered == glyph.freezesDone) { "a Weapon Freeze ran out and its block was never punched" }
                    check(glyph.stormsAnswered == glyph.stormsDone) { "a Frost Storm ran out and no brazier was lit" }
                    if (glyph.chains >= 2 * after) check(glyph.freezesDone > 0) { "no Weapon Freeze ran out in ${glyph.chains} chains" }
                    if (glyph.chains >= 3 * after) check(glyph.stormsDone > 0) { "no Frost Storm ran out in ${glyph.chains} chains" }
                    fought = "${fight.result}; $KIT"
                    println("BLUE-MOON-ROUTE-FIGHT $fought")
                }
                standAt(SHRINE_LAND, teleport = true)
                server("the pack has room for the chest: the food left goes; the chest is open") { player ->
                    val scope = checkNotNull(world)
                    // The chest opens once each Moon has a kill (LunarChestScript): the other two's come from their
                    // own routes.
                    for (other in listOf(Moon.Blood, Moon.Eclipse)) player.collectionLog.kills.putIfAbsent(other.kcName, 1)
                    for (i in player.inv.indices) if (player.inv[i]?.let { scope.objTypes[it].internalName } == KIT.gear.food) player.inv[i] = null
                }
                locOp(CHEST, "Claim", near = CHEST_AT, radius = 0)
                server("the Lunar Chest paid her once and cleared her mark") { player ->
                    val scope = checkNotNull(world)
                    check(player.vars[subdued] == 0) { "her mark stayed after the claim" }
                    val paid = player.inv.indices.mapNotNull { player.inv[it] }.filter { scope.objTypes[it].internalName != KIT.gear.food }
                    check(paid.isNotEmpty()) { "the chest paid nothing: ${player.inv.indices.mapNotNull { player.inv[it] }}" }
                    println("BLUE-MOON-ROUTE-CHEST ${paid.map { "${scope.objTypes[it].internalName} x${it.count}" }}")
                }
            }
        ) {
            world = this
        }
        println("BLUE-MOON-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * What a player does of their own against her (Wiki "Moons of Peril/Strategies"), by real clicks:
     * - outside her specials, stand on the glyph's tile beside her (from there Attack doesn't move the player off it);
     * - in her Weapon Freeze, punch the glyph's block until it breaks, then wield the weapon again;
     * - in her Frost Storm, light each brazier out.
     * True holds up the Attack click on her this tick.
     */
    internal class Glyph(
        private val scope: GameTestScope,
        private val script: MoonsOfPerilScript,
        private val boss: Npc,
        private val braziers: List<Pair<CoordGrid, VarBitType>>,
    ) {
        var steps = 0
            private set
        var punches = 0
            private set
        var wields = 0
            private set
        var lit = 0
            private set
        var freezes = 0
            private set
        var storms = 0
            private set
        var specials = 0
            private set
        /** Her chains seen (her fight's count, kept as the kill ends it). */
        var chains = 0
            private set
        /** Specials that ran to their end (not cut by her kill), and of them those the player answered. */
        var freezesDone = 0
            private set
        var freezesAnswered = 0
            private set
        var stormsDone = 0
            private set
        var stormsAnswered = 0
            private set
        private var clickedAt = -CLICK_EVERY
        private var inSpecial = false
        private var inFreeze = false
        private var punchesAtStart = 0
        private var litAtStart = 0

        fun react(npc: Npc): Boolean {
            val fight = script.fightOf(boss) ?: return false
            val p = scope.player
            val now = scope.mapClock.cycle
            chains = fight.allAttacks
            val (blocks, block) = script.iceBlocks(fight)
            if (fight.special && !inSpecial) {
                specials++
                inFreeze = blocks.isNotEmpty()
                if (inFreeze) freezes++ else storms++
                punchesAtStart = punches
                litAtStart = lit
            }
            if (!fight.special && inSpecial) {
                if (inFreeze) {
                    freezesDone++
                    if (punches > punchesAtStart) freezesAnswered++
                } else {
                    stormsDone++
                    if (lit > litAtStart) stormsAnswered++
                }
            }
            inSpecial = fight.special
            val frozen = script.freezeOf(fight, p)
            if (block != null && frozen != null && !frozen.second) {
                if (now - clickedAt >= CLICK_EVERY) {
                    with(scope) { p.opNpc2(block) }
                    clickedAt = now
                    punches++
                }
                return true
            }
            if (p.worn[Wearpos.RightHand.slot] == null && wield(p)) return true
            if (fight.special) return light(p)
            val tile = attackTile(fight) ?: return false
            if (p.coords == tile) return false
            with(scope) { p.moveGameClick(tile) }
            steps++
            return true
        }

        /** The weapon back in hand by its inventory Wield. */
        private fun wield(p: Player): Boolean {
            val type = scope.objTypes.types.getValue(PlaythroughNames.obj(KIT.gear.weapon))
            val slot = p.inv.indices.firstOrNull { p.inv[it]?.id == type.id } ?: return false
            val op = type.iop.indexOfFirst { it.equals("Wield", true) }
            if (op < 0) return false
            scope.eventBus.publish(IfOverlayButton(p, components.inv_items, slot, type, OPS[op]))
            wields++
            return true
        }

        /** A brazier still out (its multiloc shows Light to this player): its Light. */
        private fun light(p: Player): Boolean {
            if (scope.mapClock.cycle - clickedAt < CLICK_EVERY) return false
            // findLocs gives the whole zone: the brazier is the loc on its own tile.
            val loc =
                braziers.firstNotNullOfOrNull { (at, varbit) ->
                    if (p.vars[varbit] != 1) null else scope.findLocs(at).firstOrNull { it.coords == at }
                } ?: return false
            with(scope) { p.opLoc1(BoundLocInfo(loc, locTypes[loc])) }
            clickedAt = scope.mapClock.cycle
            lit++
            return true
        }

        /** The glyph's tile beside her 5x5 (not diagonal), nearest the player. */
        private fun attackTile(fight: MoonsOfPerilScript.Fight): CoordGrid? {
            val sw = script.glyph(fight)
            val her = boss.coords
            val tiles =
                (0 until MoonsOfPerilScript.GLYPH_SIZE).flatMap { dx -> (0 until MoonsOfPerilScript.GLYPH_SIZE).map { dz -> sw.translate(dx, dz) } }
                    .filter { t ->
                        val x = t.x - her.x
                        val z = t.z - her.z
                        (x in 0 until SIZE && (z == -1 || z == SIZE)) || (z in 0 until SIZE && (x == -1 || x == SIZE))
                    }
            return tiles.minByOrNull { it.chebyshevDistance(scope.player.coords) }
        }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    internal companion object {
        /**
         * Wiki "Moons of Peril/Strategies": melee with a crush weapon against her 0 crush defence; the end game melee set
         * is 99s. Food: an estimate of a trip. No prayer: her hits are typeless.
         */
        val CRUSH =
            CombatGear(
                "end game crush",
                CombatStats.END_GAME,
                weapon = "inquisitors_mace",
                armour = CombatGear.END_GAME_MELEE.armour,
                food = "anglerfish",
            )
        val KIT = FightKit(CRUSH, "Wiki, Moons of Peril/Strategies: crush melee on the glyph (food an estimate)", food = 20)

        val OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)

        /** Our estimate of how a player eats here: above her three hits (32 at most) and the cold, with room. */
        const val EAT_BELOW = 60

        const val MAIN = "pmoon_boss_blue_moon"
        const val SIZE = 5
        const val HITPOINTS = 500
        const val DEFENCE = 60
        /** Her kill count's key: the collection log counts her under her child's name ("Blue Moon"), lower case. */
        const val KC_KEY = "blue moon"
        const val SUBDUED = "pmoon_boss_blue_dead"

        const val STATUE = "pmoon_entry_statue_blue"
        const val STAIRS = "pmoon_boss_exit_stairs_2"
        const val CHEST = "chest_sun01_default01"
        /** The antechamber's landing from the north-west passage (loc_transports_hand.tsv pmoon_telebox_3x3). */
        val ANTECHAMBER = CoordGrid(1440, 9653, 0)
        val STATUE_AT = CoordGrid(1439, 9659, 0)
        /** specs/blue_moon.toml entry land. */
        val CHAMBER_LAND = CoordGrid(1443, 9681, 0)
        /** The stairs (loc_transports.tsv 53004 rows) and their Quick-escape's landing. */
        val STAIRS_AT = CoordGrid(1440, 9666, 0)
        val ESCAPE_LAND = CoordGrid(1441, 9637, 1)
        /** The Ancient Shrine's landing from the Ancient Prison's passage (loc_transports.tsv 51375) and its chest. */
        val SHRINE_LAND = CoordGrid(1513, 9563, 0)
        val CHEST_AT = CoordGrid(1512, 9579, 0)
        /** Her braziers (west and east) and the varbit each shows out by. */
        val BRAZIERS =
            listOf(CoordGrid(1425, 9679, 0) to "pmoon_boss_blue_brazier_lit_left", CoordGrid(1453, 9679, 0) to "pmoon_boss_blue_brazier_lit_right")

        const val CLICK_EVERY = 3
        const val SPAWN_TICKS = 10
        /** Her 500 hitpoints, her heals in each storm, her specials: with room. */
        const val MAX_TICKS = 4000
        const val DEATH_TICKS = 30
        const val CAMP_TICKS = 15
    }
}

