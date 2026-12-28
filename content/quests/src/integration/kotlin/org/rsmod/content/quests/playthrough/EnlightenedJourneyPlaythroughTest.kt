package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney
import org.rsmod.content.quests.enlightenedjourney.EnlightenedJourney.Companion.ENLIGHTENED_JOURNEY

/**
 * Enlightened Journey, one step per OSRS Wiki Quick guide step: Auguste on Entrana, the origami
 * balloon and the two experiments, the expedition materials, the willow basket, the flight to
 * Taverley and Auguste there. The full route plus segments seeded at the basket and at the
 * landing.
 *
 * The flight is the quest's simplified one: one plan menu per screen (the Quick guide's moves for
 * that screen, written "S1 L1 R9 ..."). Not driven: growing the willow sapling and cutting its
 * branches (Farming; the 12 branches are given), dyeing, silk and the bowl (given).
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnlightenedJourneyPlaythroughTest {
    @Test
    fun GameTestState.`enlightened journey playthrough`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                gettingStarted()
                bigBalloon()
                flightAndFinish()
            }
        )

    /** From the hand-ins (stage 70: every material handed in). */
    @Test
    fun GameTestState.`enlightened journey from the basket`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                setLevel("firemaking", 20)
                forceState(EnlightenedJourney.HANDED_IN)
                setVarbit("zep_rdye", 1)
                setVarbit("zep_ydye", 1)
                setVarbit("zep_sandbags", 8)
                setVarbit("zep_silk", 10)
                setVarbit("zep_bowl", 1)
                bigBalloon()
                flightAndFinish()
            }
        )

    /** From the landing at Taverley (stage 100, Auguste shown at the Taverley balloon). */
    @Test
    fun GameTestState.`enlightened journey from the landing`() =
        runPlaythrough(
            playthrough(ENLIGHTENED_JOURNEY, EnlightenedJourney::class) {
                forceState(EnlightenedJourney.LANDED)
                setVarbit("zep_multi_piccard", 1)
                finishAtTaverley()
            }
        )

    private companion object {
        /** Auguste on Entrana, north of the Herblore shop (the balloon pin 2810,3356). */
        val AUGUSTE = coords("0_43_52_58_28")
        /** The sand pit slightly south of Auguste. */
        val SAND_PIT = coords("0_43_52_58_20")
        /** The Taverley balloon multinpc (Auguste at `zep_multi_piccard` 1). */
        val TAVERLEY = coords("0_45_53_57_30")

        /** The Taverley route's three screens (Balloons.Station.TAVERLEY, the Quick guide). */
        val SCREENS = listOf("S1 L1 R9 X1 R2 N1 R5", "L1 R1 L1 R10 L1 R5", "R7 X1 N1 R3 L1 R4 N1")

        /** Getting started (stages 0-70). */
        fun PlaythroughBuilder.gettingStarted() {
            // Requirements: 20 quest points, 36 Crafting, 30 Farming, 20 Firemaking.
            setQuestPoints(20)
            setLevel("crafting", 36)
            setLevel("farming", 30)
            setLevel("firemaking", 20)
            // Talk to Auguste on Entrana (3 times): the start, the hot air, the materials.
            talk("zep_piccard", at = AUGUSTE, options = listOf("Yes."))
            expectState(EnlightenedJourney.STARTED)
            talk("zep_piccard", options = listOf("Umm, yes. What's your point?"))
            expectState(EnlightenedJourney.MATERIALS)
            give("papyrus", 3)
            give("ball_of_wool")
            give("sack_potato_10")
            give("unlit_candle")
            talk("zep_piccard", options = listOf("Yes."))
            expectState(EnlightenedJourney.ORIGAMI)
            // Use the papyrus with the ball of wool.
            useOnHeld("papyrus", "ball_of_wool", expectDialogue = true)
            expectCarrying("zep_test_balloon_struc")
            expectCarrying("papyrus", 2)
            // Use the unlit candle on the balloon structure.
            useOnHeld("unlit_candle", "zep_test_balloon_struc", expectDialogue = true)
            expectCarrying("zep_test_balloon")
            // Talk to Auguste again (the first experiment).
            talk("zep_piccard")
            expectState(EnlightenedJourney.FIRST_TEST)
            expectNotCarrying("zep_test_balloon")
            // Again, with the two papyrus and the sack of potatoes.
            talk("zep_piccard", options = listOf("Yes, I have them here."))
            expectState(EnlightenedJourney.SECOND_TEST)
            expectNotCarrying("papyrus")
            expectNotCarrying("sack_potato_10")
            // His sapling and the materials list.
            talk("zep_piccard")
            expectState(EnlightenedJourney.EXPEDITION)
            expectCarrying("zep_plantpot_willow_sapling")
            expectCarrying("basket_apple_5")
            // Fill the sacks with sand slightly south of Auguste.
            give("sack_empty", 8)
            useOnLoc("sack_empty", "sandpit", near = SAND_PIT, radius = 12)
            expectCarrying("zep_sandbag", 8)
            expectNotCarrying("sack_empty")
            // Give Auguste the dyes, ten silk, a bowl and eight sandbags.
            give("yellowdye")
            give("reddye")
            give("silk", 10)
            give("bowl_empty")
            talk(
                "zep_piccard",
                options =
                    listOf(
                        "Yes, I want to give you some items.",
                        "Dye.",
                        "Sandbags.",
                        "Silk.",
                        "Bowl.",
                    ),
                // Closed right after the last hand-in's "That's the last of it!" (rsmod-backlog#1559): the stage
                // still moves to 80, so the basket frame takes the branches.
                closeAt = CloseAt.AfterPages(3),
            )
            expectVarbit("zep_rdye", 1)
            expectVarbit("zep_ydye", 1)
            expectVarbit("zep_sandbags", 8)
            expectVarbit("zep_silk", 10)
            expectVarbit("zep_bowl", 1)
            expectState(EnlightenedJourney.HANDED_IN)
        }

        /** The big balloon: the willow branches on the frame (stage 80). */
        fun PlaythroughBuilder.bigBalloon() {
            give("willow_branch", 12)
            useOnLoc(
                "willow_branch",
                "zep_basket_metal_frame",
                near = AUGUSTE,
                radius = 10,
                expectDialogue = true,
            )
            expectState(EnlightenedJourney.BASKET)
            expectVarbit("zep_multi_basket", 2)
            expectNotCarrying("willow_branch")
        }

        /** Talk to Auguste ("Okay."), fly the three screens, then Auguste at Taverley. */
        fun PlaythroughBuilder.flightAndFinish() {
            give("logs", 10)
            give("tinderbox")
            talk("zep_piccard", at = AUGUSTE, options = listOf("Okay.") + SCREENS)
            expectState(EnlightenedJourney.LANDED)
            expectVarbit("zep_multi_piccard", 1)
            expectNotCarrying("logs")
            finishAtTaverley()
        }

        /** Finishing up: Auguste at the Taverley balloon. */
        fun PlaythroughBuilder.finishAtTaverley() {
            talk("zep_multi_piccard", at = TAVERLEY)
            expectComplete()
            expectCarrying("zep_bomber_jacket")
            expectCarrying("zep_bomber_cap")
        }
    }
}
