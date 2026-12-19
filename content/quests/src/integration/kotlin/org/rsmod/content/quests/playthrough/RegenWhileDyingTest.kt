package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.timers
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.startFight
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/**
 * A hitpoint regained between the killing hit and the end of the death (rsmod-backlog#1297 for an npc,
 * #1288 for a player): whoever is dying stays dead. In the finale's arena, where both were found.
 *
 * Set by hand: when the regeneration is due, and that the dying boss's next attack is due. The killing hits
 * are sent by the test and land as any other.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RegenWhileDyingTest {
    /**
     * Tick 1: the killing hit. Tick 2: the hitpoint comes back, and after it, in the same tick, the death
     * starts. The arena then orders a boss with hitpoints to attack, which he does as he is removed.
     */
    @Test
    fun GameTestState.`a boss whose next hitpoint comes just after the killing hit doesn't attack again`() =
        finale(AgrithNaNa::class) {
            combat = true
            readyForFinale()
            enterArena(firstTime = true)
            // He walks up to the player.
            endure(12)
            var him: Npc? = null
            server("he falls, with his next hitpoint due in 2 ticks") {
                val boss = checkNotNull(FinaleSight.npc(AGRITH)) { "no boss" }
                him = boss
                it.restored()
                boss.regenClock = 1
                FinaleSight.hit(AGRITH, by = it, damage = boss.hitpoints)
            }
            server("down, and his death hasn't started") {
                val boss = checkNotNull(him)
                assertEquals(0, boss.hitpoints, "hitpoints after the killing hit")
                assertFalse(boss.isDelayed, "the death has already started: this test shows nothing")
            }
            var regained = 0
            var combatWhileDying = -1
            var combatAfter = -1
            repeat(DEATH_TICKS) {
                server("watch", keepModal = true) { player ->
                    val boss = checkNotNull(him)
                    val combat = player.vars[varps.lastcombat]
                    if (boss.isSlotAssigned) {
                        regained = maxOf(regained, boss.hitpoints)
                        combatWhileDying = combat
                        boss.actionDelay = 0
                    } else if (combatAfter == -1) {
                        combatAfter = combat
                    }
                }
            }
            server("he is gone and did nothing more", keepModal = true) {
                assertTrue(combatWhileDying != -1 && combatAfter != -1, "he didn't die within $DEATH_TICKS ticks")
                assertEquals(
                    combatWhileDying,
                    combatAfter,
                    "he attacked as he was removed (he had regained $regained): the player's last combat tick",
                )
                assertEquals(0, regained, "hitpoints regained while dying")
            }
            expectVarbit("hundred_minionskilled_tally", 1)
            startFight()
        }

    /**
     * As RfdFinaleCulinaromancerTest's "a player who falls with him has won, and dies as usual", with the
     * player's regeneration due from the tick of the killing hit on.
     */
    @Test
    fun GameTestState.`a player whose next hitpoint comes while they die still dies`() =
        finale(CulinaromancerFight::class, PlayerDeathScript::class, StatRegenScript::class) {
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
                it.softTimer(timers.health_regen, 1)
            }
            var fell = false
            var wonAt = -1
            var regained = 0
            repeat(20) {
                server("watch", keepModal = true) { player ->
                    val now = player.hitpoints
                    if (now <= FEW) {
                        fell = true
                        regained = maxOf(regained, now)
                        if (wonAt == -1 && player.questState(RFD_FINALE) == RFD_FINALE.complete) wonAt = now
                        // One hitpoint is enough: back to the usual 100 ticks.
                        if (now > 0) player.softTimer(timers.health_regen, constants.health_regen_interval)
                    }
                }
            }
            server("died and came back") {
                assertTrue(fell, "the killing hit didn't land: this test shows nothing")
                assertTrue(wonAt != -1, "the win didn't come during the death: this test shows nothing")
                assertEquals(99, it.hitpoints, "hitpoints after the death (the win came at $wonAt)")
                assertFalse(RfdFinale.inArena(it.coords), "still at ${it.coords}")
                assertEquals(0, regained, "hitpoints regained while dying")
            }
            expectMessage("Oh dear, you are dead!")
            expectComplete()
        }

    private companion object {
        const val AGRITH = "hundred_minion1"
        const val HIM = "hundred_culinaromancer_final"

        /** Longer than his death lasts. */
        const val DEATH_TICKS = 15

        /** No fight leaves the player this low here: at most this many, and the killing hit has landed. */
        const val FEW = 5
    }
}
