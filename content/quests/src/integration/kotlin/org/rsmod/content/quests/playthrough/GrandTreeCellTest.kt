package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Glough's cell (rsmod-backlog#1287 follow-up): its door has no options and its floor is blocked, and only the end of
 * the "Imprisoned" talk let the player out (the King). Closing that talk, or logging out with it open, left them in
 * the cell for good. Now either lets them out as the King does; Charlie repeats the password afterwards.
 *
 * Direct game tests: the cell checks need the talk held open (the player in the cell, the scene running), which no
 * playthrough step does.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreeCellTest {
    @Test
    fun GameTestState.`the arrest puts the player in the cell, and closing the talk lets them out as the king does`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, GrandTree::class) { deps ->
            jailedWithTalkOpen(deps)
            player.ifClose()
            advance(ticks = 2)
            assertFreed(player)
        }
    }

    /**
     * A real logout, not GameTestScope.relog() (which saves without the chat close a real logout does): the game cycle
     * closes the chat (PlayerMainProcess), then logs out and queues the save at the logout event (PlayerLogoutProcess;
     * CommitOnCloseLogoutTest checks that order and the save). So the player is out when the logout starts.
     */
    @Test
    fun GameTestState.`a logout with the cell talk open lets the player out as the king does`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, GrandTree::class) { deps ->
            jailedWithTalkOpen(deps)
            player.manualLogout = true
            advanceUntil({ player.loggingOut }, timeoutTicks = LOGOUT_TICKS) { "never logged out in $LOGOUT_TICKS ticks" }
            assertFreed(player)
        }
    }

    /** The password from the skipped scene: Charlie repeats it once the player is out. */
    @Test
    fun GameTestState.`charlie repeats the password after a closed cell talk`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                forceState(GrandTree.JOURNAL)
                give("grandtree_journal")
                // Closed on Charlie's first line of the cell scene.
                talkAndClose("grandtree_glough", closeAfter = 7)
                talk("grandtree_charlie_multi")
                expectHeard("the password is Ka-Lu-Min")
                expectState(GrandTree.FREED)
            }
        )

    /** Glough confronted with his journal (70), clicked through "Suspicions" to the cell scene's first page. */
    private fun GameTestScope.jailedWithTalkOpen(deps: PlaythroughDeps) {
        for (tile in listOf(GLOUGH, STAND, CELL, CELL_EXIT)) allocZoneCollision(tile)
        player.teleport(STAND)
        player.setQuestState(GRAND_TREE, GrandTree.JOURNAL)
        player.inv[0] = InvObj(objType("grandtree_journal"), 1)
        advance(ticks = 1)
        val glough = spawnNpc(GLOUGH, npcTypes.values.first { it.internalName == "grandtree_glough" })
        val op = glough.type.op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1
        assertEquals(1, op, "Glough's Talk-to slot: ${glough.type.op.toList()}")
        player.opNpc1(glough)
        for (tick in 1..MAX_TICKS) {
            advance(ticks = 1)
            if (player.coords == CELL && talkOpen()) break
            continuePage(deps)
        }
        assertEquals(CELL, player.coords, "jailed in the cell beside Charlie's")
        assertTrue(talkOpen()) { "the cell scene isn't open: ${player.ui.modals}" }
        assertEquals(GrandTree.JOURNAL, player.questState(GRAND_TREE), "still 70 while the scene runs")
    }

    private fun GameTestScope.talkOpen(): Boolean =
        player.ui.containsModal(interfaces.chat_left) || player.ui.containsModal(interfaces.chat_right) ||
            player.ui.containsModal(interfaces.messagebox)

    private fun GameTestScope.continuePage(deps: PlaythroughDeps) {
        val button =
            when {
                player.ui.containsModal(interfaces.chat_left) -> components.chat_left_pbutton
                player.ui.containsModal(interfaces.chat_right) -> components.chat_right_pbutton
                player.ui.containsModal(interfaces.messagebox) -> components.messagebox_pbutton
                else -> return
            }
        client.queue(deps.resumePauseButton, ResumePauseButton(CombinedId(button.interfaceId, button.component), -1))
    }

    private fun GameTestScope.objType(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private fun assertFreed(player: Player) {
        assertEquals(GrandTree.FREED, player.questState(GRAND_TREE), "let out (80)")
        assertEquals(CELL_EXIT, player.coords, "outside the cell")
    }

    private companion object {
        /** GrandTree's CELL (the cell beside Charlie's 2464,3495; blocked floor) and CELL_EXIT. */
        val CELL = CoordGrid(2464, 3496, 3)
        val CELL_EXIT = CoordGrid(2466, 3496, 3)

        /** Glough's house (his spawn), the player beside him. */
        val GLOUGH = CoordGrid(2478, 3463, 1)
        val STAND = CoordGrid(2477, 3463, 1)
        const val MAX_TICKS = 40
        const val LOGOUT_TICKS = 30
    }
}
