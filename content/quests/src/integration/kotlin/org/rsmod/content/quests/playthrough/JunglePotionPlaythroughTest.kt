package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.junglepotion.JunglePotion
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.map.CoordGrid

/**
 * Jungle Potion, one step per OSRS Wiki Quick guide step: Trufitus in Tai Bwo Wannai, then each
 * herb in turn (search, clean, hand in). Herb coords are the Quick guide's map pins.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class JunglePotionPlaythroughTest {
    @Test
    fun GameTestState.`trufitus does not start it without druidic ritual`() =
        runPlaythrough(
            playthrough(JUNGLE_POTION, JunglePotion::class) {
                talk(
                    "trufitus",
                    at = TRUFITUS,
                    options =
                        listOf(
                            "It's a nice village, where is everyone?",
                            "Me? How can I help?",
                            "Yes.",
                        ),
                )
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`jungle potion playthrough`() =
        runPlaythrough(
            playthrough(JUNGLE_POTION, JunglePotion::class) {
                // Wiki requirement: Druidic Ritual (B2-13).
                completeOtherQuest(DRUIDIC_RITUAL)
                // Cleaning each grimy herb needs Herblore 3.
                setLevel("herblore", 3)
                // Getting started: Trufitus.
                talk(
                    "trufitus",
                    at = TRUFITUS,
                    options =
                        listOf(
                            "It's a nice village, where is everyone?",
                            "Me? How can I help?",
                            "Yes.",
                        ),
                )
                expectState(JunglePotion.STARTED)
                // Snake weed: the marshy jungle vines south-west of the village.
                herb("snake_vine_full", "snake_weed", SNAKE_VINE)
                expectState(3)
                // Ardrigal: the palm trees north-east of Trufitus.
                herb("ardrigal_palm_full", "ardrigal", PALM)
                expectState(5)
                // Sito foil: the scorched earth south of the village.
                herb("sito_soil_full", "sito_foil", SCORCHED)
                expectState(7)
                // Volencia moss: the rocks at the Karamja Jungle mine.
                herb("volencia_moss_rock_full", "volencia_moss", MOSS_ROCK)
                expectState(9)
                // Rogue's purse: the rocks into the Pothole Dungeon, then the fungus wall.
                locOp(
                    "pothole_cave_entrance",
                    "Search",
                    near = POTHOLE,
                    options = listOf("Yes, I'll enter the cave."),
                )
                herb("rogues_purse_cave_full", "rogues_purse", FUNGUS_WALL, radius = 6)
                expectComplete()
            }
        )

    /** Searches [loc] for the grimy herb, cleans it and hands it to Trufitus. */
    private fun PlaythroughBuilder.herb(
        loc: String,
        herb: String,
        near: CoordGrid,
        radius: Int = 8,
    ) {
        locOp(loc, "Search", near = near, radius = radius)
        expectCarrying("unidentified_$herb")
        heldOp("unidentified_$herb", "Clean")
        expectCarrying(herb)
        talk("trufitus", options = listOf("Of course!"))
        expectNotCarrying(herb)
    }

    private companion object {
        val TRUFITUS = coords("0_43_48_57_14")
        val SNAKE_VINE = CoordGrid(2759, 3043, 0)
        val PALM = CoordGrid(2875, 3121, 0)
        val SCORCHED = CoordGrid(2789, 3047, 0)
        val MOSS_ROCK = CoordGrid(2851, 3033, 0)
        val POTHOLE = CoordGrid(2824, 3118, 0)
        /** The fungus covered cavern wall nearest the cave's landing (Wiki map). */
        val FUNGUS_WALL = CoordGrid(2831, 9500, 0)
    }
}
