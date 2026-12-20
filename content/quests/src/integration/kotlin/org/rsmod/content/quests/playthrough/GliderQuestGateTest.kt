package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.travel.gliders.GnomeGliders
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gates on the gnome gliders (Ryan 12-08: every quest unlock is locked until the quest
 * is done; unlock_probes.py listed both as never refused in a test). Table-driven: each row is one
 * gated flight from Al Kharid. Before the quest: refused with the authored line and the player
 * stays put. With the quest done: the flight lands.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GliderQuestGateTest {
    private class Row(
        val name: String,
        /** Varps set before the locked try (other gates already open). */
        val open: Map<String, Int>,
        val questVarp: String,
        val complete: Int,
        /** Map button pressed; null = the map itself is the gate (refused at the pilot). */
        val button: String?,
        val refusal: String,
        val arrival: CoordGrid,
    )

    private val rows =
        listOf(
            Row(
                "Grand Tree: the pilot won't open the map",
                open = emptyMap(),
                questVarp = "grandtree",
                complete = GRAND_TREE_DONE,
                button = null,
                refusal = "You need to complete The Grand Tree quest to fly the gnome gliders.",
                arrival = GANDIUS,
            ),
            Row(
                "One Small Favour (Bleemadge step): no flight to the Feldip Hills",
                open = mapOf("grandtree" to GRAND_TREE_DONE),
                questVarp = "onesmallfavour",
                complete = FAVOUR_DONE,
                button = "glidermap:ogrearea_button",
                refusal = "You need to complete One Small Favour to fly there.",
                arrival = FELDIP,
            ),
        )

    @Test
    fun GameTestState.`gated gliders refuse before the quest and fly after`() {
        for (row in rows) {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class, GnomeGliders::class) {
                    for ((varp, value) in row.open) setVarp(varp, value)
                    setVarp(row.questVarp, row.complete - 1)
                    npcOp("pilot_al_kharid", "Glider", at = AL_KHARID_PILOT, expectDialogue = false)
                    row.button?.let { ifButton(it) }
                    expectMessage(row.refusal)
                    idle(10)
                    expectNear(AL_KHARID_PILOT, 6)

                    setVarp(row.questVarp, row.complete)
                    npcOp("pilot_al_kharid", "Glider", at = AL_KHARID_PILOT, expectDialogue = false)
                    ifButton(row.button ?: "glidermap:karamja_button")
                    idle(10)
                    expectNear(row.arrival, 6)
                }
            )
        }
    }

    /**
     * "Glider-to <stop>", which a captain shows for the last stop you flew to
     * (`pilot_previous_destination`): the same gates as the map, then straight there.
     */
    @Test
    fun GameTestState.`glider-to flies straight to the last stop`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GnomeGliders::class) {
                setVarbit("pilot_previous_destination", GANDIUS_INDEX)
                setVarp("grandtree", GRAND_TREE_DONE - 1)
                npcOp("pilot_al_kharid", "Glider-to Gandius", at = AL_KHARID_PILOT, expectDialogue = false)
                expectMessage("You need to complete The Grand Tree quest to fly the gnome gliders.")
                idle(10)
                expectNear(AL_KHARID_PILOT, 6)

                setVarp("grandtree", GRAND_TREE_DONE)
                npcOp("pilot_al_kharid", "Glider-to Gandius", at = AL_KHARID_PILOT, expectDialogue = false)
                idle(10)
                expectNear(GANDIUS, 6)

                // Feldip still waits for One Small Favour.
                standAt(AL_KHARID_PILOT, teleport = true)
                setVarbit("pilot_previous_destination", FELDIP_INDEX)
                setVarp("onesmallfavour", FAVOUR_DONE - 1)
                npcOp("pilot_al_kharid", "Glider-to Lemantolly Undri", at = AL_KHARID_PILOT, expectDialogue = false)
                expectMessage("You need to complete One Small Favour to fly there.")
                idle(10)
                expectNear(AL_KHARID_PILOT, 6)
            }
        )

    /** Ape Atoll (Ookookolly Undri) opens with Monkey Madness II, which isn't built: always locked. */
    @Test
    fun GameTestState.`the ape atoll glider stays locked`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, GnomeGliders::class) {
                setVarp("grandtree", GRAND_TREE_DONE)
                setVarp("onesmallfavour", FAVOUR_DONE)
                npcOp("pilot_al_kharid", "Glider", at = AL_KHARID_PILOT, expectDialogue = false)
                ifButton("glidermap:apeatoll_button")
                expectMessage("This glider needs Monkey Madness II, which isn't available yet.")
                idle(10)
                expectNear(AL_KHARID_PILOT, 6)
            }
        )

    private companion object {
        /** GnomeGliders.GRAND_TREE_DONE / FAVOUR_DONE (private there; Feldip opens partway through
         *  One Small Favour, at Bleemadge's step, Wiki "Gnome glider"). */
        const val GRAND_TREE_DONE = 160
        const val FAVOUR_DONE = 170
        /** Glider.index of Gandius and Lemantolly Undri. */
        const val GANDIUS_INDEX = 1
        const val FELDIP_INDEX = 5
        val AL_KHARID_PILOT = CoordGrid(3280, 3212, 0)
        val GANDIUS = CoordGrid(2970, 2972, 0)
        val FELDIP = CoordGrid(2544, 2970, 0)
    }
}
