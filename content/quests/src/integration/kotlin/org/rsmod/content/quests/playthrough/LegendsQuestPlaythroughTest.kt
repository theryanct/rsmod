package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.map.CoordGrid

/**
 * Legends' Quest, one step per OSRS Wiki Quick guide step, built in parts (see [LegendsQuest]).
 * Part A: the guild gate, Radimus Erkle, the machete, mapping the Kharazi Jungle, the forester's
 * bullroarer and Gujuo (0 to 5).
 *
 * Not driven: the walk south through Shilo and the jungle (the runner teleports to each map point);
 * the jungle's own cutting is JungleCutting's (woodcutting) and has its own tests.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LegendsQuestPlaythroughTest {
    @Test
    fun GameTestState.`legends quest parts A-B1 - guild to the blessed bowl of sacred water`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class) {
                for (quest in listOf(HEROES_QUEST, FAMILY_CREST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST)) {
                    completeOtherQuest(quest)
                }
                setQuestPoints(107)
                setLevel("crafting", 50)
                // The guard checks the scroll and opens the gate.
                locOp(
                    "legendsguildgatel",
                    "Open",
                    near = GATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("What is this place?", "Can I go on the quest?", "Yes, I'd like to talk to Grand Vizier Erkle."),
                )
                expectNear(INSIDE_GATE, 1)
                // Radimus in his study starts the quest with his notes.
                talk("radimus_erkle_hut", at = RADIMUS, options = listOf("Yes actually, what's involved?", "Yes."))
                expectState(LegendsQuest.STARTED)
                expectCarrying("thkaramjamap")
                // A machete from the cupboard.
                locOp("legends_cupboard", "Open", near = CUPBOARD, radius = 2)
                locOp("legends_cupboardopen", "Search", near = CUPBOARD, radius = 2, expectDialogue = true)
                expectCarrying("machette")
                // The three map sections: papyrus + charcoal each (no failed attempt, the charcoal kept).
                give("papyrus", 3)
                give("charcoal", 1)
                for (point in listOf(MAP_WEST, MAP_MIDDLE, MAP_EAST)) {
                    standAt(point, teleport = true)
                    pinRandom(1, 1)
                    heldOp("thkaramjamap", "Complete")
                    idle(5)
                }
                expectHeard("Well done! You have finished mapping the Kharazi Jungle. Radimus Erkle will be pleased.")
                expectCarrying("thkaramjamapcomp")
                expectNotCarrying("papyrus")
                expectState(LegendsQuest.MAPPED)
                // The finished map on a forester: his bullroarer for a copy.
                useOnNpc("thkaramjamapcomp", "jungleforester_m", at = FORESTER, options = listOf("Go ahead, make a copy!"))
                expectCarrying("bullroarer")
                expectCarrying("thkaramjamapcomp")
                expectState(LegendsQuest.BULLROARER)
                // Swung in the jungle it brings Gujuo, who sends you after Ungadulu.
                standAt(MAP_MIDDLE, teleport = true)
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options =
                        listOf(
                            "I was hoping to attract the attention of a Kharazi tribe member.",
                            "I've been sent by the Legends' Guild.",
                            "Can you get everyone together?",
                            "Is there any way I could help?",
                            "How do we make the totem pole?",
                            "I'll go find Ungadulu.",
                        ),
                )
                expectState(LegendsQuest.SEEK_UNGADULU)
                // Part B1: the mossy rocks in the north-west (50 Agility; the crawl's roll pinned).
                setLevel("agility", 50)
                pinRandom(1)
                locOp(
                    "lgshamancaverock1",
                    "Search",
                    near = MOSSY_ROCK,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("Yes, I'll crawl through. I'm very athletic."),
                )
                expectNear(LegendsQuest.CAVE_ARRIVAL, 3)
                expectState(LegendsQuest.IN_CAVES)
                // The possessed shaman in the fire asks for pure water.
                locOp(
                    "lqfirewall_straight",
                    "Investigate",
                    near = FIRE_WALL,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("How can I extinguish the flames?", "Where do I get pure water from?"),
                )
                expectState(LegendsQuest.FIRE_WALL)
                locOp("shaman_entrance_caver", "Walk through", near = CAVE_EXIT, radius = 2)
                expectNear(LegendsQuest.MOSSY_ROCK_OUTSIDE, 3)
                // Gujuo: the sacred pool, the metal of the sun and the sketch.
                standAt(MAP_MIDDLE, teleport = true)
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options =
                        listOf(
                            "I need some pure water to douse some magic flames.",
                            "What kind of vessel?",
                            "Okay, thanks for your help.",
                        ),
                )
                expectState(LegendsQuest.PURE_WATER)
                expectCarrying("goldbowlpic")
                // Two gold bars on an anvil make the golden bowl (50 Smithing: no failure).
                setLevel("smithing", 50)
                give("gold_bar", 2)
                give("hammer")
                useOnLoc("gold_bar", "anvil", near = ANVIL, radius = 2, expectDialogue = true, options = listOf("Yes."))
                idle(4)
                expectCarrying("goldbowl_empty")
                // Gujuo blesses it (42 Prayer; the failure roll pinned).
                setLevel("prayer", 42)
                standAt(MAP_MIDDLE, teleport = true)
                pinRandom(1)
                heldOp("bullroarer", "Swing", expectDialogue = true, options = listOf("Yes please!"))
                expectCarrying("goldbowlbless_empty")
                // A hollow reed from the tall reeds siphons sacred water into it.
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                expectCarrying("reed_hollow")
                useOnLoc("reed_hollow", "sacred_water", near = POOL, radius = 2, expectDialogue = true)
                expectCarrying("goldbowlbless_pure")
            }
        )

    @Test
    fun GameTestState.`legends quest - the guard turns away an ineligible player`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class) {
                setQuestPoints(50)
                locOp(
                    "legendsguildgatel",
                    "Open",
                    near = GATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("What is this place?", "Can I go on the quest?", "Some other time perhaps."),
                )
                expectNear(OUTSIDE_GATE, 1)
                expectState(0)
            }
        )

    private companion object {
        val GATE = CoordGrid(2728, 3349, 0)
        val INSIDE_GATE = CoordGrid(2728, 3350, 0)
        val OUTSIDE_GATE = CoordGrid(2728, 3348, 0)
        val RADIMUS = CoordGrid(2726, 3368, 0)
        val CUPBOARD = CoordGrid(2724, 3370, 0)
        val FORESTER = CoordGrid(2850, 2940, 0)
        val MOSSY_ROCK = CoordGrid(2781, 2936, 0)
        val FIRE_WALL = CoordGrid(2788, 9325, 0)
        val CAVE_EXIT = CoordGrid(2773, 9342, 0)
        val ANVIL = CoordGrid(3188, 3424, 0)
        val REEDS = CoordGrid(2836, 2916, 0)
        val POOL = CoordGrid(2837, 2915, 0)

        /** Quest Helper's sketch points (LegendsQuest sketchWest/Middle/East). */
        val MAP_WEST = CoordGrid(2791, 2917, 0)
        val MAP_MIDDLE = CoordGrid(2852, 2915, 0)
        val MAP_EAST = CoordGrid(2910, 2916, 0)
    }
}
