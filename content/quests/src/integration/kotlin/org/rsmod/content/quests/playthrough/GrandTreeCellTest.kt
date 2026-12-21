package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.map.CoordGrid

/**
 * Glough's cell (rsmod-backlog#1287 follow-up): its door has no options, and only the end of the "Imprisoned" talk
 * let the player out. Closing that talk (or logging out) left them in the cell for good. Wiki Quick guide: after the
 * arrest, "Talk to Charlie; he will tell you about the shipyard ... The king appears": talking to Charlie in the
 * cell plays the scene again and the King lets the player out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreeCellTest {
    @Test
    fun GameTestState.`closing the cell talk then talking to charlie lets the player out`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                arrestedAndClosed()
                talk("grandtree_charlie_multi", from = CELL) // through the bars, from inside the cell
                freed()
            }
        )

    @Test
    fun GameTestState.`a player who logs out in the cell gets out through charlie`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                arrestedAndClosed()
                relog()
                server("still in the cell after the relog") { player ->
                    check(player.coords == CELL) { "at ${player.coords}, not in the cell" }
                }
                talk("grandtree_charlie_multi", from = CELL) // through the bars, from inside the cell
                freed()
            }
        )

    /** Outside the cell at 70 Charlie has nothing new: he doesn't free a player who was never jailed. */
    @Test
    fun GameTestState.`charlie outside the cell at the journal step changes nothing`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                forceState(GrandTree.JOURNAL)
                standAt(CELL_EXIT, teleport = true)
                talk("grandtree_charlie_multi")
                expectState(GrandTree.JOURNAL)
            }
        )

    private fun PlaythroughBuilder.arrestedAndClosed() {
        forceState(GrandTree.JOURNAL)
        give("grandtree_journal")
        talkAndClose("grandtree_glough", closeAfter = 7)
        server("in the cell") { player -> check(player.coords == CELL) { "jailed at ${player.coords}, not $CELL" } }
        expectState(GrandTree.JOURNAL)
    }

    private fun PlaythroughBuilder.freed() {
        expectState(GrandTree.FREED)
        server("out of the cell") { player -> check(player.coords == CELL_EXIT) { "at ${player.coords}, not $CELL_EXIT" } }
    }

    private companion object {
        val CELL = CoordGrid(2464, 3496, 3)
        val CELL_EXIT = CoordGrid(2466, 3496, 3)
    }
}
