package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.COUNCIL
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.earnQuestPoints
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.fightKit
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.sixFights
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.Dessourt
import org.rsmod.content.quests.recipefordisaster.finale.Flambeed
import org.rsmod.content.quests.recipefordisaster.finale.GelatinnothMother
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Defeating the Culinaromancer, the short playthrough: from freeing the last council
 * member to the final scroll, with all six fights against bosses that fight back.
 *
 * Set by hand at the start, not played: every prerequisite quest and level (RfdPrerequisites), and
 * more quests for the 175 quest points;
 * the main quest at 3, the council frozen; seven members freed; the Goblin Generals' part at its last step,
 * with the slop of compromise carried; level 99 combat stats, a whip, and Auto Retaliate off.
 * By hand after that: ice gloves before the portal, and in the fights Hitpoints, Attack, Strength and Defence
 * set back to 99 every tick in place of food and potions. The chat before each fight is closed from the
 * server's side, and the runner doesn't log out by itself (RfdFinaleArenaTest does). No quest state is set.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinalePlaythroughTest {
    @Test
    fun GameTestState.`defeating the culinaromancer playthrough`() =
        finale(
            RfdGoblins::class,
            AgrithNaNa::class,
            Flambeed::class,
            Karamel::class,
            Dessourt::class,
            GelatinnothMother::class,
            CulinaromancerFight::class,
        ) {
            combat = true
            earnQuestPoints()
            rfdPrerequisites()
            for (member in COUNCIL) if (member != RFD_GOBLINS) completeOtherQuest(member)
            setOtherQuestState(RFD_GOBLINS, RfdGoblins.GOB_SLOP)
            forceState(RecipeForDisaster.FROZEN)
            give("100goblin_compromise_mush")
            fightKit()

            standAt(RecipeForDisaster.FROM_HALL, teleport = true)
            useOnLoc("100goblin_compromise_mush", "hundred_goblin2_base", near = WARTFACE, radius = 1, expectDialogue = true)
            expectHeard("TEMPUS PROCEDIT!")
            expectVarbit("100goblin", RFD_GOBLINS.complete)
            expectState(RfdFinale.PORTAL_OPEN)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)

            sixFights()
            expectMessage("completed a quest: <col=7f0000>Defeating the Culinaromancer")
            expectCarrying("hundred_rewardlamp")
            expectComplete()
        }

    private companion object {
        val WARTFACE = CoordGrid(1862, 5327, 0)
    }
}
