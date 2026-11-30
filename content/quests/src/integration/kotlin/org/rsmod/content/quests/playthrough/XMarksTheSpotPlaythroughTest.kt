package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.map.CoordGrid

/**
 * X Marks the Spot, one step per OSRS Wiki Quick guide step: Veos in the Sheared Ram (Lumbridge),
 * the four dig sites (Bob's Brilliant Axes, behind Lumbridge Castle's kitchen, north-west of the
 * Draynor jail with the orb, the Draynor pig pen) and the ancient casket to Veos at Port Sarim.
 * Veos stands at his world spawns (`veos_lumbridge` / `veos_sarim` multinpc bases); the dig tiles
 * are the Wiki map pins the quest uses.
 *
 * Veos's multinpc varbits are set by the quest's login sync, which the harness doesn't run before
 * the first step, so they are set as a login would (Lumbridge 2, Port Sarim 3).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class XMarksTheSpotPlaythroughTest {
    @Test
    fun GameTestState.`x marks the spot playthrough`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, SpadeDig::class) {
                setVarbit("veos_lumbridge_vis", 2)
                setVarbit("veos_sarim_vis", 3)
                give("spade")
                // Quick guide 1: Veos in the Sheared Ram (the "visited Great Kourend" chat).
                talk("veos_lumbridge", at = VEOS_LUMBRIDGE, options = listOf("Can I help?", "Sounds good, what should I do?"))
                expectState(1)
                expectCarrying("cluequest_clue1")
                expectJournal("small room attached to Bob's Brilliant Axes")
                // 2: by Bob's Brilliant Axes.
                standAt(DIG_BOB)
                heldOp("spade", "Dig")
                expectState(2)
                expectCarrying("cluequest_clue2")
                expectJournal("Dig behind Lumbridge Castle, just outside the kitchen door")
                // 3: behind Lumbridge Castle's kitchen.
                standAt(DIG_CASTLE)
                heldOp("spade", "Dig")
                expectState(3)
                expectCarrying("cluequest_clue3")
                expectJournal("Go to Draynor Village")
                // 4-5: to Draynor with the orb (hot / cold), dig north-west of the jail.
                standAt(DIG_ORB)
                heldOp("cluequest_clue3", "Feel")
                expectJournal("Dig north-west of the Draynor Village jail")
                heldOp("spade", "Dig")
                expectState(4)
                expectCarrying("cluequest_clue4")
                expectJournal("Dig in the pig pen")
                // 6: the pig pen by Martin the Master Gardener.
                standAt(DIG_PIGPEN)
                heldOp("spade", "Dig", expectDialogue = true)
                expectState(5)
                expectCarrying("cluequest_casket")
                expectJournal("Use the ancient casket on Veos at the Port Sarim docks")
                // 7: the casket to Veos at Port Sarim.
                talk("veos_sarim", at = VEOS_SARIM)
                expectComplete()
                expectNotCarrying("cluequest_casket")
                expectCarrying("coins", 200)
                expectCarrying("cluequest_lamp")
            }
        )

    /** Digging at the next clue's spot without that clue in hand finds nothing (state kept). */
    @Test
    fun GameTestState.`x marks the spot dig needs the clue`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, SpadeDig::class) {
                setVarbit("veos_lumbridge_vis", 2)
                give("spade")
                talk("veos_lumbridge", at = VEOS_LUMBRIDGE, options = listOf("Can I help?", "Sounds good, what should I do?"))
                expectState(1)
                standAt(DIG_CASTLE)
                heldOp("spade", "Dig")
                expectState(1)
                expectCarrying("cluequest_clue1")
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, X_MARKS_THE_SPOT.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** Veos in the Sheared Ram (Quest Helper 3228,3242). */
        val VEOS_LUMBRIDGE = coords("0_50_50_28_42")
        /** Veos on the Port Sarim pier (Quest Helper 3054,3245). */
        val VEOS_SARIM = coords("0_47_50_46_53")
        /* OSRS Wiki "Map:X Marks the Spot" pins (the quest's dig spots). */
        val DIG_BOB = CoordGrid(3230, 3210, 0)
        val DIG_CASTLE = CoordGrid(3203, 3212, 0)
        val DIG_ORB = CoordGrid(3108, 3264, 0)
        val DIG_PIGPEN = CoordGrid(3077, 3260, 0)
    }
}
