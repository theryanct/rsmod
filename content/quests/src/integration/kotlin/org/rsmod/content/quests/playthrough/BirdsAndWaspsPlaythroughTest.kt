package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.birdsandwasps.BirdsAndWasps
import org.rsmod.content.quests.birdsandwasps.BirdsAndWasps.Companion.BIRDS_AND_WASPS

/**
 * The Birds and the Wasps, one step per OSRS Wiki Quick guide step. The world spawns the multinpc
 * bases `baw_bea_multi` and `baw_bee_dealer_multi` (`npcs.toml`); the quest binds their children.
 * Hunting (stings, catches, feathers) and fletching (darts) are given, not played.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BirdsAndWaspsPlaythroughTest {
    @Test
    fun GameTestState.`birds and the wasps playthrough`() =
        runPlaythrough(
            playthrough(BIRDS_AND_WASPS, BirdsAndWasps::class) {
                // Quick guide 1: Farmer Bea, east of the south-east Varrock mine (cider optional).
                talk("baw_bea_multi", at = BEA, options = listOf("Yes.", "I'd love one."))
                expectState(10)
                expectNotCarrying("baw_bee_box")
                // Quick guide 2-3: the bee dealer at the Grand Exchange's east entrance.
                talk("baw_bee_dealer_multi", at = DEALER)
                expectState(15)
                expectCarrying("baw_bee_box")
                // Talking again while carrying the box hands out no second one.
                talk("baw_bee_dealer_multi")
                expectState(15)
                expectCarrying("baw_bee_box")
                // Quick guide 4: back to Bea; the bees were wasps.
                talk("baw_bea_multi")
                expectState(25)
                expectNotCarrying("baw_bee_box")
                // Quick guide 5: the crate next to Bea (the multiloc shows its quest variant).
                locOp(
                    "baw_equipment_crate_quest",
                    "Take-from",
                    near = BEA,
                    options = listOf("Take everything."),
                    expectDialogue = true,
                )
                expectCarrying("hunting_butterfly_net")
                expectCarrying("baw_bee_hunter_hat")
                expectCarrying("insect_repellent")
                // Empty-handed, Bea repeats the brief.
                talk("baw_bea_multi")
                expectState(25)
                // Quick guide 6-7: 50 wasp stings shown to Bea; she hands over two bird snares.
                give("baw_wasp_sting", 50)
                talk("baw_bea_multi")
                expectState(35)
                expectCarrying("baw_wasp_sting", 50)
                expectCarrying("hunting_ojibway_bird_snare", 2)
                // Quick guide 7: five honey buzzards caught (hunter's counter) and 50 feathers.
                setVarbit("baw_birds_caught", 5)
                give("baw_brown_feather", 50)
                talk("baw_bea_multi")
                expectState(45)
                // Quick guide 8: fletch 50 wasp darts and talk to her again.
                give("baw_wasp_dart", 50)
                talk("baw_bea_multi")
                expectComplete()
            }
        )

    /** Declining the start prompt leaves the quest unstarted. */
    @Test
    fun GameTestState.`birds and the wasps declined start`() =
        runPlaythrough(
            playthrough(BIRDS_AND_WASPS, BirdsAndWasps::class) {
                talk("baw_bea_multi", at = BEA, options = listOf("No."))
                expectState(0)
                talk("baw_bea_multi", options = listOf("Yes.", "No thank you."))
                expectState(10)
            }
        )

    /**
     * Interruption: close the stings hand-in on its first page, before Bea sees them. The stings
     * stay, the state stays, and a re-talk finishes the hand-in.
     */
    @Test
    fun GameTestState.`birds and the wasps interrupted hand-in`() =
        runPlaythrough(
            playthrough(BIRDS_AND_WASPS, BirdsAndWasps::class) {
                talk("baw_bea_multi", at = BEA, options = listOf("Yes.", "No thank you."))
                talk("baw_bee_dealer_multi", at = DEALER)
                talk("baw_bea_multi")
                expectState(25)
                give("baw_wasp_sting", 50)
                talkAndClose("baw_bea_multi", closeAfter = 0)
                expectState(25)
                expectCarrying("baw_wasp_sting", 50)
                expectNotCarrying("hunting_ojibway_bird_snare")
                talk("baw_bea_multi")
                expectState(35)
                expectCarrying("baw_wasp_sting", 50)
                expectCarrying("hunting_ojibway_bird_snare", 2)
            }
        )

    private companion object {
        val BEA = coords("0_51_52_52_49")
        val DEALER = coords("0_49_54_51_37")
    }
}
