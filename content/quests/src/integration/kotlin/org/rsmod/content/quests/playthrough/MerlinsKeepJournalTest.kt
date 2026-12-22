package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.map.CoordGrid

/**
 * Merlin's Crystal journal inside Keep Le Faye (rsmod-backlog#1287 follow-up): "Climb to the top floor" shows inside
 * the keep's walls, on the real map an octagon (its first floor's ground) plus the crate's store on the ground floor.
 * The old box showed it on ground outside the east corners and not on the first floor's west row (x 2763).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MerlinsKeepJournalTest {
    @Test
    fun GameTestState.`the keep's journal step follows its walls`() =
        runPlaythrough(
            playthrough(MERLINS_CRYSTAL, MerlinsCrystal::class) {
                forceState(MerlinsCrystal.KEEP)
                for ((at, inside) in TILES) {
                    standAt(at, teleport = true)
                    server("journal at $at, inside the keep: $inside") { player ->
                        val shown = QuestJournalText.currentText(player, MERLINS_CRYSTAL.listRow)
                        check(player.coords == at) { "stood at ${player.coords}, not $at" }
                        check(shown.isNotBlank() && ("Climb to the top floor" in shown) == inside) {
                            "at $at the journal says: $shown"
                        }
                    }
                }
            }
        )

    private companion object {
        val TILES =
            listOf(
                CoordGrid(2763, 3401, 1) to true, // first floor, west row
                CoordGrid(2763, 3403, 1) to true,
                CoordGrid(2767, 3403, 1) to true,
                CoordGrid(2778, 3401, 0) to true, // the crate's store
                CoordGrid(2779, 3409, 0) to false, // outside the north-east corner
                CoordGrid(2780, 3395, 0) to false, // outside the south-east corner
                CoordGrid(2785, 3395, 0) to false,
            )
    }
}
