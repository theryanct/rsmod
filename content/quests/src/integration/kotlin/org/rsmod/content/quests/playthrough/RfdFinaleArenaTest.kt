package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.PORTAL
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.allButTheFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.leaveArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.startFight
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale

/**
 * The Culinaromancer's arena: who may enter, what starts a fight, and what leaving keeps. The main
 * quest's stage, the required quests and the quest points are set at the start of every test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleArenaTest {
    @Test
    fun GameTestState.`the portal wants 175 quest points and both quests`() =
        finale(AgrithNaNa::class) {
            allButTheFinale()
            standAt(RfdFinale.CASTLE_SIDE, teleport = true)
            // One short each time, everything else done.
            for (quest in listOf(DESERT_TREASURE, HORROR_FROM_THE_DEEP)) {
                setOtherQuestState(quest, quest.complete - 1)
                locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
                expectMessage(REFUSED)
                expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
                completeOtherQuest(quest)
            }
            setQuestPoints(174)
            locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
            expectMessage(REFUSED)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    @Test
    fun GameTestState.`agrith-na-na falls in a real fight and flambeed follows`() =
        finale(AgrithNaNa::class) {
            combat = true
            readyForFinale()
            give("shark", 20)
            enterArena(firstTime = true)
            server("no prayers in here") { check(AreaBlocks.prayerBlocked(it)) { "prayers work in the arena" } }
            expectNpc("hundred_minion1", near = RfdFinale.BOSS_POST, radius = 10)
            fightToDeath(
                "hundred_minion1",
                at = RfdFinale.BOSS_POST,
                maxTicks = 1500,
                spawned = true,
                then = emptyList(),
                food = "shark",
            )
            expectHeard("NOOOooo...")
            expectVarbit("hundred_minionskilled_tally", 1)
            idle(3)
            expectNpc("hundred_minion2", near = RfdFinale.BOSS_POST, radius = 10)
            expectNpc("hundred_minion1", near = RfdFinale.BOSS_POST, radius = 12, present = false)
            // He comes for the player by himself, however soon after the last fight.
            startFight()
            idle(10)
            server("flambeed attacks") {
                assertTrue(FinaleSight.attacks("hundred_minion2"), FinaleSight.look(it, "hundred_minion2"))
            }
        }

    @Test
    fun GameTestState.`leaving or logging out keeps the beaten bosses and brings the next one back`() =
        finale(AgrithNaNa::class) {
            readyForFinale(beaten = 2)
            enterArena()
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 10)
            leaveArena()
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12, present = false)
            expectVarbit("hundred_minionskilled_tally", 2)

            enterArena()
            expectNotHeard("I must warn you")
            // In the fight, then again with the Culinaromancer's chat open.
            relogHere()
            idle(3)
            relogHere()
            startFight()
            expectVarbit("hundred_minionskilled_tally", 2)
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12)
        }

    private companion object {
        const val REFUSED =
            "You need 175 quest points, and to have completed Desert Treasure I and Horror from the Deep, to face the Culinaromancer."
    }
}
