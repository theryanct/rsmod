package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.idesofmilk.IdesOfMilk
import org.rsmod.content.quests.idesofmilk.IdesOfMilk.Companion.IDES_OF_MILK
import org.rsmod.map.CoordGrid

/**
 * The Ides of Milk, one step per OSRS Wiki Quick guide step: Cassius, the Groats, Seth's book, the
 * two milk samples, the Duke, the bull and Gillie's rewards. The bull dies of one hit here; his real fight is
 * BullFightTest.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IdesOfMilkPlaythroughTest {
    @Test
    fun GameTestState.`ides of milk playthrough`() =
        runPlaythrough(
            playthrough(IDES_OF_MILK, IdesOfMilk::class, BossArenaScript::class, TempSpawnsScript::class) {
                toBull()
                killSpawned("cowboss_unnamed", near = PEN_GATE)
                afterBull()
            }
        )

    /**
     * State 8 (drunk, no second sample yet; Quest Helper's "Talk to Cassius after drinking the milk
     * sample"): the first sample's chat is closed before it hands over the second sample, so the
     * Quick guide's "then speak to him again" gives it (state 10).
     */
    @Test
    fun GameTestState.`ides of milk close the first sample chat then talk to cassius`() =
        runPlaythrough(
            playthrough(IDES_OF_MILK, IdesOfMilk::class) {
                toBookGiven()
                heldOp("cowquest_milk_sample_1", "Drink", closeAt = CloseAt.AfterPages(0))
                expectState(IdesOfMilk.DRUNK)
                expectNotCarrying("cowquest_milk_sample_1")
                expectNotCarrying("cowquest_milk_sample_2")
                expectJournal("then speak to him again to receive another sample")
                talk("cowboss_farmer", at = CASSIUS)
                expectState(IdesOfMilk.SAMPLED)
                expectCarrying("cowquest_milk_sample_2")
                expectJournal("Speak to Duke Horacio upstairs in Lumbridge Castle")
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, IDES_OF_MILK.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    internal companion object {
        /** The quest up to the bull, released at the pen's gate. */
        fun PlaythroughBuilder.toBull() {
            toBookGiven()
            // Quick guide 6: drink it in front of Cassius; a second sample for the Duke.
            heldOp("cowquest_milk_sample_1", "Drink")
            expectNotCarrying("cowquest_milk_sample_1")
            expectState(IdesOfMilk.SAMPLED, plainOnly = true)
            // Closed-chat sweep: a sample can't be drunk twice; after a close (state 8) the
            // Quick guide's "speak to him again" hands over the second sample. In the plain
            // run he only asks about the permit (state 10, sample kept).
            talk("cowboss_farmer", at = CASSIUS)
            expectState(IdesOfMilk.SAMPLED)
            expectCarrying("cowquest_milk_sample_2")
            // Quick guide 7: Duke Horacio upstairs in the castle.
            talk("duke_of_lumbridge", at = DUKE, options = speakAbout("The Ides of Milk"))
            expectState(IdesOfMilk.DUKE_ASKED)
            // Quick guide 8: back to Gillie, then drink the sample beside her.
            talk("gillie_the_milkmaid")
            expectState(IdesOfMilk.GILLIE_ASKED)
            heldOp("cowquest_milk_sample_2", "Drink")
            expectState(IdesOfMilk.BULL_TALK)
            // Quick guide 9: Gillie tells you about the bull (her offer declined here), then the
            // pen gate's Release frees him (Ryan b143: the gate did nothing).
            talk("gillie_the_milkmaid", options = listOf("No."))
            expectState(IdesOfMilk.BULL_TASK)
            // He attacks at once. Without Auto Retaliate the player doesn't fight back before the step that releases him ends.
            setVarp("option_nodef", 1)
            releaseBull()
            expectHeard("The bull enters. The cows scatter.")
        }

        /** From the field: the pen behind the gate is closed on every side. */
        fun PlaythroughBuilder.releaseBull() {
            locOp(
                "fencegate_l_cowboss_start", "Release", near = PEN_GATE, from = PEN_GATE,
                options = listOf("Yes."), expectDialogue = true,
            )
        }

        /** From his death to Gillie's rewards. */
        fun PlaythroughBuilder.afterBull() {
            expectState(IdesOfMilk.BULL_KILLED)
            // Quick guide 10: Gillie about the bull.
            talk("gillie_the_milkmaid")
            expectState(IdesOfMilk.GILLIE_TOLD)
            // Quick guide 11: confront Cassius.
            talk("cowboss_farmer")
            expectComplete()
            // After the quest: Gillie's cowbell amulet and lamp.
            talk("gillie_the_milkmaid")
            expectCarrying("cowbell_amulet_empty")
            expectCarrying("cowboss_reward_lamp")
            expectVarbit("cowquest_reward", 1)
        }

        /** Quick guide 1-5: Cassius, Gillie, Seth, the shelf's book back to Cassius (state 6). */
        private fun PlaythroughBuilder.toBookGiven() {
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
        }

        val CASSIUS = coords("0_49_51_34_15")
        val GILLIE = coords("0_50_51_54_10")
        val SETH = coords("0_50_51_23_29")
        val DUKE = coords("1_50_50_10_24")
        /** OSRS Wiki map. */
        val SHELF = CoordGrid(3227, 3287, 0)
        /** The pen gate (fencegate_l_cowboss_start, 0_50_51_62_30). */
        val PEN_GATE = CoordGrid(3262, 3294, 0)
    }
}
