package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam
import org.rsmod.content.quests.anothersliceofham.AnotherSliceOfHam.Companion.ANOTHER_SLICE_OF_HAM
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.map.CoordGrid

/**
 * Another Slice of H.A.M., chapter by chapter (feat/world-quest-ham). Chapter 1, `slice_quest` 0-3:
 * Ur-tag's start (refused without the requirements), the railway doorway (closed before the quest),
 * Tegdak's trowel and brush, the six artefacts dug up, cleaned and handed in in one conversation.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AnotherSliceOfHamPlaythroughTest {
    @Test
    fun GameTestState.`another slice of ham chapter 1 the dig`() =
        runPlaythrough(
            playthrough(ANOTHER_SLICE_OF_HAM, AnotherSliceOfHam::class) {
                completeOtherQuest(DTTD)
                completeOtherQuest(giantDwarf())
                completeOtherQuest(DIG_SITE)
                setLevel("attack", AnotherSliceOfHam.REQUIRED_ATTACK)
                setLevel("prayer", AnotherSliceOfHam.REQUIRED_PRAYER)

                // Before the quest the railway doorway is shut.
                locOp("slice_goblin_station_entrance", "Enter", near = STATION, expectDialogue = true)
                expectHeard("The staircase is closed while the train station is being completed.")
                expectState(0)

                // 0 -> 1: Ur-tag and Ambassador Alvijar's argument.
                talk("dorgesh_urtaq", at = URTAG, options = listOf("What are you arguing about?", "Yes."))
                expectState(AnotherSliceOfHam.TEGDAK)
                expectVarbit("slice_zanik_at_dig", 1)

                // Down to the dig.
                locOp("slice_goblin_station_entrance", "Enter", near = STATION)
                expectNear(AnotherSliceOfHam.RAILWAY_ARRIVAL, radius = 3, walkable = true)

                // 1 -> 2: Tegdak hands over the trowel and specimen brush.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectState(AnotherSliceOfHam.ARTEFACTS_STAGE)
                expectCarrying("trowel")
                expectCarrying("specimen_brush")
                talk("slice_zanik_archaeology", at = ZANIK)
                expectHeard("I'm having a look at the things that are being dug up here!")

                // The six artefacts; a dropped one rolls back into the ground and is dug up again.
                for ((i, hotspot) in HOTSPOTS.withIndex()) {
                    useOnLoc("trowel", "slice_artifact_hotspot_0${i + 1}", near = hotspot, expectDialogue = true)
                    expectCarrying("slice_artifact_${i + 1}_dirty")
                    expectVarbit("slice_artifact_${i + 1}", AnotherSliceOfHam.DUG)
                }
                heldOp("slice_artifact_1_dirty", "Drop", expectDialogue = true)
                expectNotCarrying("slice_artifact_1_dirty")
                expectVarbit("slice_artifact_1", AnotherSliceOfHam.BURIED)
                useOnLoc("trowel", "slice_artifact_hotspot_01", near = HOTSPOTS[0], expectDialogue = true)
                expectCarrying("slice_artifact_1_dirty")

                // Tegdak won't take them dirty.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectHeard("Thanks for extracting that artefact, but you'll need to clean it as well.")

                for (i in 1..6) {
                    useOnLoc("slice_artifact_${i}_dirty", "slice_table_01", near = TABLE, expectDialogue = true)
                    expectCarrying("slice_artifact_${i}_clean")
                }

                // 2 -> 3: all six in one conversation, the mace last.
                talk("slice_goblin_archaeologist", at = TEGDAK)
                expectHeard("It looks like a fragment of armour.")
                expectHeard("I have another one.")
                expectHeard("I think it's a mace.")
                expectHeard("That's all the artefacts we needed to extract.")
                expectState(AnotherSliceOfHam.SCRIBE)
                for (i in 1..6) expectVarbit("slice_artifact_$i", AnotherSliceOfHam.HANDED_IN)

                // Back up into the city.
                locOp("slice_underground_wall_exit_goblin", "Enter", near = RAILWAY_EXIT)
                expectNear(AnotherSliceOfHam.CITY_ARRIVAL, radius = 3, walkable = true)
            }
        )

    @Test
    fun GameTestState.`another slice of ham needs its requirements to start`() =
        runPlaythrough(
            playthrough(ANOTHER_SLICE_OF_HAM, AnotherSliceOfHam::class) {
                completeOtherQuest(DTTD)
                completeOtherQuest(giantDwarf())
                completeOtherQuest(DIG_SITE)
                setLevel("attack", AnotherSliceOfHam.REQUIRED_ATTACK)
                setLevel("prayer", AnotherSliceOfHam.REQUIRED_PRAYER - 1)
                talk("dorgesh_urtaq", at = URTAG, options = listOf("What are you arguing about?"))
                expectHeard("You do not meet all of the requirements to start the Another Slice of H.A.M. quest.")
                expectState(0)
                // Alvijar's own version has no check: without the requirements he gives Ur-tag's.
                talk("slice_dwarf_alvijar", at = ALVIJAR, options = listOf("What are you arguing about?"))
                expectHeard("You do not meet all of the requirements to start the Another Slice of H.A.M. quest.")
                expectState(0)
            }
        )

    private companion object {
        /** Ur-tag's house, Dorgesh-Kaan middle level (Quest Helper 2733,5366). */
        val URTAG = CoordGrid(2733, 5366, 1)
        /** Ambassador Alvijar's spawn, beside Ur-tag. */
        val ALVIJAR = CoordGrid(2737, 5351, 1)
        /** The railway doorway, south-west of the middle level. */
        val STATION = CoordGrid(2695, 5277, 1)
        val RAILWAY_EXIT = CoordGrid(2521, 5607, 0)
        val TEGDAK = CoordGrid(2512, 5564, 0)
        val ZANIK = CoordGrid(2512, 5562, 0)
        val TABLE = CoordGrid(2513, 5558, 0)
        val HOTSPOTS =
            listOf(
                CoordGrid(2513, 5563, 0),
                CoordGrid(2511, 5561, 0),
                CoordGrid(2513, 5550, 0),
                CoordGrid(2511, 5547, 0),
                CoordGrid(2512, 5544, 0),
                CoordGrid(2513, 5539, 0),
            )

        /** The Giant Dwarf's def is `internal` to main: looked up by name. */
        fun giantDwarf(): QuestDef = BuiltQuests.all.first { it.name == "The Giant Dwarf" }
    }
}
