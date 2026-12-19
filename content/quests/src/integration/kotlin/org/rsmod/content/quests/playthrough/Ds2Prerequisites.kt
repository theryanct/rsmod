package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.plaguecity.PlagueCity

/**
 * Everything the Wiki's requirements list on Dragon Slayer II names, with the prerequisites of those
 * quests: what a real player has done before the quest starts.
 */
internal object Ds2Prerequisites {
    private val QUESTS =
        listOf(
            "Legends' Quest",
            "Family Crest",
            "Heroes' Quest",
            "Shield of Arrav",
            "Lost City",
            "Merlin's Crystal",
            "Dragon Slayer I",
            "Underground Pass",
            "Biohazard",
            "Plague City",
            "Waterfall Quest",
            "Dream Mentor",
            "Lunar Diplomacy",
            "The Fremennik Trials",
            "Rune Mysteries",
            "Shilo Village",
            "Jungle Potion",
            "Eadgar's Ruse",
            "Druidic Ritual",
            "Troll Stronghold",
            "Death Plateau",
            "A Tail of Two Cats",
            "Icthlarin's Little Helper",
            "Gertrude's Cat",
            "Animal Magnetism",
            "Ernest the Chicken",
            "Priest in Peril",
            "The Restless Ghost",
            "Ghosts Ahoy",
            "Bone Voyage",
            "The Dig Site",
            "Client of Kourend",
            "X Marks the Spot",
        )

    /** The Wiki's level for each skill, as a base level. */
    private val LEVELS =
        mapOf(
            "magic" to 75,
            "smithing" to 70,
            "mining" to 68,
            "crafting" to 62,
            "agility" to 60,
            "thieving" to 60,
            "construction" to 50,
            "hitpoints" to 50,
        )

    fun PlaythroughBuilder.ds2Prerequisites() {
        for (quest in QUESTS) completeOtherQuest(built(quest))
        // Its Ardougne scroll read: logging in without the scroll moves a finished Plague City there.
        setOtherQuestState(built("Plague City"), PlagueCity.SCROLL_READ)
        // Wiki: the pyre ship part of Barbarian Training started (Otto's lesson).
        setVarbit("brut_craft_ship", 1)
        for ((stat, level) in LEVELS) setLevel(stat, level)
        setQuestPoints(DragonSlayerII.REQUIRED_QP)
    }

    private fun built(name: String): QuestDef = BuiltQuests.all.first { it.name == name }
}
