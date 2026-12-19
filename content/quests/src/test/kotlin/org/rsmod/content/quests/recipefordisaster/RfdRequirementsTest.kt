package org.rsmod.content.quests.recipefordisaster

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.recipefordisaster.RfdRequirement
import org.rsmod.content.quests.recipefordisaster.RfdRequirements

/**
 * What each part of Recipe for Disaster wants before it starts, against the OSRS Wiki's lists: with
 * everything met it starts, with any one thing missing it refuses. No game world; that the statues
 * ask this is played in RfdRefusalsTest.
 */
class RfdRequirementsTest {
    @Test
    fun `the first part`() = wants(RfdRequirements.INTRO, listOf("Cook's Assistant"), cooking = 10)

    @Test
    fun `the mountain dwarf`() = wants(RfdRequirements.DWARF, listOf("Fishing Contest"))

    @Test
    fun `the goblin generals`() = wants(RfdRequirements.GOBLINS, listOf("Goblin Diplomacy"))

    @Test
    fun `pirate pete`() = wants(RfdRequirements.PIRATE, emptyList(), cooking = 31)

    @Test
    fun `the lumbridge guide`() =
        wants(
            RfdRequirements.GUIDE,
            listOf("Big Chompy Bird Hunting", "Biohazard", "Demon Slayer", "Murder Mystery", "Nature Spirit", "Witch's House"),
            cooking = 40,
        )

    @Test
    fun `evil dave`() = wants(RfdRequirements.DAVE, listOf("Gertrude's Cat", "Shadow of the Storm"))

    @Test
    fun `skrach uglogwee`() = wants(RfdRequirements.OGRE, listOf("Big Chompy Bird Hunting"))

    @Test
    fun `sir amik varze`() =
        wants(
            RfdRequirements.AMIK,
            listOf("Family Crest", "Heroes' Quest", "Shilo Village", "Underground Pass", "Waterfall Quest"),
            started = listOf("Legends' Quest"),
            points = 107,
        )

    @Test
    fun `king awowogei`() = wants(RfdRequirements.AWOWOGEI, listOf("Monkey Madness I"))

    @Test
    fun `the culinaromancer`() =
        wants(RfdRequirements.FINALE, listOf("Desert Treasure I", "Horror from the Deep"), points = 175)

    private fun wants(
        part: RfdRequirement,
        quests: List<String>,
        started: List<String> = emptyList(),
        points: Int = 0,
        cooking: Int = 1,
    ) {
        assertEquals(quests.sorted(), part.quests.map { it.name }.sorted(), "finished quests")
        assertEquals(started, part.started.map { it.name }, "started quests")
        assertEquals(points, part.questPoints, "quest points")
        assertEquals(cooking, part.cooking, "Cooking level")

        val ready: (QuestDef) -> Int = { if (it.name in started) 1 else it.complete }
        assertTrue(part.met(points, cooking, ready), "everything met")
        for (quest in quests) {
            val short: (QuestDef) -> Int = { if (it.name == quest) it.complete - 1 else ready(it) }
            assertFalse(part.met(points, cooking, short), "$quest not finished")
        }
        for (quest in started) {
            val short: (QuestDef) -> Int = { if (it.name == quest) 0 else ready(it) }
            assertFalse(part.met(points, cooking, short), "$quest not started")
        }
        if (points > 0) assertFalse(part.met(points - 1, cooking, ready), "${points - 1} quest points")
        if (cooking > 1) assertFalse(part.met(points, cooking - 1, ready), "${cooking - 1} Cooking")
    }
}
