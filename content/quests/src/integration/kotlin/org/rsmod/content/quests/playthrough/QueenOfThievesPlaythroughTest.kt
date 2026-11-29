package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.generic.locs.manholes.Manholes
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.queenofthieves.QueenOfThieves
import org.rsmod.content.quests.queenofthieves.QueenOfThieves.Companion.QUEEN_OF_THIEVES
import org.rsmod.map.CoordGrid

/**
 * The Queen of Thieves, one step per OSRS Wiki Quick guide step: Tomas Lawry, Robert O'Reilly's
 * stew, the Port Piscarilius manhole down to the Warrens (Manholes + the loc transport), Devan
 * Rutter, murdering Conrad King, the tent and the Queen, Councillor Hughes' chest (Thieving's
 * success roll, so `locOpUntil`), the letter to Tomas and Lady Shauna's reward. Tomas, the Queen
 * and Conrad are op-less multinpc bases (`quests/npcs.toml`); clicks go through their bases.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QueenOfThievesPlaythroughTest {
    @Test
    fun GameTestState.`queen of thieves playthrough`() =
        runPlaythrough(
            playthrough(
                QUEEN_OF_THIEVES,
                QueenOfThieves::class,
                Manholes::class,
                TransportFallback::class,
                LadderFallback::class,
            ) {
                // Requirements: 20 Thieving, Client of Kourend.
                setLevel("thieving", 20)
                completeOtherQuest(CLIENT_OF_KOUREND)
                // Quick guide 1: Tomas Lawry outside the Port Piscarilius bank.
                talk("piscquest_official", at = TOMAS, options = listOf("I'm looking for a quest.", "Yes."))
                expectState(QueenOfThieves.STARTED)
                // Quick guide 2: Robert O'Reilly wants a stew (asked first without one).
                talk("piscquest_citizen", at = ROBERT)
                expectState(QueenOfThieves.ROBERT_ASKED)
                give("stew")
                relog()
                // Interruption: close at the stew hand-in; the stew and the state go together.
                talk("piscquest_citizen", options = listOf("Okay."), closeAt = CloseAt.Box)
                expectState(QueenOfThieves.STEW_GIVEN)
                expectNotCarrying("stew")
                talk("piscquest_citizen")
                // Quick guide 3: the manhole east of Robert's house, down to the Warrens.
                locOp("piscquest_manhole_closed", "Open", near = MANHOLE)
                locOp("piscquest_manhole_open", "Climb-down", near = MANHOLE)
                expectNear(WARRENS_LADDER)
                // Quick guide 4: Devan Rutter by the tent.
                talk("piscquest_thug", at = DEVAN, options = listOf("Nope, sounds good to me."))
                expectState(QueenOfThieves.KILL_ORDER)
                // Quick guide 6: back up, and murder Conrad King on the foodhall's southern dock.
                locOp("piscquest_manhole_ladder", "Climb-up", near = WARRENS_LADDER)
                expectNear(MANHOLE)
                npcOp("piscquest_target", "Murder", at = CONRAD, options = listOf("Brutally"))
                expectState(QueenOfThieves.KILLED)
                // Quick guide 7-8: back to the Warrens, Devan, into the tent, the Queen of Thieves.
                talk("piscquest_thug")
                expectState(QueenOfThieves.ADMITTED)
                locOp("piscquest_tentdoor", "Go-through", near = TENT_DOOR, from = OUTSIDE_TENT)
                expectNear(INSIDE_TENT, radius = 1)
                talk("piscquest_queen", at = QUEEN)
                expectState(QueenOfThieves.TASKED)
                expectVarbit("piscquest_queen_vis", 1)
                // Quick guide 9-10: Councillor Hughes' house in Kingstown, upstairs, the chest.
                locOp("fai_varrock_stairs", "Climb-up", near = HUGHES_STAIRS, radius = 2)
                locOpUntil("piscquest_chest_closed_picklock", "Picklock", near = CHEST, obj = "piscquest_documents", count = 1)
                expectState(QueenOfThieves.LETTER_FOUND)
                // Quick guide 11: the letter to Tomas (closed at the hand-in first).
                talk("piscquest_official", options = listOf("Let's talk about my quest."), closeAt = CloseAt.Box)
                expectState(QueenOfThieves.LETTER_GIVEN)
                expectNotCarrying("piscquest_documents")
                talk("piscquest_official")
                // Quick guide 12: Lady Shauna Piscarilius rewards you.
                talk("piscquest_queen")
                expectComplete()
                expectCarrying("coins", 2000)
            }
        )

    /** The optional poor looking woman names Robert; closing the Queen mid-speech resumes it. */
    @Test
    fun GameTestState.`queen of thieves citizen and interrupted queen`() =
        runPlaythrough(
            playthrough(QUEEN_OF_THIEVES, QueenOfThieves::class) {
                setLevel("thieving", 20)
                completeOtherQuest(CLIENT_OF_KOUREND)
                talk("piscquest_official", at = TOMAS, options = listOf("I'm looking for a quest.", "Yes."))
                expectState(QueenOfThieves.STARTED)
                talk("piscarilius_poor_citizen_female_3", at = POOR_WOMAN)
                expectState(QueenOfThieves.CITIZEN)
                talk("piscarilius_poor_citizen_female_3")
                expectState(QueenOfThieves.CITIZEN)
                // Past the stew, Devan and Conrad (played in the main test).
                forceState(QueenOfThieves.KILLED)
                // 20 pages in she has revealed herself (page 19); closing there keeps state 9.
                talkAndClose("piscquest_queen", closeAfter = 20, at = QUEEN)
                expectState(QueenOfThieves.REVEALED)
                relog()
                expectVarbit("piscquest_queen_vis", 1)
                talk("piscquest_queen")
                expectState(QueenOfThieves.TASKED)
            }
        )

    /** One below 20 Thieving (or without Client of Kourend) Tomas turns you away. */
    @Test
    fun GameTestState.`queen of thieves needs the requirements`() =
        runPlaythrough(
            playthrough(QUEEN_OF_THIEVES, QueenOfThieves::class) {
                setLevel("thieving", 19)
                completeOtherQuest(CLIENT_OF_KOUREND)
                talk("piscquest_official", at = TOMAS, options = listOf("I'm looking for a quest."))
                expectState(0)
            }
        )

    private companion object {
        val TOMAS = coords("0_28_59_4_5")
        val ROBERT = coords("0_28_58_2_45")
        val CONRAD = coords("0_28_58_54_24")
        val DEVAN = coords("0_27_158_38_36")
        val QUEEN = coords("0_27_158_36_44")
        val POOR_WOMAN = coords("0_28_58_11_30")

        val MANHOLE = CoordGrid(1813, 3745, 0)
        val WARRENS_LADDER = CoordGrid(1813, 10145, 0)
        val TENT_DOOR = CoordGrid(1765, 10149, 0)
        val OUTSIDE_TENT = CoordGrid(1765, 10149, 0)
        val INSIDE_TENT = CoordGrid(1765, 10150, 0)
        val HUGHES_STAIRS = CoordGrid(1671, 3680, 0)
        val CHEST = CoordGrid(1681, 3677, 1)
    }
}
