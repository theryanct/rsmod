package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.myarmsbigadventure.MyArmsBigAdventure
import org.rsmod.game.hit.HitType

/**
 * The Giant Roc (boss spec giant_roc): its buffet throws the player back (Wiki), 3 tiles (Dad's numbers, ours), also from
 * afar; from afar otherwise only its rocks, 20 at most (Wiki).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantRocFightTest {
    @Test
    fun GameTestState.`its buffet throws the player 3 tiles away`() =
        onBossField(ROC, MyArmsBigAdventure::class) { boss ->
            val start = player.coords
            var farthest = 0
            val seen =
                fightsPlayer(boss, ticks = 400) {
                    farthest = maxOf(farthest, player.coords.chebyshevDistance(start))
                    farthest > 0
                }
            assertEquals(3, farthest, "thrown from $start to ${player.coords} $seen")
        }

    /** Wiki: in a safespot "the only thing you have to worry about is the Roc's buffeting wings". */
    @Test
    fun GameTestState.`from afar it throws rocks and buffets`() =
        FinaleHits.recorded { hits ->
            onBossField(ROC, MyArmsBigAdventure::class, distance = 7) { boss ->
                // Until it stands beside the player (it walks up between its attacks).
                val seen = fightsPlayer(boss, ticks = 400) { boss.coords.chebyshevDistance(player.coords) <= 1 }
                val rocks = hits.all.filter { it.type == HitType.Ranged }.map { it.damage }
                assertTrue(rocks.isNotEmpty(), "rocks: ${hits.all} $seen")
                assertTrue(rocks.all { it <= 20 }, "rocks of 20 at most: $rocks")
                assertTrue(hits.all.none { it.type == HitType.Melee }, "no melee from afar: ${hits.all}")
            }
        }

    private companion object {
        const val ROC = "myarm_giant_roc"
    }
}
