package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.idesofmilk.IdesOfMilk
import org.rsmod.content.quests.idesofmilk.IdesOfMilk.Companion.IDES_OF_MILK
import org.rsmod.map.CoordGrid

/**
 * The Ides of Milk, one step per OSRS Wiki Quick guide step: Cassius, the Groats, Seth's book, the
 * two milk samples, the Duke, Brutus the bull and Gillie's rewards.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IdesOfMilkPlaythroughTest {
    @Test
    fun GameTestState.`ides of milk playthrough`() =
        runPlaythrough(
            playthrough(IDES_OF_MILK, IdesOfMilk::class) {
                // Quick guide 1: Cassius by the Lumbridge pond.
                talk("cowboss_farmer", at = CASSIUS, options = listOf("Yes."))
                expectState(IdesOfMilk.STARTED)
                // Quick guide 2: Gillie in the cow field.
                talk(
                    "gillie_the_milkmaid",
                    at = GILLIE,
                    options = listOf("Can you share what makes your cows so productive?"),
                )
                expectVarbit("cowquest_gillie_information", 1)
                // Quick guide 3: Seth in the farmhouse.
                talk("favour_seth_groats", at = SETH)
                expectVarbit("cowquest_seth_information", 1)
                expectState(IdesOfMilk.SETH_TOLD)
                // Quick guide 4: the shelf on the southern wall.
                locOp("cowquest_seth_shelf", "Search", near = SHELF, radius = 4)
                expectCarrying("cowquest_husbandry_book")
                // Quick guide 5: the book to Cassius, for a milk sample.
                talk("cowboss_farmer")
                expectState(IdesOfMilk.BOOK_GIVEN)
                expectNotCarrying("cowquest_husbandry_book")
                // Quick guide 6: drink it in front of Cassius; a second sample for the Duke.
                heldOp("cowquest_milk_sample_1", "Drink")
                expectState(IdesOfMilk.SAMPLED)
                expectCarrying("cowquest_milk_sample_2")
                // Quick guide 7: Duke Horacio upstairs in the castle.
                talk("duke_of_lumbridge", at = DUKE)
                expectState(IdesOfMilk.DUKE_ASKED)
                // Quick guide 8: back to Gillie, then drink the sample beside her.
                talk("gillie_the_milkmaid")
                expectState(IdesOfMilk.GILLIE_ASKED)
                heldOp("cowquest_milk_sample_2", "Drink")
                expectState(IdesOfMilk.BULL_TALK)
                // Quick guide 9: release and defeat Brutus (released from Gillie's chat here).
                talk("gillie_the_milkmaid", options = listOf("Yes."))
                expectState(IdesOfMilk.BULL_TASK)
                npcKilled("cowboss", at = BULL, scripted = true)
                expectState(IdesOfMilk.BULL_KILLED)
                // Quick guide 10: Gillie about the bull.
                talk("gillie_the_milkmaid")
                expectState(IdesOfMilk.GILLIE_TOLD)
                // Quick guide 11: confront Cassius.
                talk("cowboss_farmer")
                expectComplete()
                // After the quest: Gillie's cowbell amulet and lamp.
                talk("gillie_the_milkmaid")
                expectCarrying("cowbell_amulet")
                expectCarrying("cowboss_reward_lamp")
                expectVarbit("cowquest_reward", 1)
            }
        )

    private companion object {
        val CASSIUS = coords("0_49_51_34_15")
        val GILLIE = coords("0_50_51_54_10")
        val SETH = coords("0_50_51_23_29")
        val DUKE = coords("1_50_50_10_24")
        /** OSRS Wiki map. */
        val SHELF = CoordGrid(3227, 3287, 0)
        /** Where the quest releases Brutus. */
        val BULL = CoordGrid(3263, 3297, 0)
    }
}
