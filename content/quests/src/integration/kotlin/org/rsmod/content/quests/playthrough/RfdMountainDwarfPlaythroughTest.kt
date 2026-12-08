package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing the Mountain Dwarf, per the OSRS Wiki Quick guide: Inspect the
 * frozen dwarf, buy the Asgoldian ale secret from Emily at the Rising Sun, make four ales, meet
 * Rohak and get him drunk, pay him, hand over the ingredients, take the hot cake with ice gloves
 * on, and use the cool cake on the dwarf.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdMountainDwarfPlaythroughTest {
    @Test
    fun GameTestState.`freeing the mountain dwarf playthrough`() =
        runPlaythrough(
            playthrough(RFD_DWARF, RfdDwarf::class, RecipeForDisaster::class) {
                completeOtherQuest(FISHING_CONTEST)
                // Another Cook's Quest done and the council frozen (the dining room's cutscene).
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                give("coins", 400)

                standAt(DINING, teleport = true)
                locOp("hundred_dwarf_ambassador_base", "Inspect", near = STATUE, radius = 1, expectDialogue = true)
                expectState(RfdDwarf.INSPECTED)

                standAt(RISING_SUN, teleport = true)
                talk(
                    "risingsun_barmaid",
                    at = EMILY,
                    options =
                        listOf(
                            "What can you tell me about dwarves and ale?",
                            "I could offer you some in return, how about 200 gold?",
                        ),
                )
                expectVarbit("hundred_dwarf_beer", 1)
                expectCarrying("coins", 200)
                // Bought at the bar: not this quest's content.
                give("asgarnian_ale", 4)
                repeat(4) { useOnHeld("coins", "asgarnian_ale") }
                expectCarrying("hundred_dwarf_asgarnian_ale", 4)

                standAt(ROHAK_SIDE, teleport = true)
                talk("hundred_dwarf_dad", at = ROHAK)
                expectState(RfdDwarf.MET_ROHAK)
                repeat(4) { talk("hundred_dwarf_dad_rohak", at = ROHAK) }
                expectState(RfdDwarf.DRUNK)
                expectNotCarrying("hundred_dwarf_asgarnian_ale")
                talk("hundred_dwarf_dad_drunk", at = ROHAK)
                // Sober again: "100 gold, no less!"
                talk("hundred_dwarf_dad_rohak", at = ROHAK)
                expectState(RfdDwarf.PAID)
                for (item in listOf("egg", "pot_flour", "bucket_milk", "bowl_water")) give(item)
                talk("hundred_dwarf_dad_rohak", at = ROHAK)
                expectState(RfdDwarf.CAKE_MADE)
                give("ice_gloves")
                wear("ice_gloves")
                pickUp("hundred_dwarf_hot_rockcake", near = RfdDwarf.CAKE_TABLE, radius = 3)
                expectCarrying("hundred_dwarf_cool_rockcake")

                standAt(DINING, teleport = true)
                useOnLoc(
                    "hundred_dwarf_cool_rockcake",
                    "hundred_dwarf_ambassador_base",
                    near = STATUE,
                    radius = 1,
                    expectDialogue = true,
                )
                expectComplete()
                expectNotCarrying("hundred_dwarf_cool_rockcake")
            }
        )

    private companion object {
        val STATUE = CoordGrid(1862, 5321, 0)
        val DINING = CoordGrid(1863, 5320, 0)
        val RISING_SUN = CoordGrid(2956, 3370, 0)
        val EMILY = coords("0_46_52_12_44")
        val ROHAK = coords("0_44_154_49_21")
        val ROHAK_SIDE = CoordGrid(2865, 9875, 0)
    }
}
