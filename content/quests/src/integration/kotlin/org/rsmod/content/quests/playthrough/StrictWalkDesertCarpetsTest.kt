package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.totc.TailOfTwoCats
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.map.CoordGrid

/**
 * A Tail of Two Cats strict step 22 (run 52149197672): no route from Draynor to the Sphinx in Sophanem. The way is the
 * Shantay Pass (a pass, which the walker plans the gate south with only while one is held) and Ali Morrisane's carpets
 * (Wiki "Magic carpet"): the Pass to north Pollnivneach, south Pollnivneach to Sophanem. Home is the same carpets back;
 * the walker had no Pollnivneach -> Shantay Pass leg (MagicCarpets.kt has it, 58 ticks), so home was the desert on foot.
 * Both ways here, from north of the Pass into Sophanem's gate and back; every move is a strict walk.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkDesertCarpetsTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from north of the shantay pass into sophanem by carpet and back`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(TOTC, TailOfTwoCats::class) {
                // Tail of Two Cats' own setup: Sophanem's gate is past Icthlarin's Little Helper.
                completeOtherQuest(GERTRUDES_CAT)
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                give("shantay_pass")
                standAt(NORTH_OF_PASS, teleport = true)
                standAt(INSIDE_SOPHANEM)
                expectNear(INSIDE_SOPHANEM, radius = 0)
                // The gate took the pass (ShantayPass.kt).
                expectNotCarrying("shantay_pass")
                standAt(NORTH_OF_PASS)
                expectNear(NORTH_OF_PASS, radius = 0)
            }
        )
    }

    private companion object {
        /** shantay_pass_henge_doorway's north landing (loc_transports.tsv, loc 4031). */
        val NORTH_OF_PASS = CoordGrid(3304, 3117, 0)

        /** Sophanem's gate, the inside landing (loc_transports.tsv, loc 20391). */
        val INSIDE_SOPHANEM = CoordGrid(3283, 2809, 0)
    }
}
