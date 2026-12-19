package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.jumpTo
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.startFight
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

/**
 * Agrith-Na-Na, the first boss.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleAgrithTest {
    @Test
    fun GameTestState.`he can be beaten, and flambeed comes for the player next`() =
        FinaleHits.recorded { hits ->
            finale(AgrithNaNa::class) {
                combat = true
                readyForFinale()
                enterArena(firstTime = true)
                server("no prayers in here") { check(AreaBlocks.prayerBlocked(it)) { "prayers work in the arena" } }
                expectNpc("hundred_minion1", near = RfdFinale.BOSS_POST, radius = 10)
                beat("hundred_minion1", maxTicks = 3000, heard = "NOOOooo...")
                server("wiki: 16 at most in melee") { assertEquals(setOf(16), hits.meleeMax("hundred_minion1")) }
                expectVarbit("hundred_minionskilled_tally", 1)
                idle(3)
                server("one banana, no bones") {
                    assertEquals(1, FinaleSight.onFloor("banana"), "bananas")
                    assertEquals(0, FinaleSight.onFloor("bones"), "bones")
                }
                expectNpc("hundred_minion2", near = RfdFinale.BOSS_POST, radius = 10)
                expectNpc("hundred_minion1", near = RfdFinale.BOSS_POST, radius = 12, present = false)
                // He comes for the player by himself, however soon after the last fight.
                startFight()
                endure(10)
                server("flambeed attacks") {
                    assertTrue(FinaleSight.attacks("hundred_minion2"), FinaleSight.look(it, "hundred_minion2"))
                }
            }
        }

    /** The player keeps away: to the other side of the arena whenever he has come close. */
    @Test
    fun GameTestState.`from afar he casts or teleports the player beside him, and walks up in between`() =
        FinaleHits.recorded { hits ->
            finale(AgrithNaNa::class) {
                combat = true
                readyForFinale()
                enterArena(firstTime = true)
                val west = RfdFinale.ARRIVAL
                val east = RfdFinale.BOSS_POST.translate(6, 0)
                var spot = west
                var pulled = 0
                var cameClose = 0
                server("start from afar") { it.jumpTo(spot) }
                server("count from here") { hits.all.clear() }
                repeat(160) {
                    server("get away again, and restore") {
                        it.restored()
                        val boss = checkNotNull(FinaleSight.at("hundred_minion1")) { "he is gone" }
                        // He is 3 tiles wide.
                        val gap = maxOf(boss.x - it.coords.x, it.coords.x - (boss.x + 2))
                        if (it.coords != spot) {
                            pulled++
                            assertTrue(gap <= 1, "the teleport ends at ${it.coords}, he is at $boss")
                        } else if (gap <= 3) {
                            cameClose++
                        }
                        if (gap <= 3) {
                            spot = if (boss.x - west.x > east.x - boss.x) west else east
                            it.jumpTo(spot)
                        }
                    }
                }
                server("every attack is one or the other, and both happen") {
                    val spells = hits.of(HitType.Magic)
                    val counts = "$pulled teleports, ${spells.size} spells, came close $cameClose times"
                    // One attack every 4 ticks. The odds are AgrithRulesTest's.
                    assertTrue(pulled + spells.size in 38..41, counts)
                    assertTrue(pulled > 0 && spells.isNotEmpty() && cameClose > 0, counts)
                    assertTrue(spells.max() in 1..16, "the hardest spell hit ${spells.max()}")
                    assertTrue(hits.of(HitType.Melee).isEmpty(), "melee from afar: ${hits.all}")
                }
            }
        }
}
