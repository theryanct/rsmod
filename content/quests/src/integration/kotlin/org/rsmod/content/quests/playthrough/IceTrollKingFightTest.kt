package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls
import org.rsmod.game.hit.HitType

/**
 * The Ice Troll King (boss spec ice_troll_king): his spell freezes for 8 ticks (ours, Ice Rush's); Protect from Magic stops
 * it (Wiki); from afar only his rocks, at most 7 (Wiki).
 */
@Execution(ExecutionMode.SAME_THREAD)
class IceTrollKingFightTest {
    @Test
    fun GameTestState.`beside him his spell freezes for 8 ticks`() =
        FinaleHits.recorded { hits ->
            onBossField(KING, FremennikIslesTrolls::class) { boss ->
                val streaks = ArrayList<Int>()
                var streak = 0
                fightsPlayer(boss, ticks = 300) {
                    if (player.isFrozen()) streak++ else if (streak > 0) streaks += streak.also { streak = 0 }
                    false
                }
                val spells = hits.all.filter { it.type == HitType.Magic }.map { it.damage }
                assertTrue(spells.isNotEmpty(), "his spells: ${hits.all}")
                assertTrue(spells.all { it <= 11 }, "magic max 11: $spells")
                assertTrue(streaks.isNotEmpty(), "frozen at all (spells $spells)")
                assertEquals(8, streaks.max(), "the longest freeze: $streaks")
            }
        }

    /** Wiki: "Protect from Magic will also stop his attack that is similar to Ice Barrage". */
    @Test
    fun GameTestState.`Protect from Magic stops his spell and its freeze`() =
        FinaleHits.recorded { hits ->
            onBossField(KING, FremennikIslesTrolls::class) { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
                var frozen = false
                fightsPlayer(boss, ticks = 300) {
                    frozen = frozen || player.isFrozen()
                    false
                }
                val spells = hits.all.filter { it.type == HitType.Magic }.map { it.damage }
                assertTrue(spells.isNotEmpty(), "his spells: ${hits.all}")
                assertTrue(spells.all { it == 0 }, "under the prayer: $spells")
                assertEquals(false, frozen, "frozen under the prayer")
            }
        }

    /** Wiki: "standing at a distance where he will only use Ranged attacks"; his rocks hit 7 at most. */
    @Test
    fun GameTestState.`from afar he only throws rocks`() =
        FinaleHits.recorded { hits ->
            onBossField(KING, FremennikIslesTrolls::class, distance = 6) { boss ->
                fightsPlayer(boss, ticks = 200) { false }
                assertTrue(hits.all.size >= 10, "his attacks: ${hits.all}")
                assertTrue(hits.all.all { it.type == HitType.Ranged && it.damage <= 7 }, "only rocks of 7 at most: ${hits.all}")
            }
        }

    private companion object {
        const val KING = "fris_troll_king_true"
    }
}
