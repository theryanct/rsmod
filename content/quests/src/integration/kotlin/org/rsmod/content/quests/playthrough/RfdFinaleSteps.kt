package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Shared by the tests of the finale's fights, one file per boss: the arena with that boss's own
 * [scripts]. Set by hand in all of them: the main quest's stage, the required quests, the quest points, the
 * bosses already beaten ([readyForFinale]), level 99 combat stats and no Auto Retaliate ([fightKit]), and an
 * arena without what an earlier test left in it ([FinaleSight]). The runner doesn't log out by itself, and
 * the chat before a fight is closed from the server's side.
 */
internal object RfdFinaleSteps {
    val PORTAL = CoordGrid(3209, 3218, 0)
    val EXIT = CoordGrid(1889, 5355, 2)
    private val NOT_FOR_POINTS = setOf("Legends' Quest", "Dragon Slayer II")
    private val BOSSES =
        listOf(
            "hundred_minion1",
            "hundred_minion2",
            "hundred_minion3",
            "hundred_minion4",
            "hundred_minion5_air",
            "hundred_culinaromancer_final",
        )
    val COUNCIL =
        listOf(RFD_DWARF, RFD_GOBLINS, RFD_PIRATE, RFD_DAVE, RFD_OGRE, RFD_AMIK, RFD_AWOWOGEI, RFD_GUIDE)

    /** The running test's scope (these tests run one at a time): closes a chat as the client does. */
    lateinit var scope: GameTestScope

    fun GameTestState.finale(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_FINALE, RfdFinale::class, RecipeForDisaster::class, TempSpawnsScript::class, FinaleSight::class, *scripts
            ) {
                // The runner logs out by itself when a boss appears, which restarts that fight by design.
                // Logging out is tested on its own (RfdFinaleArenaTest, RfdFinaleFlambeedTest).
                timedRun("a logout restarts the current fight") { block() }
            }
        ) {
            scope = this
        }

    /** Every prerequisite (the Wiki's list) and all eight council members done; the portal is open. */
    fun PlaythroughBuilder.allButTheFinale() {
        rfdPrerequisites()
        for (member in COUNCIL) completeOtherQuest(member)
        forceState(RfdFinale.PORTAL_OPEN)
    }

    fun PlaythroughBuilder.readyForFinale(beaten: Int = 0) {
        allButTheFinale()
        if (beaten > 0) setVarbit("hundred_minionskilled_tally", beaten)
        fightKit()
    }

    /**
     * Completes every other built quest worth 2 points or more, so that the player has the finale's 175
     * points by quests: finishing any quest counts the points again from the completed ones. Not Legends'
     * Quest, which the prerequisites leave started, nor Dragon Slayer II, which needs it.
     */
    fun PlaythroughBuilder.earnQuestPoints() {
        for (quest in BuiltQuests.all) {
            if (quest.questPoints >= 2 && quest.name !in NOT_FOR_POINTS) completeOtherQuest(quest)
        }
    }

    /** Level 99 combat stats and a whip. */
    fun PlaythroughBuilder.fightKit() {
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic")) setLevel(stat, 99)
        // Auto Retaliate off: the chat steps wait for the player to be idle, so a whole fight would
        // pass inside the step that enters the arena.
        setVarp("option_nodef", 1)
        give("abyssal_whip")
        wear("abyssal_whip")
    }

    /** Through the portal; the Culinaromancer's line opens by itself and closing it starts the fight. */
    fun PlaythroughBuilder.enterArena(firstTime: Boolean = false) {
        standAt(RfdFinale.CASTLE_SIDE, teleport = true)
        locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2, expectDialogue = firstTime)
        startFight()
    }

    /** Closes the Culinaromancer's chat, which starts the fight. */
    fun PlaythroughBuilder.startFight() {
        idle(3)
        server("close the Culinaromancer's chat") { player -> with(scope) { player.ifClose() } }
        idle(3)
    }

    /**
     * Through the portal for the first time and all six fights, each boss fighting back to the end, until the
     * last scene has put the player back in the castle. Given or done by hand: ice gloves; Hitpoints, Attack,
     * Strength and Defence are set back to 99 every tick in place of food and potions.
     */
    fun PlaythroughBuilder.sixFights() {
        give("ice_gloves")
        wear("ice_gloves")
        locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2, expectDialogue = true)
        for ((index, boss) in BOSSES.withIndex()) {
            startFight()
            expectNpc(boss, near = RfdFinale.BOSS_POST, radius = 12)
            // The Culinaromancer's Attack level is 10: his melee may never land on this player. Nor does
            // Flambeed's spell, as a rule: his Magic level is 1.
            val hurts = mapOf("hundred_minion2" to 1, "hundred_culinaromancer_final" to 0)[boss] ?: 3
            beat(boss, maxTicks = 4000, hurts = hurts)
            if (boss != BOSSES.last()) expectVarbit("hundred_minionskilled_tally", index + 1)
        }
        idle(5)
        expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
    }

    fun PlaythroughBuilder.leaveArena() {
        locOp("hundred_exit_portal", "Use", near = EXIT, radius = 2)
        idle(2)
        expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
    }

    /** Puts the player on [tile] at once, inside a `server` step. */
    fun Player.putAt(tile: CoordGrid) = with(scope) { placeAt(tile) }

    /** Moves the player to [tile] as a teleport does, the tile they leave free again; they are there next tick. */
    fun Player.jumpTo(tile: CoordGrid) = with(scope) { telejump(tile) }

    fun Player.wields(obj: String): Boolean = worn[Wearpos.RightHand.slot]?.id == PlaythroughNames.obj(obj)

    fun Player.carries(obj: String): Int = inv.count { it?.id == PlaythroughNames.obj(obj) }

    fun Player.banked(obj: String): Int =
        invMap.values
            .firstOrNull { it.type.id == invs.bank.id }
            ?.objs
            ?.filterNotNull()
            ?.filter { it.id == PlaythroughNames.obj(obj) }
            ?.sumOf { it.count } ?: 0
}

/** What a boss is doing, by npc name; and an arena with nobody in it at the start of every test. */
internal class FinaleSight
@Inject
constructor(
    private val npcs: NpcList,
    private val collision: CollisionFlagMap,
    private val objs: ObjRepository,
    private val hitModifier: NpcHitModifier,
    private val varBits: VarBitTypeList,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@FinaleSight
        emptyArena()
    }

    /**
     * Tests share the collision of a map zone: the tile an earlier test's player or boss ended on stays
     * blocked, with nobody there, and a boss that walks into it never gets any further.
     */
    private fun emptyArena() {
        val level = RfdFinale.BOSS_POST.level
        for (x in 1889..1910) {
            for (z in 5345..5366) {
                if (!collision.isZoneAllocated(x, z, level)) continue
                collision.remove(x, z, level, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
            }
        }
    }

    companion object {
        private lateinit var current: FinaleSight

        private fun find(name: String) = current.npcs.firstOrNull { it.type.internalName == name }

        fun npc(name: String): Npc? = find(name)

        fun count(name: String): Int = current.npcs.count { it.type.internalName == name }

        /** Every [name] npc as slot@coords (lifecycle end cycle), for a failure's trace. */
        fun describe(name: String): String =
            current.npcs.filter { it.type.internalName == name }.joinToString { "${it.slotId}@${it.coords} del=${it.lifecycleDelCycle}" }

        /** How many of [obj] lie on the floor within [radius] tiles of [at]. */
        fun onFloorNear(obj: String, at: CoordGrid, radius: Int): Int {
            val id = PlaythroughNames.obj(obj)
            return (-radius..radius).sumOf { dx ->
                (-radius..radius).sumOf { dz -> current.objs.findAll(at.translate(dx, dz)).filter { it.type == id }.sumOf { it.count } }
            }
        }

        /** How many things lie on the floor within [radius] tiles of [at]. */
        fun anythingOnFloorNear(at: CoordGrid, radius: Int): Int =
            (-radius..radius).sumOf { dx -> (-radius..radius).sumOf { dz -> current.objs.findAll(at.translate(dx, dz)).count() } }

        /** Melee attack bonus, then defence against light, standard and heavy ranged weapons. */
        fun bonuses(name: String): List<Int> {
            val type = checkNotNull(current.npcTypes.types[PlaythroughNames.npc(name)]) { "no npc $name" }
            return listOf(params.attack_melee, params.defence_light, params.defence_standard, params.defence_heavy).map {
                type.paramOrNull(it) ?: 0
            }
        }

        fun at(name: String): CoordGrid? = find(name)?.coords

        /** The player it is attacking. */
        fun target(name: String): Player? = (find(name)?.interaction as? InteractionPlayer)?.target

        /** A hit of [by]'s that lands next tick, as any attack's does in the end: the boss's own rules apply. */
        fun hit(name: String, by: Player, damage: Int, type: HitType = HitType.Melee) {
            val npc = checkNotNull(find(name)) { "$name isn't here" }
            val hit = npc.queueHit(by, 1, type, damage, current.hitModifier)
            npc.heroPoints(by, minOf(hit.damage, npc.hitpoints))
        }

        /** Swaps what [player] wields for [obj] from the inventory at once, so also with a hit already on its way. */
        fun hold(player: Player, obj: String) {
            val id = PlaythroughNames.obj(obj)
            val slot = player.inv.indices.first { player.inv[it]?.id == id }
            val held = player.worn[Wearpos.RightHand.slot]
            player.worn[Wearpos.RightHand.slot] = player.inv[slot]
            player.inv[slot] = held
        }

        /** [hit], and he fights back as he does when a player attacks him. */
        fun strike(name: String, by: Player, damage: Int) {
            hit(name, by, damage)
            checkNotNull(find(name)).queueCombatRetaliate(by)
        }

        private fun varBit(name: String): VarBitType = checkNotNull(current.varBits.types[PlaythroughNames.varbit(name)])

        fun progress(player: Player, varbit: String): Int = player.vars[varBit(varbit)]

        fun setProgress(player: Player, varbit: String, value: Int) =
            VarPlayerIntMapSetter.set(player, varBit(varbit), value)

        /** How many of [obj] lie on the arena's floor; with [seenBy], for that player. */
        fun onFloor(obj: String, seenBy: Player? = null): Int {
            val id = PlaythroughNames.obj(obj)
            val level = RfdFinale.BOSS_POST.level
            return (1889..1910).sumOf { x ->
                (5345..5366).sumOf { z ->
                    current.objs
                        .findAll(CoordGrid(x, z, level))
                        .filter { it.type == id && (seenBy == null || it.isVisibleTo(seenBy)) }
                        .sumOf { it.count }
                }
            }
        }

        /** [npc]'s time is up in [ticks], in place of the minutes its quest gives it. */
        fun leavesIn(npc: Npc, ticks: Int) {
            npc.lifecycleDelCycle = npc.currentMapClock + ticks
        }

        /**
         * [ticks] of a fight in which his time is always nearly up, but for what his own attacks add to it: so without
         * that it runs out in the first special that holds him. He is hurt, so outside a special nothing takes him away.
         */
        fun timeRunsOutInSpecials(npc: Npc, ticks: Int, tick: () -> Unit) {
            var sinceAttack = 2
            for (i in 1..ticks) {
                npc.hitpoints = npc.baseHitpointsLvl - 1
                if (npc.interaction != null && sinceAttack >= 2) leavesIn(npc, 3)
                val ready = npc.actionDelay
                tick()
                check(npc.isSlotAssigned) { "gone in tick $i, $sinceAttack after his last attack" }
                if (npc.actionDelay > ready) sinceAttack = 0 else sinceAttack++
            }
        }

        fun attacks(name: String): Boolean = find(name)?.mode in setOf(NpcMode.OpPlayer2, NpcMode.ApPlayer2)

        fun look(player: Player, name: String): String {
            val boss = find(name)
            return "player ${player.coords} hp ${player.hitpoints}; boss ${boss?.coords} mode ${boss?.mode} " +
                "next ${boss?.actionDelay} now ${boss?.currentMapClock} target ${boss?.interaction}"
        }
    }
}
