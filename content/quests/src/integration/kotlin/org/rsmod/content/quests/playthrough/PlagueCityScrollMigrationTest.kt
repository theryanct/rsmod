package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.plaguecity.PlagueCity
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY

/**
 * Reading Plague City's scroll learns Ardougne Teleport (30). Saves that finished under the old
 * code sit at 29 with the scroll used up: login learns it for them. A save still holding the scroll
 * stays at 29 until the scroll is read.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlagueCityScrollMigrationTest {
    @Test
    fun GameTestState.`a finished save without the scroll learns ardougne teleport at login`() =
        runPlaythrough(
            playthrough(PLAGUE_CITY, PlagueCity::class) {
                forceState(PlagueCity.COMPLETE)
                relog()
                expectState(PlagueCity.SCROLL_READ)
            }
        )

    @Test
    fun GameTestState.`a finished save still holding the scroll stays until it is read`() =
        runPlaythrough(
            playthrough(PLAGUE_CITY, PlagueCity::class) {
                forceState(PlagueCity.COMPLETE)
                give("ardougnescroll")
                relog()
                expectState(PlagueCity.COMPLETE)
            }
        )
}
