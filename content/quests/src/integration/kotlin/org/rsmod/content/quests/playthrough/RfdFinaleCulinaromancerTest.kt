package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

/**
 * The last fight and the end of the quest. His five minions are set as beaten at the start of every
 * test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleCulinaromancerTest {
    @Test
    fun GameTestState.`beating him completes the quest, pays the lamp and leaves the arena`() =
        FinaleHits.recorded { hits ->
            finale(CulinaromancerFight::class) {
                combat = true
                readyForFinale(beaten = 5)
                enterArena()
                expectNpc("hundred_culinaromancer_final", near = RfdFinale.BOSS_POST, radius = 10)
                // Attack level 10: against this player's Defence most of his swings miss, so they are counted.
                beat("hundred_culinaromancer_final", maxTicks = 1500, hurts = 0)
                server("he swung to the end, wiki: 11 at most") {
                    assertTrue(hits.of(HitType.Melee).size > 5, "${hits.of(HitType.Melee).size} swings")
                    assertEquals(setOf(11), hits.meleeMax("hundred_culinaromancer_final"))
                }
                idle(5)
                expectComplete()
                expectCarrying("hundred_rewardlamp")
                expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
                server("one cake, no bones") {
                    assertEquals(1, FinaleSight.onFloor("cake"), "cakes")
                    assertEquals(0, FinaleSight.onFloor("bones"), "bones")
                }
            }
        }

    /** Wiki "Recipe for Disaster": 20,000 experience in any skill of at least level 50. */
    @Test
    fun GameTestState.`the lamp gives 20,000 xp in a skill of level 50`() =
        finale(CulinaromancerFight::class, XpLampScript::class) {
            var before = 0
            give("hundred_rewardlamp")
            setLevel("fishing", 49)
            heldOp("hundred_rewardlamp", "Rub", settle = false)
            pauseButton("xpreward:universe", FISHING_SUB)
            expectCarrying("hundred_rewardlamp")
            setLevel("fishing", 50)
            server("fishing xp before") { before = it.statMap.getXP(stats.fishing) }
            heldOp("hundred_rewardlamp", "Rub", settle = false)
            pauseButton("xpreward:universe", FISHING_SUB)
            expectNotCarrying("hundred_rewardlamp")
            server("20,000 fishing xp, at the player's rate") {
                val expected = (20_000 * it.skillXpRate(stats.fishing) * it.globalXpRate).toInt()
                assertEquals(expected, it.statMap.getXP(stats.fishing) - before, "lamp xp")
            }
        }

    @Test
    fun GameTestState.`his spell hurts from afar, never for more than 25`() =
        finale(CulinaromancerFight::class) {
            combat = true
            readyForFinale(beaten = 5)
            enterArena()
            var hurt = 0
            val seen = ArrayList<String>()
            server("real hitpoints") { it.setFeature(Feature.InfiniteHealth, false) }
            repeat(20) {
                server("heal") { it.statMap.setCurrentLevel(stats.hitpoints, 99.toByte()) }
                repeat(3) {
                    idle(1)
                    server("look") { seen += FinaleSight.look(it, "hundred_culinaromancer_final") }
                }
                server("one spell at most") {
                    val lost = 99 - it.hitpoints
                    assertTrue(lost <= 25, "lost $lost in one spell")
                    hurt += lost
                }
            }
            server("some of them landed") { assertTrue(hurt > 0, "no spell landed:\n${seen.joinToString("\n")}") }
        }

    private companion object {
        /** The lamp picker's button for Fishing (XpLampScript's key 15, less 1). */
        const val FISHING_SUB = 14
    }
}
