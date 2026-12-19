package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.map.CoordGrid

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
        arena {
            forceState(RfdFinale.PORTAL_OPEN)
            setQuestPoints(175)
            completeOtherQuest(DESERT_TREASURE)
            standAt(RfdFinale.CASTLE_SIDE, teleport = true)
            locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
            expectMessage(REFUSED)
            completeOtherQuest(HORROR_FROM_THE_DEEP)
            setQuestPoints(174)
            locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
            expectMessage(REFUSED)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    @Test
    fun GameTestState.`agrith-na-na falls in a real fight and flambeed follows`() =
        arena {
            combat = true
            ready()
            enter()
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
        }

    @Test
    fun GameTestState.`leaving or logging out keeps the beaten bosses and brings the next one back`() =
        arena {
            ready()
            setVarbit("hundred_minionskilled_tally", 2)
            enter()
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 10)
            locOp("hundred_exit_portal", "Use", near = EXIT, radius = 2)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12, present = false)
            expectVarbit("hundred_minionskilled_tally", 2)

            enter()
            expectNotHeard("I must warn you")
            relogHere()
            idle(5)
            expectVarbit("hundred_minionskilled_tally", 2)
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12)
        }

    private fun GameTestState.arena(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_FINALE, RfdFinale::class, AgrithNaNa::class, RecipeForDisaster::class, TempSpawnsScript::class,
                block = block,
            )
        )

    private fun PlaythroughBuilder.ready() {
        completeOtherQuest(DESERT_TREASURE)
        completeOtherQuest(HORROR_FROM_THE_DEEP)
        setQuestPoints(175)
        forceState(RfdFinale.PORTAL_OPEN)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic")) setLevel(stat, 99)
        give("abyssal_whip")
        wear("abyssal_whip")
        give("shark", 20)
    }

    /** Through the portal; the Culinaromancer's line opens by itself and closing it starts the fight. */
    private fun PlaythroughBuilder.enter() {
        standAt(RfdFinale.CASTLE_SIDE, teleport = true)
        locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2, expectDialogue = true)
        idle(3)
        server("close any chat still open") {}
        idle(3)
    }

    private companion object {
        val PORTAL = CoordGrid(3209, 3218, 0)
        val EXIT = CoordGrid(1889, 5355, 2)
        const val REFUSED =
            "You need 175 quest points, and to have completed Desert Treasure I and Horror from the Deep, to face the Culinaromancer."
    }
}
