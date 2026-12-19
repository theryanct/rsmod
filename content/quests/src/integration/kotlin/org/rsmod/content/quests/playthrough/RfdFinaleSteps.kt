package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Shared by the tests of the finale's fights, one file per boss: the arena with that boss's own
 * [scripts]. The main quest's stage, the required quests, the quest points and the bosses already
 * beaten are set at the start ([readyForFinale]); RfdFinalePlaythroughTest sets no stage by hand.
 */
internal object RfdFinaleSteps {
    val PORTAL = CoordGrid(3209, 3218, 0)
    val EXIT = CoordGrid(1889, 5355, 2)

    /** The running test's scope (these tests run one at a time): closes a chat as the client does. */
    private lateinit var scope: GameTestScope

    fun GameTestState.finale(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_FINALE, RfdFinale::class, RecipeForDisaster::class, TempSpawnsScript::class, *scripts
            ) {
                // The runner logs out by itself when a boss appears, which restarts that fight by design.
                // Logging out is tested on its own (RfdFinaleArenaTest, RfdFinaleFlambeedTest).
                timedRun("a logout restarts the current fight") { block() }
            }
        ) {
            scope = this
        }

    fun PlaythroughBuilder.readyForFinale(beaten: Int = 0) {
        completeOtherQuest(DESERT_TREASURE)
        completeOtherQuest(HORROR_FROM_THE_DEEP)
        setQuestPoints(175)
        forceState(RfdFinale.PORTAL_OPEN)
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
