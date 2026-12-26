package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney.Companion.ENLIGHTENED_JOURNEY
import org.rsmod.game.entity.Player

/**
 * Enlightened Journey's origami-stage menus (Wiki transcript): "Talking to Auguste after losing
 * the required materials" and "Giving Auguste a dyed origami balloon" answer both options with
 * `above`: the how-to, or what is still needed.
 *
 * Its own class, not EnlightenedJourneyPlaythroughTest: InterruptionTest sweeps every enabled test
 * there, and these assert the text of one uninterrupted chat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnlightenedJourneyBranchesTest {
    @Test
    fun GameTestState.`auguste after losing the materials`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.ORIGAMI)
                talk("zep_piccard", at = AUGUSTE, options = listOf(HOW))
                expectHeard(HOW_TO)
                talk("zep_piccard", options = listOf(LOST))
                expectHeard("You don't seem to have any of the materials.")
                expectNotHeard(HOW_TO)
            }
        )

    @Test
    fun GameTestState.`auguste given a dyed balloon`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.ORIGAMI)
                give("zep_toy_balloon_blue")
                talk("zep_piccard", at = AUGUSTE, options = listOf(HOW))
                expectHeard("The dye could contaminate the experiment.")
                expectHeard(HOW_TO)
                give("papyrus", 3)
                talk("zep_piccard", options = listOf(LOST))
                expectHeard("You need a ball of wool, an unlit candle, and a full sack of potatoes.")
                expectState(EnlightenedJourney.ORIGAMI)
            }
        )

    /**
     * All five materials handed in, the chat closed at the menu after the last one: the items are gone, so the
     * hand-in counts (stage 80) and the twelve willow branches weave the basket on the frame.
     */
    @Test
    fun GameTestState.`the chat closed after the last hand-in still lets the frame take the branches`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.EXPEDITION)
                give("yellowdye")
                give("reddye")
                give("zep_sandbag", 8)
                give("silk", 10)
                give("bowl_empty")
                talk(
                    "zep_piccard",
                    at = AUGUSTE,
                    options = listOf("Yes, I want to give you some items.", "Dye.", "Sandbags.", "Silk.", "Bowl."),
                    closeAt = CloseAt.AfterPages(0),
                )
                expectVarbit("zep_bowl", 1)
                expectNotCarrying("bowl_empty")
                expectState(EnlightenedJourney.HANDED_IN)
                give("willow_branch", 12)
                useOnLoc("willow_branch", "zep_basket_metal_frame", near = AUGUSTE, radius = 10, expectDialogue = true)
                expectState(EnlightenedJourney.BASKET)
                expectNotCarrying("willow_branch")
            }
        )

    /**
     * A character saved at stage 70 with every material handed in (the chat closed after the last hand-in, before the
     * fix): the frame takes the branches all the same.
     */
    @Test
    fun GameTestState.`a character left at 70 with all five handed in can weave the basket`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.EXPEDITION)
                setVarbit("zep_rdye", 1)
                setVarbit("zep_ydye", 1)
                setVarbit("zep_sandbags", 8)
                setVarbit("zep_silk", 10)
                setVarbit("zep_bowl", 1)
                give("willow_branch", 12)
                useOnLoc("willow_branch", "zep_basket_metal_frame", near = AUGUSTE, radius = 10, expectDialogue = true)
                expectState(EnlightenedJourney.BASKET)
                expectNotCarrying("willow_branch")
            }
        )

    /* A completed step counts even if the chat is closed early: its item change and stage, together and once. */

    @Test
    fun GameTestState.`the origami balloon shown, the chat closed early, counts once`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.ORIGAMI)
                give("zep_test_balloon", 2)
                val slots = IntArray(1)
                server("count the pack") { slots[0] = used(it) }
                talkAndClose("zep_piccard", closeAfter = 1, at = AUGUSTE)
                expectState(EnlightenedJourney.FIRST_TEST)
                expectCarrying("zep_test_balloon", 1)
                server("one balloon taken") { check(used(it) == slots[0] - 1) { "slots ${used(it)}, were ${slots[0]}" } }
            }
        )

    @Test
    fun GameTestState.`the second experiment's items, the chat closed after the yes, go once and closed before it stay`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.FIRST_TEST)
                give("papyrus", 4)
                give("sack_potato_10", 2)
                val slots = IntArray(1)
                server("count the pack") { slots[0] = used(it) }
                // Closed on the first page, before "Yes, I have them here.": nothing is handed in.
                talkAndClose("zep_piccard", closeAfter = 0, at = AUGUSTE)
                expectState(EnlightenedJourney.FIRST_TEST)
                server("nothing taken") { check(used(it) == slots[0]) { "slots ${used(it)}, were ${slots[0]}" } }
                talk("zep_piccard", options = listOf("Yes, I have them here."), closeAt = CloseAt.AfterPages(0))
                expectState(EnlightenedJourney.SECOND_TEST)
                expectCarrying("papyrus", 2)
                expectCarrying("sack_potato_10", 1)
                server("two papyrus and a sack taken") { check(used(it) == slots[0] - 3) { "slots ${used(it)}, were ${slots[0]}" } }
            }
        )

    @Test
    fun GameTestState.`the sapling and apples, the chat closed early, are given once`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.SECOND_TEST)
                val slots = IntArray(1)
                server("count the pack") { slots[0] = used(it) }
                talkAndClose("zep_piccard", closeAfter = 1, at = AUGUSTE)
                expectState(EnlightenedJourney.EXPEDITION)
                expectCarrying("zep_plantpot_willow_sapling")
                expectCarrying("basket_apple_5")
                server("two given") { check(used(it) == slots[0] + 2) { "slots ${used(it)}, were ${slots[0]}" } }
            }
        )

    @Test
    fun GameTestState.`the jacket and cap, the chat closed early, finish the quest once`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.LANDED)
                setVarbit("zep_multi_piccard", 1)
                val slots = IntArray(1)
                server("count the pack") { slots[0] = used(it) }
                talkAndClose("zep_multi_piccard", closeAfter = 1, at = TAVERLEY)
                expectComplete()
                expectCarrying("zep_bomber_jacket")
                expectCarrying("zep_bomber_cap")
                server("two given") { check(used(it) == slots[0] + 2) { "slots ${used(it)}, were ${slots[0]}" } }
            }
        )

    /** An opened route costs no logs (this server's choice): Entrana to Taverley with none, then with one kept. */
    @Test
    fun GameTestState.`an opened balloon route flies with no logs and takes none when carried`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.COMPLETE)
                setLevel("firemaking", 99)
                setVarbit("zep_multi_basket", 2)
                locOp("zep_basket_entrana", "Use", near = AUGUSTE, radius = 10, options = listOf("Taverley"), expectDialogue = true)
                expectMessage("You arrive safely in Taverley.")
                expectNear(TAVERLEY, radius = 8)
                // Back with Auguste at Taverley ("Yes."), a log carried: it stays.
                setVarbit("zep_multi_piccard", 1)
                give("logs")
                talk("zep_multi_piccard", at = TAVERLEY, options = listOf("Yes."))
                expectMessage("You arrive safely in Entrana.")
                expectNear(AUGUSTE, radius = 10)
                expectCarrying("logs", 1)
                locOp("zep_basket_entrana", "Use", near = AUGUSTE, radius = 10, options = listOf("Taverley"), expectDialogue = true)
                expectMessage("You arrive safely in Taverley.")
                expectCarrying("logs", 1)
            }
        )

    /**
     * A route not yet opened still takes its logs: the Crafting Guild without 10 oak logs isn't flown, and with 10 the
     * unlocking flight takes them and opens the route.
     */
    @Test
    fun GameTestState.`a balloon route not yet opened still needs its logs`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.COMPLETE)
                setLevel("firemaking", 99)
                setVarbit("zep_multi_basket", 2)
                give("oak_logs", 9)
                locOp("zep_basket_entrana", "Use", near = AUGUSTE, radius = 10, options = listOf("Crafting Guild"), expectDialogue = true)
                expectMessage("You need 10 oak logs to make this trip.")
                expectCarrying("oak_logs", 9)
                expectNear(AUGUSTE, radius = 10)
                // With the tenth the unlocking flight goes, and its 10 logs are taken.
                give("oak_logs", 1)
                locOp(
                    "zep_basket_entrana",
                    "Use",
                    near = AUGUSTE,
                    radius = 10,
                    options = listOf("Crafting Guild") + CRAFTING_GUILD_PLANS,
                    expectDialogue = true,
                )
                expectMessage("You arrive safely in Crafting Guild.")
                expectNotCarrying("oak_logs")
                expectVarbit("zep_multi_craft", 1)
            }
        )

    private companion object {
        /** The pack's used slots. */
        fun used(player: Player): Int = player.inv.count { it != null }

        /** The Taverley balloon multinpc (Auguste at `zep_multi_piccard` 1). */
        val TAVERLEY = coords("0_45_53_57_30")
        val AUGUSTE = coords("0_43_52_58_28")

        /** The Crafting Guild flight's right plan on each of its three screens (Balloons.kt, its Station). */
        val CRAFTING_GUILD_PLANS =
            listOf("R3 L2 R2 X1 R4 L1 X1 R2 N1 R1 L1 R1", "R1 N1 R1 L1 R4 N1 R3 L1 R6", "R2 S1 R6 X1 R3 N1 R3 N1")

        const val HOW = "How do you make the origami balloon?"
        const val LOST = "I lost some items, what do I need again?"
        const val HOW_TO = "First, use the papyrus on the ball of wool."
    }
}
