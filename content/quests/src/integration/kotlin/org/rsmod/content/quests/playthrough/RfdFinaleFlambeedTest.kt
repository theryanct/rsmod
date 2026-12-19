package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.banked
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.carries
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.leaveArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.wields
import org.rsmod.content.quests.recipefordisaster.finale.Flambeed
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

/**
 * Flambeed knocks the weapon out of a hand without ice gloves, and the weapon is never lost. Agrith-Na-Na
 * is set as beaten at the start of every test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleFlambeedTest {
    @Test
    fun GameTestState.`without ice gloves the weapon goes to the inventory`() =
        finale(Flambeed::class) {
            combat = true
            readyForFinale(beaten = 1)
            enterArena()
            disarmed()
            server("the whip is in the inventory") { assertEquals(1, it.carries("abyssal_whip")) }
        }

    @Test
    fun GameTestState.`with ice gloves the weapon stays in the hand until flambeed falls`() =
        FinaleHits.recorded { hits ->
            finale(Flambeed::class) {
                combat = true
                readyForFinale(beaten = 1)
                give("ice_gloves")
                wear("ice_gloves")
                enterArena()
                // His Magic level is 1, so his spell rarely lands on this player.
                beat("hundred_minion2", maxTicks = 3000, hurts = 1)
                server("the whip is still wielded") { assertTrue(it.wields("abyssal_whip")) }
                server("wiki: 13 at most in melee") { assertEquals(setOf(13), hits.meleeMax("hundred_minion2")) }
                expectVarbit("hundred_minionskilled_tally", 2)
                idle(3)
                server("five cakes, no bones") {
                    assertEquals(5, FinaleSight.onFloor("cake"), "cakes")
                    assertEquals(0, FinaleSight.onFloor("bones"), "bones")
                }
                expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 10)
            }
        }

    /** Wiki: "a fairly strong melee attack and close-range Magic". */
    @Test
    fun GameTestState.`next to the player he uses melee, and magic now and then`() =
        FinaleHits.recorded { hits ->
            finale(Flambeed::class) {
                combat = true
                readyForFinale(beaten = 1)
                enterArena()
                endure(300)
                server("both attacks") {
                    // The odds are FlambeedRulesTest's.
                    val swings = hits.of(HitType.Melee)
                    val spells = hits.of(HitType.Magic)
                    assertTrue(spells.size > 2 && swings.size > 2, "${swings.size} swings, ${spells.size} spells")
                    assertTrue(swings.max() in 1..13 && spells.max() <= 25, "swings $swings, spells $spells")
                }
            }
        }

    @Test
    fun GameTestState.`a weapon on the floor is given back on leaving`() =
        dropped {
            leaveArena()
            givenBack()
        }

    @Test
    fun GameTestState.`a weapon on the floor is given back on logging out`() =
        dropped {
            relogHere()
            givenBack()
        }

    @Test
    fun GameTestState.`a weapon on the floor is given back on dying`() =
        dropped {
            server("a lethal hit") {
                it.setFeature(Feature.InfiniteHealth, false)
                it.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            }
            idle(15)
            server("died and left the arena") { assertTrue(!RfdFinale.inArena(it.coords), "still at ${it.coords}") }
            givenBack()
        }

    @Test
    fun GameTestState.`a weapon picked up again is not given twice`() =
        dropped {
            server("room for the whip") { player -> player.inv[0] = null }
            pickUp("abyssal_whip", near = RfdFinale.BOSS_POST, radius = 14, placeIfMissing = false)
            expectCarrying("abyssal_whip")
            leaveArena()
            server("one whip in all") {
                assertEquals(1, it.carries("abyssal_whip") + it.banked("abyssal_whip") + if (it.wields("abyssal_whip")) 1 else 0)
            }
        }

    /** In the arena with a full inventory, the whip knocked onto the floor; then [block]. */
    private fun GameTestState.dropped(block: PlaythroughBuilder.() -> Unit) =
        finale(Flambeed::class, PlayerDeathScript::class) {
            combat = true
            readyForFinale(beaten = 1)
            give("shark", 28)
            enterArena()
            disarmed()
            server("the whip is neither held nor banked") {
                assertEquals(0, it.carries("abyssal_whip"))
                assertEquals(0, it.banked("abyssal_whip"))
            }
            block()
        }

    private fun PlaythroughBuilder.disarmed() {
        fightUntil(
            "hundred_minion2",
            "the whip leaves the hand",
            CombatStats.END_GAME,
            at = RfdFinale.BOSS_POST,
            maxTicks = 100,
            spawned = true,
        ) { player, _ ->
            !player.wields("abyssal_whip")
        }
    }

    /** The inventory is still full, so the bank has it. */
    private fun PlaythroughBuilder.givenBack() {
        server("the whip is in the bank") { assertEquals(1, it.banked("abyssal_whip") + it.carries("abyssal_whip")) }
        expectNotOnFloor("abyssal_whip", near = RfdFinale.BOSS_POST, radius = 14)
    }
}
