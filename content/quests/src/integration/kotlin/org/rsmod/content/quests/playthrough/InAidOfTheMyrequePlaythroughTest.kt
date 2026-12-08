package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.map.CoordGrid

/**
 * In Aid of the Myreque (OSRS Wiki walkthrough; Quest Helper InAidOfTheMyreque). Part 1: Veliaf's
 * job, Florin's locked gate, the food chest and the citizens' tip about the inn.
 */
class InAidOfTheMyrequePlaythroughTest {
    @Test
    fun GameTestState.`part 1 veliaf, the gate, the food chest and the inn tip`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setLevel("agility", 25)
                setLevel("crafting", 25)
                setLevel("mining", 15)
                setLevel("magic", 7)
                standAt(VELIAF.translate(1, 0), teleport = true)
                talk("route_veliaf_hurtz", at = VELIAF, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.STARTED)

                // The town gate is locked; Florin shouts from inside.
                standAt(OUTSIDE_GATE, teleport = true)
                locOp("burgh_fencegate_l", "Open", near = GATE)
                expectHeard("The gate has been locked.")
                expectState(InAidOfTheMyreque.AT_GATE)

                give("trout")
                useOnLoc("trout", "burgh_quest_food_chest_open", near = CHEST)
                expectNotCarrying("trout")
                expectHeard("You gingerly place the food into the chest.")
                expectState(InAidOfTheMyreque.FED)

                // Fed, the town lets the player in.
                locOp("burgh_fencegate_l", "Open", near = GATE)
                expectNear(INSIDE_GATE, radius = 1)

                standAt(RAZVAN.translate(1, 0), teleport = true)
                talk(
                    "burgh_vilager_rat_2",
                    at = RAZVAN,
                    options = listOf("Are there any 'out of the way' places here?", "Okay, thanks."),
                )
                expectHeard("Well, there's the inn.")
                expectState(InAidOfTheMyreque.INN_TIP)
            }
        )
    }

    private companion object {
        /** Veliaf in the old hideout (route_veliaf_hurtz_parent's spawn). */
        val VELIAF = coords("0_54_153_49_44")
        /** Burgh de Rott's town gate (maplocs burgh_fencegate_l) and the food chest north of it. */
        val GATE = CoordGrid(3485, 3244, 0)
        val OUTSIDE_GATE = CoordGrid(3486, 3246, 0)
        val INSIDE_GATE = CoordGrid(3485, 3243, 0)
        val CHEST = CoordGrid(3483, 3246, 0)
        /** World spawn burgh_vilager_rat_2. */
        val RAZVAN = coords("0_54_50_36_35")
    }
}
