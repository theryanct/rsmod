package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clientofkourend.ClientOfKourend
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.clientofkourend.VeosBoat
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.map.CoordGrid

/**
 * Client of Kourend from Port Sarim. Regression (Ryan 2026-11-28): Veos never sailed (the travel
 * variant was never shown and its ops were unbound). After X Marks the Spot the Port Sarim Veos
 * shows `veos_visible_travel`; its "Port Piscarilius" op sails there.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ClientOfKourendPlaythroughTest {
    @Test
    fun GameTestState.`client of kourend start after veos boat`() =
        runPlaythrough(
            // VeosBoat binds the travel ops (a separate script; without it the op did nothing).
            playthrough(CLIENT_OF_KOUREND, ClientOfKourend::class, VeosBoat::class) {
                // X Marks the Spot complete (its quest varbit) and the travel variant shown.
                setVarbit("cluequest", 8)
                setVarbit("veos_sarim_vis", 4)
                setVarbit("veos_pisc_vis", 2)
                npcOp(
                    "veos_sarim",
                    "Port Piscarilius",
                    at = coords("0_47_50_46_53"),
                    expectDialogue = false,
                )
                // Quick guide 1: Veos on the Port Piscarilius dock.
                talk(
                    "veos",
                    at = coords("0_28_57_32_42"),
                    options = listOf("Have you got any quests for me?", "Yes."),
                )
                expectState(1)
                expectCarrying("veos_scroll")
            }
        )

    /**
     * The whole quest from the Port Piscarilius dock, one step per OSRS Wiki Quick guide step:
     * Veos's enchanted scroll, a feather on it for the enchanted quill, the five general store
     * owners (Leenz, Horace, Jennifer, Munty, Regath at their world spawns), Veos's orb, the orb
     * activated by the Dark Altar (the Wiki's pin, 1716,3883: the quest has no loc op there, only
     * the orb's range), and Veos's client.
     */
    @Test
    fun GameTestState.`client of kourend playthrough`() =
        runPlaythrough(
            playthrough(CLIENT_OF_KOUREND, ClientOfKourend::class, VeosBoat::class) {
                // X Marks the Spot complete (its quest varbit) and the travel variant shown. After it Veos has left
                // Lumbridge (XMarksTheSpot.showVeos: veos_lumbridge_vis 0); without that the strict warm-up relog read the
                // login's own correction as a loss (B4 strict run 50774040529, cluequest_main bit 29, which is that varbit).
                setVarbit("cluequest", 8)
                setVarbit("veos_sarim_vis", 4)
                setVarbit("veos_pisc_vis", 2)
                setVarbit("veos_lumbridge_vis", 0)
                // Getting started 1: Veos's boat from Port Sarim.
                npcOp("veos_sarim", "Port Piscarilius", at = VEOS_SARIM, expectDialogue = false)
                // 2-3: Veos at Port Piscarilius, the enchanted scroll.
                talk("veos", at = VEOS_PISC, options = listOf("Have you got any quests for me?", "Yes."))
                expectState(ClientOfKourend.STARTED)
                expectCarrying("veos_scroll")
                expectJournal("Use your feather on the enchanted scroll")
                // 4: a feather on the scroll.
                give("feather")
                useOnHeld("feather", "veos_scroll", expectDialogue = true)
                expectCarrying("veos_quill")
                expectJournal("Visit the following districts")
                // The store owners, the last one completing the information.
                keeper("piscarilius_generalstore_keeper", LEENZ, "Port Piscarilius", "Port Piscarilius")
                keeper("hosidius_generalstore", HORACE, "Hosidius", "Hosidius")
                keeper("shayzien_generalstore", JENNIFER, "Shayzien", "Shayzien")
                keeper("lovakengj_generalstore", MUNTY, "Lovakengj", "Lovakenj")
                expectState(ClientOfKourend.STARTED)
                keeper("arceuus_generalstore", REGATH, "Arceuus", "Arceuus")
                expectState(ClientOfKourend.ALL_INFO)
                expectJournal("Return to Veos in Port Piscarilius")
                // Back to Veos: he takes the scroll and quill and hands over the orb.
                talk("veos", at = VEOS_PISC, options = listOf(CLIENT))
                expectState(ClientOfKourend.ORB)
                expectCarrying("veos_orb")
                expectNotCarrying("veos_scroll")
                expectNotCarrying("veos_quill")
                expectJournal("Use your Games necklace Wintertodt Camp teleport")
                // The orb by the Dark Altar.
                standAt(BY_DARK_ALTAR)
                expectJournal("Activate the mysterious orb")
                heldOp("veos_orb", "Activate", expectDialogue = true)
                expectState(ClientOfKourend.ORB_USED)
                expectNotCarrying("veos_orb")
                expectJournal("Return to Veos.")
                // Back to Veos: his client speaks.
                talk("veos", at = VEOS_PISC, options = listOf(CLIENT))
                expectComplete()
                expectCarrying("veos_lamp", 2)
                expectCarrying("veos_kharedsts_memoirs")
            }
        )

    /** "Can I ask you about <city>?", then "What is there to do in <city>?" (the quill writes it). */
    private fun PlaythroughBuilder.keeper(npc: String, at: CoordGrid, city: String, doCity: String) {
        talk(npc, at = at, options = listOf("Can I ask you about $city?", "What is there to do in $doCity?"))
    }

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, CLIENT_OF_KOUREND.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        const val CLIENT = "Let's talk about your client..."
        /** Veos on the Port Piscarilius dock (Wiki map pin). */
        val VEOS_PISC = coords("0_28_57_32_42")
        val VEOS_SARIM = coords("0_47_50_46_53")
        val LEENZ = coords("0_28_58_16_14")
        val HORACE = coords("0_27_56_46_4")
        val JENNIFER = coords("0_23_56_47_8")
        val MUNTY = coords("0_24_58_17_38")
        val REGATH = coords("0_26_58_56_12")
        /** A few tiles south of the Wiki's Dark Altar pin (1716,3883), in the orb's range. */
        val BY_DARK_ALTAR = CoordGrid(1716, 3878, 0)
    }
}
