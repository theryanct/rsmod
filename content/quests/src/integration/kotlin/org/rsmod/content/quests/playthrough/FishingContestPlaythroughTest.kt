package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fishingcontest.FishingContest
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.map.CoordGrid

/**
 * Fishing Contest, one step per OSRS Wiki Quick guide step: Vestri north of Catherby (Fishing 10),
 * the garlic, red vine worms and a fishing rod, the Hemenster gate with the pass, garlic in the
 * west wall pipe, Bonzo's 5 coin fee (the Sinister Stranger moves off the pipes), the pipe spot,
 * the giant carp to Bonzo for the trophy, the trophy back to Vestri. Npcs are the world spawns
 * (content/quests npcs.toml); the pipe and gate tiles are the real map's.
 *
 * Gathered, not played: garlic (Seers' table), red vine worms (dug at McGrubor's Wood) and the
 * rod (Grandpa Jack), which `give` stands in for, and the giant carp: the pipe spot catches it on
 * a 1-in-3 roll, so the spot is baited once (sardine or carp) and the carp is then given.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FishingContestPlaythroughTest {
    @Test
    fun GameTestState.`fishing contest playthrough`() =
        runPlaythrough(
            playthrough(FISHING_CONTEST, FishingContest::class) {
                setLevel("fishing", 10)
                // Quick guide 1: Vestri, north of Catherby.
                talk("tunnel_dwarf1", at = VESTRI, options = START)
                expectState(1)
                expectCarrying("fishing_competition_pass")
                expectJournal("If you need garlic, go to Seers' Village")
                // 2-5: garlic, red vine worms, a fishing rod (gathered), the entry fee.
                give("garlic")
                give("red_vine_worm", 2)
                give("fishing_rod")
                give("coins", 5)
                // 6: through the Hemenster gate with the pass.
                locOp("fishinggateclosedr", "Open", near = GATE, radius = 1, side = Side.East)
                // 7: garlic in the pipes (the west pipe is the one in walk reach).
                useOnLoc("garlic", "garlicpipe", near = WEST_PIPE, radius = 0, expectDialogue = true)
                expectNotCarrying("garlic")
                expectJournal("Pay Bonzo 5 coins.")
                // 8: Bonzo's fee; the Sinister Stranger leaves the pipe spot.
                talk("bonzo", at = BONZO, options = listOf("I'll enter the competition please."))
                // Quest Helper 3 (fishNearPipes): paid with the garlic already in.
                expectState(FishingContest.PIPES)
                npcOp("0_41_53_sinisterfishspot", "Bait", at = PIPE_SPOT, expectDialogue = false)
                // The 1-in-3 carp roll isn't driven: the catch is given.
                give("raw_giant_carp")
                useOnNpc("raw_giant_carp", "bonzo", at = BONZO)
                expectState(FishingContest.TROPHY)
                expectCarrying("hemenster_fishing_trophy")
                expectJournal("After winning the contest, make your way back to the dwarf")
                // 9: the trophy back to Vestri.
                talk("tunnel_dwarf1", at = VESTRI)
                expectComplete()
                expectNotCarrying("hemenster_fishing_trophy")
            }
        )

    /**
     * Quest Helper's order: Bonzo's fee first (2, putGarlicInPipe), then the garlic (3,
     * fishNearPipes), which moves the Sinister Stranger off the pipe spot.
     */
    @Test
    fun GameTestState.`fishing contest fee before the garlic`() =
        runPlaythrough(
            playthrough(FISHING_CONTEST, FishingContest::class) {
                setLevel("fishing", 10)
                talk("tunnel_dwarf1", at = VESTRI, options = START)
                expectState(1)
                give("garlic")
                give("red_vine_worm", 2)
                give("fishing_rod")
                give("coins", 5)
                locOp("fishinggateclosedr", "Open", near = GATE, radius = 1, side = Side.East)
                talk("bonzo", at = BONZO, options = listOf("I'll enter the competition please."))
                expectState(FishingContest.PAID)
                expectJournal("Put a Garlic in the pipes")
                useOnLoc("garlic", "garlicpipe", near = WEST_PIPE, radius = 0, expectDialogue = true)
                expectState(FishingContest.PIPES)
                expectJournal("Pay Bonzo 5 coins.")
                npcOp("0_41_53_sinisterfishspot", "Bait", at = PIPE_SPOT, expectDialogue = false)
                give("raw_giant_carp")
                useOnNpc("raw_giant_carp", "bonzo", at = BONZO)
                expectState(FishingContest.TROPHY)
            }
        )

    /** Requirement: at 9 Fishing Vestri won't trust you (state 0, no pass). */
    @Test
    fun GameTestState.`fishing contest needs 10 fishing`() =
        runPlaythrough(
            playthrough(FISHING_CONTEST, FishingContest::class) {
                setLevel("fishing", 9)
                talk("tunnel_dwarf1", at = VESTRI, options = START.dropLast(1))
                expectState(0)
                expectNotCarrying("fishing_competition_pass")
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, FISHING_CONTEST.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        val START =
            listOf(
                "I was wondering what was down those stairs?",
                "Why not?",
                "If you were my friend I wouldn't mind it.",
                "Well, let's be friends!",
                "Yes.",
            )

        /** Vestri's world spawn (Quest Helper 2821,3486). */
        val VESTRI = coords("0_44_54_5_31")
        val BONZO = coords("0_41_53_16_45")
        val PIPE_SPOT = coords("0_41_53_13_51")
        val GATE = CoordGrid(2642, 3441, 0)
        val WEST_PIPE = CoordGrid(2636, 3446, 0)
    }
}
