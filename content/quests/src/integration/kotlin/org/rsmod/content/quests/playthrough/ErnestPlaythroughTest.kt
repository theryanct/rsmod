package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ernest.ErnestTheChicken
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.MET_PROFESSOR
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.STARTED

/**
 * Ernest the Chicken played from scratch along the OSRS Wiki Quick guide route. Npc coords are the
 * world spawns (`content/quests/.../npcs.toml`), loc coords are the Wiki's map pins, and option
 * labels come from `ernest_the_chicken.dialogue`.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ErnestPlaythroughTest {
    @Test
    fun GameTestState.`ernest the chicken playthrough`() =
        runPlaythrough(
            playthrough(ERNEST, ErnestTheChicken::class) {
                // Quick guide 1: talk to Veronica outside Draynor Manor.
                talk(
                    "veronica",
                    at = coords("0_48_52_38_2"),
                    options = listOf("Aha, sounds like a quest. I'll help."),
                )
                expectState(STARTED)

                // Quick guide 3-5: poison (ground floor) and fish food (1st floor) are ground
                // spawns; use the fish food on the poison.
                give("poison")
                give("fish_food")
                useOnHeld("fish_food", "poison")
                expectCarrying("poisoned_fish_food")
                expectNotCarrying("fish_food")
                expectNotCarrying("poison")

                // Quick guide 6-7: the bookcase, the ladder down and the ladder/lever back out are
                // recorded transports (TransportFallback), not quest code, so they're skipped here;
                // the runner teleports next to each lever and door. This checks the quest's lever
                // rules (DOOR_RULES) step by step, not the physical room layout or door positions.
                // Wiki door numbers -> cache doors as in ErnestTheChicken's DOOR_RULES comment.
                val basement = coords("0_48_152_32_28")
                val r = 30
                // Pull levers B then A down; enter door 1.
                locOp("leverb", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_b", 1)
                locOp("levera", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_a", 1)
                expectVarbit("ernestdoor_4to7", 1)
                locOp("4to7", "Open", near = basement, radius = r)
                // Pull lever D down; enter door 1.
                locOp("leverd", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_d", 1)
                expectVarbit("ernestdoor_4to7", 1)
                locOp("4to7", "Open", near = basement, radius = r)
                // Pull levers B then A up; enter doors 3, 4 and 5.
                locOp("leverb", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_b", 0)
                locOp("levera", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_a", 0)
                expectVarbit("ernestdoor_5to8", 1)
                locOp("5to8", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_5to6", 1)
                locOp("5to6", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_3to6", 1)
                locOp("3to6", "Open", near = basement, radius = r)
                // Pull levers E then F down; enter doors 6 and 7.
                locOp("levere", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_e", 1)
                locOp("leverf", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_f", 1)
                expectVarbit("ernestdoor_2to3", 1)
                locOp("2to3", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_1to2", 1)
                locOp("1to2", "Open", near = basement, radius = r)
                // Pull lever C down; enter doors 7 and 6.
                locOp("leverc", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_c", 1)
                expectVarbit("ernestdoor_1to2", 1)
                locOp("1to2", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_2to3", 1)
                locOp("2to3", "Open", near = basement, radius = r)
                // Pull lever E up; enter doors 6, 8 and 3.
                locOp("levere", "Pull", near = basement, radius = r)
                expectVarbit("ernestlever_e", 0)
                expectVarbit("ernestdoor_2to3", 1)
                locOp("2to3", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_2to5", 1)
                locOp("2to5", "Open", near = basement, radius = r)
                expectVarbit("ernestdoor_5to8", 1)
                locOp("5to8", "Open", near = basement, radius = r)
                // Door 9 to the oil can (a ground spawn at 0_48_152_20_27).
                expectVarbit("ernestdoor_8to9", 1)
                locOp("8to9", "Open", near = basement, radius = r)
                give("oil_can")
                expectState(STARTED)

                // Quick guide 9-11: the spade (ground spawn), then search the compost heap west
                // of the manor (Wiki pin 3084,3360) for the closet key.
                give("spade")
                locOp("hauntedcompostheap", "Search", near = coords("0_48_52_12_32"), radius = 12)
                expectCarrying("closet_key")

                // Quick guide 12-13: poisoned food into the fountain (Wiki pin 3087,3334), then
                // search it for the pressure gauge.
                val fountain = coords("0_48_52_15_6")
                useOnLoc("poisoned_fish_food", "hauntedfountain", near = fountain, radius = 12)
                expectNotCarrying("poisoned_fish_food")
                locOp(
                    "hauntedfountain",
                    "Search",
                    near = fountain,
                    radius = 12,
                    expectDialogue = true,
                )
                expectCarrying("pressure_gauge")

                // Quick guide 14: unlock the closet with the key; the rubber tube is a ground
                // spawn inside (0_48_52_39_39).
                locOp("closet_door", "Open", near = coords("0_48_52_39_39"), radius = 8)
                give("rubber_tube")

                // Quick guide 15-16: Professor Oddenstein at the top of the manor.
                talk(
                    "professor_oddenstein",
                    at = coords("2_48_52_39_39"),
                    options =
                        listOf(
                            "I'm looking for a guy called Ernest.",
                            "Change him back this instant!",
                        ),
                )
                expectState(MET_PROFESSOR)
                // Quick guide 17: talk again to hand all three parts in.
                talk("professor_oddenstein")
                expectNotCarrying("pressure_gauge")
                expectNotCarrying("rubber_tube")
                expectNotCarrying("oil_can")
                expectCarrying("coins", 300)
                expectComplete()
            }
        )
}
