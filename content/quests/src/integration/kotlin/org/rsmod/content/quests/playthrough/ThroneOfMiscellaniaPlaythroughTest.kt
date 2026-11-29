package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania.Companion.THRONE_OF_MISCELLANIA

/**
 * Throne of Miscellania, one step per OSRS Wiki Quick guide step (Prince Brand route): flowers from
 * the Flower Girl, King Vargas, Brand's three sets of flattering answers with the flowers, the cake
 * and the ring, Queen Sigrid and the anthem (Brand's awful one, Ghrim's fix), the treaty, Derrik's
 * giant nib on logs for the giant pen, the signing, public support and the crowning.
 *
 * Random rolls the runner can't drive (see the quest's `courtSet`): each courtship talk asks one
 * open "Dialogue N" of its set at random. The test pre-ticks two of the three cache bits per set
 * (`setVarbit`), so the one left is asked and answered through the real menu. The Clap and Blow Kiss
 * emotes are emote-tab buttons the runner can't click (`PlayEmote`), so their bits are set directly.
 * Public support is a skilling/flower-buying loop (64 points from 25% to 75%): one bunch is bought
 * through the Flower Girl, the rest is set on `misc_approval`.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ThroneOfMiscellaniaPlaythroughTest {
    @Test
    fun GameTestState.`throne of miscellania playthrough`() =
        runPlaythrough(
            playthrough(THRONE_OF_MISCELLANIA, ThroneOfMiscellania::class) {
                requirements()
                // Quick guide: buy flowers from the Flower Girl in the castle courtyard (15gp).
                give("coins", FLOWER_PRICE)
                talk("misc_flowergirl", at = FLOWER_GIRL, options = listOf("One bunch, please."))
                expectCarrying("flowers_waterfall_quest_mixed")
                expectNotCarrying("coins")
                start()
                courtBrand()
                peace()
                support()
            }
        )

    /**
     * Interruption: closing the chat at each hand-in (Brand's flowers and ring, Sigrid's good
     * anthem for the treaty) loses nothing; using / talking again finishes the hand-in once.
     */
    @Test
    fun GameTestState.`throne of miscellania close at each hand-in`() =
        runPlaythrough(
            playthrough(THRONE_OF_MISCELLANIA, ThroneOfMiscellania::class) {
                requirements()
                start()
                talk("misc_prince_brand", at = BRAND)
                setVarbit("misc_s1_d2", 1)
                setVarbit("misc_s1_d3", 1)
                talk("misc_prince_brand", options = listOf("Be still, my heart."))
                expectVarbit("misc_s1_d1", 1)
                // Flowers: closed on "Are these for me? Really?" before "Yes".
                give("flowers_waterfall_quest_mixed")
                useOnNpc("flowers_waterfall_quest_mixed", "misc_prince_brand", closeAt = CloseAt.AfterPages(0))
                expectCarrying("flowers_waterfall_quest_mixed")
                expectVarbit("misc_s1_give", 0)
                useOnNpc("flowers_waterfall_quest_mixed", "misc_prince_brand", options = listOf("Yes"))
                expectNotCarrying("flowers_waterfall_quest_mixed")
                expectVarbit("misc_s1_give", 1)
                setVarbit("misc_s1_emote", 1)
                talk("misc_prince_brand")
                setVarbit("misc_s2_d1", 1)
                setVarbit("misc_s2_d3", 1)
                talk("misc_prince_brand", options = listOf("How inspiring!"))
                give("cake")
                useOnNpc("cake", "misc_prince_brand", options = listOf("Yes"))
                talk("misc_prince_brand")
                setVarbit("misc_s3_d1", 1)
                setVarbit("misc_s3_d2", 1)
                talk("misc_prince_brand", options = listOf("I'm glad to hear it."))
                setVarbit("misc_s3_emote", 1)
                // The ring: closed on "Is this for me? Really?" before "Yes": no trust, ring kept.
                give("gold_ring")
                useOnNpc("gold_ring", "misc_prince_brand", closeAt = CloseAt.AfterPages(0))
                expectCarrying("gold_ring")
                useOnNpc("gold_ring", "misc_prince_brand", options = listOf("Yes", "Yes"))
                expectNotCarrying("gold_ring")
                toGoodAnthem()
                // Sigrid's treaty for the good anthem: closed after one page, then talked to again.
                talkAndClose("misc_queen_sigrid", closeAfter = 1, at = SIGRID)
                talk("misc_queen_sigrid")
                expectState(TREATY)
                expectCarrying("misc_treaty")
                expectNotCarrying("misc_good_anthem")
                talk("misc_queen_sigrid")
                expectState(TREATY)
                expectCarrying("misc_treaty")
            }
        )

    /**
     * Requirements: Vargas turns you away without Heroes' Quest and The Fremennik Trials (each
     * alone is not enough); with both he offers the quest.
     */
    @Test
    fun GameTestState.`throne of miscellania requirements`() =
        runPlaythrough(
            playthrough(THRONE_OF_MISCELLANIA, ThroneOfMiscellania::class) {
                talk("misc_king_vargas", at = VARGAS)
                expectState(0)
                completeOtherQuest(HEROES_QUEST)
                talk("misc_king_vargas")
                expectState(0)
                completeOtherQuest(FREMENNIK_TRIALS)
                start()
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(HEROES_QUEST)
        completeOtherQuest(FREMENNIK_TRIALS)
    }

    /** Quick guide: King Vargas, 1st floor of the south-west castle; chat option 1, then Brand. */
    private fun PlaythroughBuilder.start() {
        talk(
            "misc_king_vargas",
            at = VARGAS,
            options = listOf("Yes.", "I want to earn Prince Brand's approval."),
        )
        expectState(ThroneOfMiscellania.STARTED)
        expectVarbit("misc_grantedaudience", 1)
    }

    /** Quick guide (Prince Brand tab): three sets of answers, flowers, Clap, cake, Blow Kiss, ring. */
    private fun PlaythroughBuilder.courtBrand() {
        // Speak with Brand (south of the King): he agrees to give you a chance.
        talk("misc_prince_brand", at = BRAND)
        // Set 1 (random order, see the class doc): the poem, "Be still, my heart."
        setVarbit("misc_s1_d2", 1)
        setVarbit("misc_s1_d3", 1)
        talk("misc_prince_brand", options = listOf("Be still, my heart."))
        expectVarbit("misc_s1_d1", 1)
        // Done with the set: just "Good day".
        talk("misc_prince_brand")
        expectVarbit("misc_s1_d1", 1)
        // The flowers on the prince (not returned).
        useOnNpc("flowers_waterfall_quest_mixed", "misc_prince_brand", options = listOf("Yes"))
        expectVarbit("misc_s1_give", 1)
        expectNotCarrying("flowers_waterfall_quest_mixed")
        // Clap or Cheer in his room (emote button: see the class doc).
        setVarbit("misc_s1_emote", 1)
        // The formal introduction.
        talk("misc_prince_brand")
        expectHeard("you have not yet told me your name")
        // Set 2: "How inspiring!" (the saga).
        setVarbit("misc_s2_d1", 1)
        setVarbit("misc_s2_d3", 1)
        talk("misc_prince_brand", options = listOf("How inspiring!"))
        expectVarbit("misc_s2_d2", 1)
        // Use (don't eat) the cake on him.
        give("cake")
        useOnNpc("cake", "misc_prince_brand", options = listOf("Yes"))
        expectVarbit("misc_s2_give", 1)
        expectNotCarrying("cake")
        // Running the kingdom ("growing quite fond of you").
        talk("misc_prince_brand")
        expectHeard("growing quite fond of you")
        // Set 3: "I'm glad to hear it."
        setVarbit("misc_s3_d1", 1)
        setVarbit("misc_s3_d2", 1)
        talk("misc_prince_brand", options = listOf("I'm glad to hear it."))
        expectVarbit("misc_s3_d3", 1)
        // Blow Kiss (emote button), then the ring: he agrees to marry you.
        setVarbit("misc_s3_emote", 1)
        give("gold_ring")
        useOnNpc("gold_ring", "misc_prince_brand", options = listOf("Yes", "Yes"))
        expectNotCarrying("gold_ring")
        // Trusted: "How fares the kingdom?" / engaged: "Have you convinced my father yet?"
        talk("misc_prince_brand", options = listOf("Not yet, dear"))
        expectState(ThroneOfMiscellania.STARTED)
    }

    /** Quick guide: Sigrid, Vargas, Sigrid, Brand's awful anthem, Ghrim's good anthem. */
    private fun PlaythroughBuilder.toGoodAnthem() {
        // Speak with Queen Sigrid upstairs in the east castle.
        talk("misc_queen_sigrid", at = SIGRID)
        expectState(RECOGNITION)
        // Return west to King Vargas: he wants her anthem changed.
        talk("misc_king_vargas", at = VARGAS, options = listOf("Never mind."))
        expectState(ANTHEM_ASKED)
        // Back east: the queen wants a new anthem.
        talk("misc_queen_sigrid")
        expectState(NEW_ANTHEM)
        // Prince Brand writes the awful anthem.
        talk("misc_prince_brand", at = BRAND)
        expectState(AWFUL)
        expectCarrying("misc_awful_anthem")
        // Advisor Ghrim (the world spawns the op-less multinpc base), chat option 1.
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("What am I meant to be doing again?"))
        expectState(GOOD)
        expectCarrying("misc_good_anthem")
        expectNotCarrying("misc_awful_anthem")
    }

    /** Quick guide: the anthem, the treaty, Derrik's nib, the giant pen and the signing. */
    private fun PlaythroughBuilder.peace() {
        toGoodAnthem()
        // The good anthem to the queen: the treaty.
        talk("misc_queen_sigrid", at = SIGRID)
        expectState(TREATY)
        expectCarrying("misc_treaty")
        expectNotCarrying("misc_good_anthem")
        // The treaty to King Vargas: he needs a pen.
        talk("misc_king_vargas", at = VARGAS, options = listOf("Never mind."))
        expectState(PEN)
        expectCarrying("misc_treaty")
        // Derrik by the anvil north of the castle, with an iron bar, chat option 2.
        give("iron_bar")
        talk("misc_smithy", at = DERRIK, options = listOf("I have a slightly strange request..."))
        expectCarrying("misc_giant_nib")
        expectNotCarrying("iron_bar")
        // The nib on logs: the giant pen.
        give("logs")
        useOnHeld("misc_giant_nib", "logs")
        expectCarrying("misc_giant_pen")
        expectNotCarrying("misc_giant_nib")
        expectNotCarrying("logs")
        // Back to the King: he signs (Brand's trust is held).
        talk("misc_king_vargas", at = VARGAS, options = listOf("Never mind."))
        expectState(SIGNED)
        expectNotCarrying("misc_giant_pen")
        expectNotCarrying("misc_treaty")
        expectVarbit("misc_approval", APPROVAL_START)
    }

    /** Quick guide "Gaining support": 75% approval, then King Vargas crowns you. */
    private fun PlaythroughBuilder.support() {
        // One bunch from the Flower Girl adds a point.
        give("coins", FLOWER_PRICE)
        talk("misc_flowergirl", at = FLOWER_GIRL, options = listOf("One bunch, please."))
        expectVarbit("misc_approval", APPROVAL_START + 1)
        // The rest of the raking / mining / buying loop (see the class doc).
        setVarbit("misc_approval", APPROVAL_NEEDED)
        // Ghrim checks the rating.
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("What am I meant to be doing again?"))
        expectState(SIGNED)
        // Speak with King Vargas at 75%.
        talk("misc_king_vargas", at = VARGAS)
        expectComplete()
    }

    private companion object {
        /** World spawns (`npcs_members_infobox.toml` in the misc area module). */
        val VARGAS = coords("1_39_60_5_21")
        val BRAND = coords("1_39_60_5_12")
        val GHRIM = coords("1_39_60_4_17")
        val SIGRID = coords("1_40_60_54_36")
        val DERRIK = coords("0_39_60_54_56")
        val FLOWER_GIRL = coords("0_39_60_19_27")

        /** Quest states (ThroneOfMiscellania's private constants). */
        const val RECOGNITION = 20
        const val ANTHEM_ASKED = 30
        const val NEW_ANTHEM = 40
        const val AWFUL = 50
        const val GOOD = 60
        const val TREATY = 70
        const val PEN = 80
        const val SIGNED = 90

        const val FLOWER_PRICE = 15
        /** `misc_approval` is 7-bit (127 = 100%): 25% at the signing, 75% to be crowned. */
        const val APPROVAL_START = 32
        const val APPROVAL_NEEDED = 96
    }
}
