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
                // Protect from Missiles stops his giant swing (Wiki), which would throw the player 3 tiles off: from there
                // he only throws rocks, and this player doesn't walk back (run 50688093168: no spell in 300 ticks).
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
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
                // No giant swing under the prayer, so no stun runs on from a freeze.
                assertTrue(8 in streaks, "a freeze of 8 ticks: $streaks")
                assertTrue(streaks.all { it <= 8 }, "no hold past a freeze: $streaks")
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

    /** Wiki: his special "will send players flying across the battleground": 3 tiles straight away (Dad's numbers, ours). */
    @Test
    fun GameTestState.`his giant swing throws the player 3 tiles away`() =
        onBossField(KING, FremennikIslesTrolls::class) { boss ->
            val start = player.coords
            var farthest = 0
            val seen =
                fightsPlayer(boss, ticks = 300) {
                    farthest = maxOf(farthest, player.coords.chebyshevDistance(start))
                    farthest > 0
                }
            assertEquals(3, farthest, "thrown from $start to ${player.coords} $seen")
            assertEquals(start.z, player.coords.z, "straight away from him (west): ${player.coords}")
        }

    /** Wiki: it "can be negated with Protect from Magic or Protect from Missiles". */
    @Test
    fun GameTestState.`Protect from Missiles stops his giant swing`() =
        onBossField(KING, FremennikIslesTrolls::class) { boss ->
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            val start = player.coords
            fightsPlayer(boss, ticks = 300)
            assertEquals(start, player.coords, "never thrown")
        }

    /**
     * Wiki: "Using Protect from Melee results in the Troll King knocking the player into the cave wall for very high
     * damage": the prayer doesn't make his swing safe. It still throws, and its 16 still hurts (his plain blows don't).
     */
    @Test
    fun GameTestState.`Protect from Melee doesn't stop his giant swing`() =
        FinaleHits.recorded { hits ->
            onBossField(KING, FremennikIslesTrolls::class) { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
                val start = player.coords
                var farthest = 0
                fightsPlayer(boss, ticks = 300) {
                    farthest = maxOf(farthest, player.coords.chebyshevDistance(start))
                    false
                }
                assertTrue(farthest > 0, "never thrown under Protect from Melee: ${hits.all}")
                val swings = hits.all.filter { it.type == HitType.Typeless }.map { it.damage }
                assertTrue(swings.any { it > 0 }, "his swing hurt under the prayer: ${hits.all}")
                assertTrue(swings.all { it <= 16 }, "his swing's max 16 (Wiki, special): $swings")
                val blows = hits.all.filter { it.type == HitType.Melee }.map { it.damage }
                assertTrue(blows.all { it == 0 }, "his plain blows under the prayer: $blows")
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
