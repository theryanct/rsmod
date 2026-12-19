package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.jumpTo
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.scope
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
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
        finale(CulinaromancerFight::class) {
            combat = true
            readyForFinale(beaten = 5)
            enterArena()
            expectNpc("hundred_culinaromancer_final", near = RfdFinale.BOSS_POST, radius = 10)
            // Attack level 10: against this player's Defence most of his swings miss.
            beat("hundred_culinaromancer_final", maxTicks = 1500, hurts = 0)
            idle(5)
            expectComplete()
            expectCarrying("hundred_rewardlamp")
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
            server("one cake, no bones") {
                assertEquals(1, FinaleSight.onFloor("cake"), "cakes")
                assertEquals(0, FinaleSight.onFloor("bones"), "bones")
            }
        }

    /** Wiki: "25 (Magic), 11 (Crush)". */
    @Test
    fun GameTestState.`he comes to the player and uses both his fists and his spell`() =
        FinaleHits.recorded { hits ->
            finale(CulinaromancerFight::class) {
                combat = true
                readyForFinale(beaten = 5)
                enterArena()
                // About 100 spells: 1 in 3 lands, and the hardest must be more than his fists can do.
                endure(800)
                server("both, about as often") {
                    val swings = hits.of(HitType.Melee)
                    val spells = hits.of(HitType.Magic)
                    val counts = "swings $swings, spells $spells"
                    assertTrue(swings.size > 60 && spells.size > 60, counts)
                    assertTrue(spells.max() in 12..25, counts)
                    assertEquals(setOf(11), hits.meleeMax(HIM))
                }
            }
        }

    /** Wiki: "he won't be able to hit you if you keep your distance". */
    @Test
    fun GameTestState.`he can't hit a player who keeps away, though he comes after them`() =
        FinaleHits.recorded { hits ->
            finale(CulinaromancerFight::class) {
                combat = true
                readyForFinale(beaten = 5)
                enterArena()
                val west = RfdFinale.ARRIVAL
                val east = RfdFinale.BOSS_POST.translate(6, 0)
                var cameClose = 0
                server("start from afar") { it.jumpTo(east) }
                server("count from here") { hits.all.clear() }
                repeat(120) {
                    server("get away when he is close") {
                        val him = checkNotNull(FinaleSight.at(HIM)) { "he is gone" }
                        if (him.chebyshevDistance(it.coords) <= 3) {
                            cameClose++
                            it.jumpTo(if (him.x - west.x > east.x - him.x) west else east)
                        }
                    }
                }
                server("never hit") {
                    assertTrue(cameClose > 3, "he came close $cameClose times")
                    assertTrue(hits.all.isEmpty(), "${hits.all}")
                }
            }
        }

    /** The last scene must not cut the death short: the player would stay alive at 0 hitpoints. */
    @Test
    fun GameTestState.`a player who falls with him has won, and dies as usual`() =
        finale(CulinaromancerFight::class, PlayerDeathScript::class) {
            combat = true
            readyForFinale(beaten = 5)
            enterArena()
            server("real hitpoints") {
                it.restored()
                it.setFeature(Feature.InfiniteHealth, false)
            }
            server("he falls first, the player before he is gone") {
                FinaleSight.hit(HIM, by = it, damage = 150)
                it.queueHit(delay = 3, type = HitType.Typeless, damage = 200)
            }
            var wonWhileDying = false
            repeat(20) {
                server("watch", keepModal = true) {
                    if (it.questState(RFD_FINALE) == RFD_FINALE.complete && it.hitpoints <= 0) wonWhileDying = true
                }
            }
            server("died and came back") {
                assertTrue(wonWhileDying, "the win didn't come during the death: this test shows nothing")
                assertEquals(99, it.hitpoints, "hitpoints")
                assertTrue(!RfdFinale.inArena(it.coords), "still at ${it.coords}")
            }
            expectMessage("Oh dear, you are dead!")
            expectMessage("completed a quest: <col=7f0000>Defeating the Culinaromancer")
            expectComplete()
            expectCarrying("hundred_rewardlamp")
        }

    @Test
    fun GameTestState.`logging out in the last scene keeps the quest and its lamp, and ends in the castle`() =
        finale(CulinaromancerFight::class) {
            lastScene()
            relogHere(restart = false)
            idle(5)
            expectComplete()
            expectCarrying("hundred_rewardlamp")
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    /** Wiki "Antique lamp": it "will drop at your feet when you return to the Lumbridge castle". */
    @Test
    fun GameTestState.`with a full inventory the lamp waits in the castle, however long the scene is left open`() =
        finale(CulinaromancerFight::class) {
            lastScene(sharks = 28)
            repeat(220) { server("leave the chat open", keepModal = true) {} }
            server("close it") { player -> with(scope) { player.ifClose() } }
            idle(2)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
            expectNotCarrying("hundred_rewardlamp")
            server("make room") { player -> player.inv[0] = null }
            pickUp("hundred_rewardlamp", near = RfdFinale.CASTLE_SIDE, radius = 2, placeIfMissing = false)
            expectCarrying("hundred_rewardlamp")
        }

    /** He has just been beaten: the quest is done, the player still in the arena with his last lines open. */
    private fun PlaythroughBuilder.lastScene(sharks: Int = 0) {
        combat = true
        readyForFinale(beaten = 5)
        if (sharks > 0) give("shark", sharks)
        enterArena()
        server("he falls") { FinaleSight.hit(HIM, by = it, damage = 150) }
        repeat(10) { server("watch", keepModal = true) {} }
        server("won, and not out yet", keepModal = true) {
            assertEquals(RFD_FINALE.complete, it.questState(RFD_FINALE), "quest state")
            assertTrue(RfdFinale.inArena(it.coords), "already at ${it.coords}")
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

    private companion object {
        const val HIM = "hundred_culinaromancer_final"

        /** The lamp picker's button for Fishing (XpLampScript's key 15, less 1). */
        const val FISHING_SUB = 14
    }
}
