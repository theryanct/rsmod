package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.map.CoordGrid

/**
 * Glough's cell (rsmod-backlog#1287 follow-up): its door has no options and its floor is blocked, and only the end of
 * the "Imprisoned" talk let the player out (the King). Closing that talk, or logging out, left them in the cell for
 * good. Now a closed talk lets them out as the King does; Charlie repeats the password afterwards.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreeCellTest {
    @Test
    fun GameTestState.`closing the cell talk lets the player out as the king does`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                arrestedAndClosed()
                freed()
            }
        )

    @Test
    fun GameTestState.`a relog after the closed cell talk leaves the player out`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                arrestedAndClosed()
                relog()
                freed()
            }
        )

    /** The password from the skipped scene: Charlie repeats it once the player is out. */
    @Test
    fun GameTestState.`charlie repeats the password after a closed cell talk`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                arrestedAndClosed()
                talk("grandtree_charlie_multi")
                expectHeard("the password is Ka-Lu-Min")
                expectState(GrandTree.FREED)
            }
        )

    private fun PlaythroughBuilder.arrestedAndClosed() {
        forceState(GrandTree.JOURNAL)
        give("grandtree_journal")
        // Closed on Charlie's first line of the cell scene.
        talkAndClose("grandtree_glough", closeAfter = 7)
    }

    private fun PlaythroughBuilder.freed() {
        expectState(GrandTree.FREED)
        server("out of the cell") { player -> check(player.coords == CELL_EXIT) { "at ${player.coords}, not $CELL_EXIT" } }
    }

    private companion object {
        val CELL_EXIT = CoordGrid(2466, 3496, 3)
    }
}
