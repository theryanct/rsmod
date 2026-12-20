package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.Dessourt
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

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
            beat("hundred_minion4", maxTicks = 1500)
            expectVarbit("hundred_minionskilled_tally", 4)
            idle(3)
            expectNpc("hundred_minion5_air", near = RfdFinale.BOSS_POST, radius = 10)
            expectNotOnFloor("bones", near = RfdFinale.BOSS_POST, radius = 14)
            pickUp("chocolate_dust", near = RfdFinale.BOSS_POST, radius = 14, placeIfMissing = false)
            expectCarrying("chocolate_dust")
        }

    /** Then diagonally: he can't swing from there, so he has to step round to a side first. */
    @Test
    fun GameTestState.`he throws once from afar, then comes over to fight, diagonally too`() =
        FinaleHits.recorded { hits ->
            finale(Dessourt::class) {
                combat = true
                readyForFinale(beaten = 3)
                enterArena()
                val seen = ArrayList<String>()
                var fromAfar = 0
                repeat(60) {
                    server("look, and restore") {
                        seen += "${hits.all.size} hits; ${FinaleSight.look(it, "hundred_minion4")}"
                        val away = FinaleSight.at("hundred_minion4")?.chebyshevDistance(it.coords) ?: 0
                        if (away > 1) fromAfar = hits.all.size
                        it.restored()
                    }
                }
                server("the bananas, two 5s, came first and melee after") {
                    val first = hits.all.take(2).map { it.type to it.damage }
                    assertEquals(listOf(HitType.Magic to 5, HitType.Ranged to 5), first)
                    assertEquals(2, fromAfar, "hits before he reached the player:\n${seen.joinToString("\n")}")
                    val melee = hits.of(HitType.Melee)
                    assertTrue(melee.size > 2 && melee.max() <= 19, "swings $melee:\n${seen.joinToString("\n")}")
                }
                server("wiki: 19 at most in melee") { assertEquals(setOf(19), hits.meleeMax("hundred_minion4")) }
                server("he stands east of the player, so one tile south is diagonal") {
                    assertEquals(RfdFinale.ARRIVAL.translate(1, 0), FinaleSight.at("hundred_minion4"))
                }
                standAt(RfdFinale.ARRIVAL.translate(0, -1), teleport = true)
                server("only what he does from here on") { hits.all.clear() }
                endure(45)
                server("he still fights in melee") {
                    assertTrue(hits.of(HitType.Melee).size > 2, "${hits.of(HitType.Melee).size} swings: ${hits.all}")
                }
            }
        }
}
