package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.piratestreasure.PiratesTreasure
import org.rsmod.content.quests.piratestreasure.PiratesTreasure.Companion.PIRATES_TREASURE
import org.rsmod.map.CoordGrid

/**
 * Pirate's Treasure, one step per OSRS Wiki Quick guide step: Redbeard Frank wants Karamjan rum,
 * smuggled off Karamja in Luthas' banana crate to Wydin's back room; his key opens Hector's chest
 * in the Blue Moon Inn, whose message leads to Falador Park. The spade's Dig is SpadeDig's script.
 *
 * Not covered: the Port Sarim <-> Karamja boats (the runner teleports next to each target; the
 * ship's fade isn't driven headless), buying the rum at the Karamja bar and picking the bananas
 * (given), Gerrant's apron (given), and the gardener fight (the quest never reacts to his death:
 * the second dig completes it).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PiratesTreasurePlaythroughTest {
    @Test
    fun GameTestState.`pirates treasure playthrough`() =
        runPlaythrough(
            playthrough(PIRATES_TREASURE, PiratesTreasure::class, SpadeDig::class) {
                toRumRetrieved()
                // Quick guide: the rum to Frank, who hands over Hector's chest key.
                talk("redbeard_frank", options = listOf("Ok thanks, I'll go and get it."))
                expectState(2)
                expectNotCarrying("karamja_rum")
                expectCarrying("chest_key")
                chestToTreasure()
            }
        )

    /*
     * BUG (PiratesTreasure.kt:188-194): the rum leaves in the "Frank happily takes the rum..."
     * box hook, but the chest key and state 2 are only granted after runQuestSection returns, with
     * no `finally`. Closing the chat at that box cancels the script: the rum is gone, no key, state
     * stays 1, and a re-talk only says "Have ye brought some rum?" (no way to finish). Fix: grant
     * the key / state in a `finally` (as DoricsQuest does) or in the box hook itself.
     */
    @Disabled("PiratesTreasure.kt:188: rum taken in the box hook, key/state granted after the chat")
    @Test
    fun GameTestState.`pirates treasure close the rum hand-in then talk again`() =
        runPlaythrough(
            playthrough(PIRATES_TREASURE, PiratesTreasure::class, SpadeDig::class) {
                toRumRetrieved()
                talk("redbeard_frank", closeAt = CloseAt.Box)
                expectNotCarrying("karamja_rum")
                // Correct OSRS outcome: the trade went through (or nothing was lost).
                expectState(2)
                expectCarrying("chest_key")
            }
        )

    /** Quick guide 1-3: Frank, Luthas' crate, Wydin's back room. */
    private fun PlaythroughBuilder.toRumRetrieved() {
        // Quick guide 1: Redbeard Frank, by the Port Sarim pub.
        talk("redbeard_frank", at = FRANK, options = listOf("I'm in search of treasure.", "Yes."))
        expectState(1)
        // Quick guide 2: Karamjan rum and 10 bananas (bought / picked, given here).
        give("karamja_rum")
        give("banana", CRATE_SIZE)
        // Luthas on the customs officer, then the job.
        talk("luthas", at = LUTHAS, options = listOf("That customs officer is annoying isn't she?"))
        talk("luthas", options = listOf("Could you offer me employment on your plantation?"))
        // The rum in the crate outside (not the bedroom one), then Fill with the bananas.
        useOnLoc("karamja_rum", "bananacrate", near = CRATE, radius = 2)
        expectNotCarrying("karamja_rum")
        locOp("bananacrate", "Fill", near = CRATE, radius = 2)
        expectNotCarrying("banana")
        // Luthas pays for the full crate; it ships to Wydin.
        talk("luthas", options = listOf("Thank you, I'll be on my way"))
        expectCarrying("coins", CRATE_PAY)
        // Quick guide 3: Port Sarim. Gerrant's white apron, worn; Wydin hires you.
        give("white_apron")
        wear("white_apron")
        talk("wydin", at = WYDIN, options = listOf("Can I get a job here?"))
        // His back room, then the crate with the bananas on it.
        locOp("wydindoor", "Open", near = WYDIN, radius = 6)
        locOp("grocerycrate", "Search", near = WYDIN, radius = 8)
        expectCarrying("karamja_rum")
        expectState(1)
    }

    /** Quick guide 4-6: Hector's chest, the message, the dig in Falador Park. */
    private fun PlaythroughBuilder.chestToTreasure() {
        // Quick guide 4: upstairs in the Blue Moon Inn, the key on the chest in the west room.
        useOnLoc("chest_key", "piratechest", near = HECTORS_CHEST, radius = 3)
        expectState(3)
        expectNotCarrying("chest_key")
        expectCarrying("piratemessage")
        heldOp("piratemessage", "Read", expectDialogue = true)
        // Quick guide 5: dig in Falador Park; the gardener turns up angry.
        give("spade")
        standAt(TREASURE)
        heldOp("spade", "Dig")
        expectState(3)
        // Quick guide 6: dig again for the casket.
        standAt(TREASURE)
        heldOp("spade", "Dig")
        expectComplete()
        expectCarrying("pirate_casket")
        heldOp("pirate_casket", "Open")
        expectNotCarrying("pirate_casket")
        expectCarrying("coins", CRATE_PAY + CASKET_COINS)
        expectCarrying("gold_ring")
        expectCarrying("emerald")
    }

    private companion object {
        val FRANK = coords("0_47_50_44_50")
        val LUTHAS = coords("0_45_49_59_18")
        val WYDIN = coords("0_47_50_5_7")
        /** The crate outside Luthas' house (OSRS Wiki map pin). */
        val CRATE = CoordGrid(2939, 3149, 0)
        /** Hector's chest, Blue Moon Inn upstairs (OSRS Wiki map pin). */
        val HECTORS_CHEST = CoordGrid(3219, 3396, 1)
        /** The X by the Saradomin statue in Falador Park (the quest's dig check, OSRS Wiki pin). */
        val TREASURE = CoordGrid(2999, 3383, 0)
        const val CRATE_SIZE = 10
        const val CRATE_PAY = 30
        const val CASKET_COINS = 450
    }
}
