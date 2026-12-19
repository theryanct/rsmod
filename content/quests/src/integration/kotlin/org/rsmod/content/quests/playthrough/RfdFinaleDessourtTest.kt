package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.Dessourt
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale

/**
 * Dessourt. The three bosses before him are set as beaten at the start of every test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleDessourtTest {
    @Test
    fun GameTestState.`he can be beaten, and the gelatinnoth mother is next`() =
        finale(Dessourt::class) {
            combat = true
            readyForFinale(beaten = 3)
            enterArena()
            fightToDeath("hundred_minion4", at = RfdFinale.BOSS_POST, maxTicks = 1500, spawned = true, then = emptyList())
            expectVarbit("hundred_minionskilled_tally", 4)
            idle(3)
            expectNpc("hundred_minion5_air", near = RfdFinale.BOSS_POST, radius = 10)
        }

    @Test
    fun GameTestState.`he throws bananas for two 5s from afar, then comes to the player`() =
        finale(Dessourt::class) {
            combat = true
            readyForFinale(beaten = 3)
            server("real hitpoints") { it.setFeature(Feature.InfiniteHealth, false) }
            enterArena()
            var first = 0
            repeat(8) {
                server("hitpoints lost so far") { if (first == 0) first = 99 - it.hitpoints }
            }
            server("the bananas came first") { assertEquals(10, first, "the first hitpoints lost") }
            server("invulnerable again") { it.setFeature(Feature.InfiniteHealth, true) }
            idle(10)
            expectNpc("hundred_minion4", near = RfdFinale.ARRIVAL, radius = 3)
        }
}
