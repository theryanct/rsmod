package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Maze

/**
 * Dragon Slayer II's saved number after a key piece: 125 + the pieces found, never lower than it was. Saves hold these
 * numbers, so they are written out here and don't come from our constants.
 *
 * The maze's plinth gives the last piece each time, the others are set as found before it: every mix of the other three,
 * so 1 to 4 pieces. None found can't happen here: a piece is always marked as found before they are counted.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2KeyPiecesTest {
    @Test
    fun GameTestState.`each piece saves 125 plus the pieces found`() =
        atThePlinth {
            for (others in MIXES) takePiece(others, before = 125 + others.size, after = 126 + others.size)
        }

    @Test
    fun GameTestState.`a number that lags behind catches up`() =
        atThePlinth {
            for (others in MIXES) takePiece(others, before = 125, after = 126 + others.size)
        }

    @Test
    fun GameTestState.`a higher number stays`() =
        atThePlinth {
            for (higher in 127..129) takePiece(emptyList(), before = higher, after = higher)
            for (later in listOf(130, 135, 170)) takePiece(OTHERS, before = later, after = later)
        }

    private fun GameTestState.atThePlinth(steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, DragonSlayerII::class, Ds2Maze::class) {
                setVarbit("ds2", 125)
                standAt(Ds2Maze.BY_CENTRE, teleport = true)
                steps()
            }
        )

    private fun PlaythroughBuilder.takePiece(others: List<Pair<String, Int>>, before: Int, after: Int) {
        for ((varbit, _) in OTHERS) setVarbit(varbit, 0)
        for ((varbit, found) in others) setVarbit(varbit, found)
        setVarbit("ds2_karam", 0)
        setVarbit("ds2", before)
        server("an empty inventory") { player -> for (slot in 0..27) player.inv[slot] = null }
        locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
        expectCarrying("dragonkin_key_karam")
        expectVarbit("ds2_karam", 20)
        expectState(after)
    }

    private companion object {
        /** The other pieces' varbits with the number each has once its piece is found. */
        val OTHERS = listOf("ds2_mory" to 55, "ds2_zeah" to 35, "ds2_frem" to 35)

        /** Every mix of them, from none to all three. */
        val MIXES = (0..7).map { mix -> OTHERS.filterIndexed { i, _ -> mix shr i and 1 == 1 } }
    }
}
