package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.plaguecity.PlagueCity

/**
 * Everything the Wiki's "To complete all chapters of the quest" list on Recipe for Disaster names,
 * with the prerequisites of those quests: what a real player has done before the finale.
 */
internal object RfdPrerequisites {
    private val QUESTS =
        listOf(
            "Cook's Assistant",
            "Fishing Contest",
            "Goblin Diplomacy",
            "Big Chompy Bird Hunting",
            "Murder Mystery",
            "Nature Spirit",
            "Priest in Peril",
            "The Restless Ghost",
            "Witch's House",
            "Gertrude's Cat",
            "Shadow of the Storm",
            "Demon Slayer",
            "The Golem",
            "Family Crest",
            "Heroes' Quest",
            "Shield of Arrav",
            "Lost City",
            "Merlin's Crystal",
            "Dragon Slayer I",
            "Shilo Village",
            "Jungle Potion",
            "Druidic Ritual",
            "Underground Pass",
            "Biohazard",
            "Plague City",
            "Monkey Madness I",
            "The Grand Tree",
            "Tree Gnome Village",
            "Desert Treasure I",
            "The Dig Site",
            "The Tourist Trap",
            "Temple of Ikov",
            "Waterfall Quest",
            "Troll Stronghold",
            "Death Plateau",
            "Horror from the Deep",
            "Alfred Grimhand's Barcrawl",
        )

    /** The Wiki's level for each skill, as a base level. */
    private val LEVELS =
        mapOf(
            "cooking" to 70,
            "agility" to 48,
            "mining" to 50,
            "fishing" to 53,
            "thieving" to 53,
            "herblore" to 25,
            "magic" to 59,
            "smithing" to 40,
            "firemaking" to 50,
            "ranged" to 40,
            "crafting" to 40,
            "fletching" to 10,
            "woodcutting" to 36,
        )

    const val QUEST_POINTS = 175

    fun PlaythroughBuilder.rfdPrerequisites() {
        for (quest in QUESTS) completeOtherQuest(built(quest))
        // Its Ardougne scroll read: logging in without the scroll moves a finished Plague City there.
        setOtherQuestState(built("Plague City"), PlagueCity.SCROLL_READ)
        // Wiki: only started, up to the Kharazi Jungle.
        setOtherQuestState(built("Legends' Quest"), 1)
        for ((stat, level) in LEVELS) setLevel(stat, level)
        setQuestPoints(QUEST_POINTS)
    }

    private fun built(name: String): QuestDef = BuiltQuests.all.first { it.name == name }
}
