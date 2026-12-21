package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bearyoursoul.BearYourSoul
import org.rsmod.content.quests.bearyoursoul.BearYourSoul.Companion.BEAR_YOUR_SOUL
import org.rsmod.map.CoordGrid

/**
 * Strict play of Bear Your Soul stops at step 13 (B4 strict run 50774040529): no route from the Arceuus crypt to the
 * Key Master in Cerberus' Lair (the search hit its 300,000 cap). The lair's only way in is the Taverley Dungeon cave
 * crawl in quest code (BearYourSoul.enterLair), which the walker doesn't know (#1306). Is a player stuck there? No, if
 * the crawl works at that stage: from the crawl's own side of Taverley Dungeon, this crawls in, in strict mode, and
 * has the Key Master repair the soul bearer. (Getting from Kourend to Taverley Dungeon is ordinary world travel.)
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkBearYourSoulTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into cerberus' lair by the crawl to the key master`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class) {
                forceState(BearYourSoul.TOLD)
                give("arceuus_soulbearer_damaged")
                standAt(TAVERLEY_SIDE, teleport = true)
                locOp("hellhound_cave_entrance_a_01", "Crawl", near = TAVERLEY_SIDE, radius = 8)
                expectNear(LAIR_ARRIVAL, radius = 2)
                talk("keeper_of_keys", at = KEY_MASTER, options = listOf("Thanks, I will."))
                expectComplete()
                expectCarrying("arceuus_soulbearer")
            }
        )
    }

    private companion object {
        /** BearYourSoul.kt: where the lair's crawl back puts you (Taverley Dungeon), and the lair's arrival. */
        val TAVERLEY_SIDE = CoordGrid(2872, 9847, 0)
        val LAIR_ARRIVAL = CoordGrid(1310, 1239, 0)
        /** BearYourSoulPlaythroughTest KEY_MASTER (0_20_19_30_35). */
        val KEY_MASTER = CoordGrid(1310, 1251, 0)
    }
}
