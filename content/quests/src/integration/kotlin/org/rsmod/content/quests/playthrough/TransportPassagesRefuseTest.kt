package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportPassages
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * generic-locs' TransportPassages refusal with a dialogue ([TransportPassages.register]'s `refuse`), on one real row
 * (the Eclipse antechamber's way back to the Streambound Cavern, which no content hooks), strict, on the real map:
 * - without a refusal the row runs as before, at once, to its landing;
 * - refused with the lines read to the end: the player stays on their own side;
 * - refused with the chat closed after the first line: the same, and a relog keeps them there;
 * - allowed once the refusal says so (here, a stage), landing where the row says;
 * - taken off again, the row runs as before.
 *
 * Same-thread and isolated: TransportPassages is global.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class TransportPassagesRefuseTest {
    @AfterEach
    fun reset() {
        TransportPassages.unregister(OWNER, BIG_ID, ROW)
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`a row without the refusal is unchanged, a refused player stays put, an allowed one passes`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class) {
                // No refusal on the row: through at once.
                pass()
                server("the test's refusal on the row") {
                    TransportPassages.register(OWNER, BIG_ID, ROW, refuse = {
                        if (player.questState(PERILOUS_MOONS) >= PerilousMoons.CAM_TORUM) {
                            false
                        } else {
                            mesbox(FIRST)
                            mesbox(SECOND)
                            true
                        }
                    })
                }
                // Refused, every line read.
                forceState(0)
                standAt(STAND, teleport = true)
                locOp(BIG, OP, near = ROW, radius = 0, expectDialogue = true)
                expectNear(STAND, radius = 0, walkable = true)
                // Refused, the chat closed after its first line; a relog keeps the player on their side.
                locOp(BIG, OP, near = ROW, radius = 0, expectDialogue = true, closeAt = CloseAt.AfterPages(1))
                expectNear(STAND, radius = 0, walkable = true)
                relogHere()
                expectNear(STAND, radius = 0, walkable = true)
                // Allowed at the stage.
                forceState(PerilousMoons.CAM_TORUM)
                pass()
                // Taken off: as before, at stage 0 too.
                server("the test's refusal off the row") { TransportPassages.unregister(OWNER, BIG_ID, ROW) }
                forceState(0)
                pass()
            }
        )
    }

    private fun PlaythroughBuilder.pass() {
        standAt(STAND, teleport = true)
        locOp(BIG, OP, near = ROW, radius = 0)
        expectNear(LAND, radius = 0, walkable = true)
    }

    private companion object {
        const val OWNER = "TransportPassagesRefuseTest"
        const val BIG = "pmoon_telebox_3x3"
        /** pmoon_telebox_3x3's id, as loc_transports_hand.tsv's rows give it. */
        const val BIG_ID = 51377
        const val OP = "Pass-through"
        const val FIRST = "The way is shut, for now."
        const val SECOND = "Come back later."

        /** The row's origin (its loc's tile), where a player stands to use it, and its landing. */
        val ROW = CoordGrid(1458, 9631, 0)
        val STAND = CoordGrid(1461, 9632, 0)
        val LAND = CoordGrid(1510, 9675, 0)
    }
}
