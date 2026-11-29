package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL

/** Druidic Ritual, one step per Quick guide step. */
@Execution(ExecutionMode.SAME_THREAD)
class DruidicRitualPlaythroughTest {
    @Test
    fun GameTestState.`druidic ritual playthrough`() =
        runPlaythrough(
            playthrough(DRUIDIC_RITUAL, DruidicRitual::class) {
                val kaqemeex = coords("0_45_54_46_28")
                val sanfew = coords("1_45_53_17_34")
                // Quick guide 1: Kaqemeex at the Taverley stone circle.
                talk("kaqemeex", at = kaqemeex, options = listOf("I'm in search of a quest.", "Yes."))
                expectState(1)
                // 2: Sanfew upstairs in Taverley.
                talk(
                    "sanfew",
                    at = sanfew,
                    options =
                        listOf(
                            "I've been sent to help purify the Varrock stone circle.",
                            "Ok, I'll go do that then.",
                        ),
                )
                expectState(2)
                // Talking again without the meats keeps the step.
                talk("sanfew", options = listOf("I'll get on with it."))
                expectState(2)
                // 3: dip the four raw meats in the Cauldron of Thunder (Taverley Dungeon).
                val cauldron = coords("0_45_153_13_39") // 2893,9831
                for (meat in listOf("raw_beef", "raw_rat_meat", "raw_bear_meat", "raw_chicken")) {
                    give(meat)
                    useOnLoc(meat, "cauldron_of_thunder", near = cauldron)
                }
                expectCarrying("enchanted_beef")
                expectCarrying("enchanted_rat_meat")
                expectCarrying("enchanted_bear_meat")
                expectCarrying("enchanted_chicken")
                // 4: the meats to Sanfew, then back to Kaqemeex.
                talk("sanfew", at = sanfew)
                expectState(3)
                expectNotCarrying("enchanted_beef")
                talk("kaqemeex", at = kaqemeex)
                expectComplete()
            }
        )
}
