package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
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
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Shared by the tests of the finale's fights, one file per boss: the arena with that boss's own
 * [scripts]. The main quest's stage, the required quests, the quest points and the bosses already
 * beaten are set at the start ([readyForFinale]); RfdFinalePlaythroughTest sets no stage by hand.
 */
internal object RfdFinaleSteps {
    val PORTAL = CoordGrid(3209, 3218, 0)
    val EXIT = CoordGrid(1889, 5355, 2)
    private val COUNCIL =
        listOf(RFD_DWARF, RFD_GOBLINS, RFD_PIRATE, RFD_DAVE, RFD_OGRE, RFD_AMIK, RFD_AWOWOGEI, RFD_GUIDE)

    /** The running test's scope (these tests run one at a time): closes a chat as the client does. */
    private lateinit var scope: GameTestScope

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

    fun PlaythroughBuilder.leaveArena() {
        locOp("hundred_exit_portal", "Use", near = EXIT, radius = 2)
        idle(2)
        expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
    }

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

/** What a boss is doing, by npc name. */
internal class FinaleSight @Inject constructor(private val npcs: NpcList, private val flags: CollisionFlagMap) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@FinaleSight
    }

    companion object {
        private lateinit var current: FinaleSight

        private fun find(name: String) = current.npcs.firstOrNull { it.type.internalName == name }

        fun attacks(name: String): Boolean = find(name)?.mode in setOf(NpcMode.OpPlayer2, NpcMode.ApPlayer2)

        private fun moves(boss: Npc): String {
            val at = boss.coords
            val west = (-5..boss.size).map { current.flags[at.x + it, at.z, at.level].toString(16) }
            val near = current.npcs.filter { it.coords.level == at.level && it.coords.chebyshevDistance(at) <= 6 }
            return "op ${boss.interaction?.hasOpTrigger} size ${boss.size} range ${boss.visType.attackRange}/${boss.type.maxRange} " +
                "spawn ${boss.spawnCoords} chase ${boss.visType.giveChase} timer ${boss.aiTimer} delay ${boss.delay} " +
                "processed ${boss.processedMapClock} moved ${boss.lastMovement} route ${boss.routeDestination.peekFirst()} " +
                "speed ${boss.moveSpeed} restrict ${boss.moveRestrict} west $west near ${near.map { "${it.type.internalName}@${it.coords}" }}"
        }

        fun look(player: Player, name: String): String {
            val boss = find(name)
            return "player ${player.coords} hp ${player.hitpoints}; boss ${boss?.coords} mode ${boss?.mode} " +
                "next ${boss?.actionDelay} now ${boss?.currentMapClock} " + (boss?.let(::moves) ?: "")
        }
    }
}
