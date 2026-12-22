package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT

/**
 * Gertrude's Cat, one step per OSRS Wiki Quick guide step. Gertrude is the `gertrude` multinpc base
 * (her `gertrude_quest` child holds the quest's Talk-to); Fluffs is the lumber mill's upper floor
 * spawn (`quests/npcs.toml`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GertrudesCatPlaythroughTest {
    @Test
    fun GameTestState.`gertrudes cat playthrough`() =
        runPlaythrough(
            playthrough(
                GERTRUDES_CAT,
                GertrudesCat::class,
                LadderFallback::class,
                TransportFallback::class,
            ) {
                // Quick guide 1: Gertrude, west of Varrock.
                talk("gertrude", at = GERTRUDE, options = listOf("Yes."))
                expectState(GertrudesCat.STARTED)
                // Quick guide 2: her sons in Varrock Square want 100 coins.
                give("coins", 100)
                talk(
                    "shilop",
                    at = SHILOP,
                    options = listOf("What will make you tell me?", "Okay then, I'll pay."),
                )
                expectState(GertrudesCat.TOLD)
                expectNotCarrying("coins")
                fluffsFed()
                // Quick guide 7: a kitten in one of the Lumber Yard's crates.
                locOpUntil(
                    "gertrudeempty_crate",
                    "Search",
                    near = YARD,
                    obj = "gertrudekittens",
                    count = 1,
                    radius = 16,
                )
                expectState(GertrudesCat.FED)
                // Quick guide 8: give Fluffs her kitten.
                useOnNpc("gertrudekittens", "gertrudescat")
                expectState(GertrudesCat.RETURNED)
                expectNotCarrying("gertrudekittens")
                // Quick guide 9: back to Gertrude for the reward.
                talk("gertrude")
                expectComplete()
                expectCarrying("chocolate_cake")
                expectCarrying("stew")
            }
        )

    /** Turning the boys down first: no coins taken, and they still talk after. */
    @Test
    fun GameTestState.`gertrudes cat refuse the boys then pay`() =
        runPlaythrough(
            playthrough(GERTRUDES_CAT, GertrudesCat::class) {
                talk("gertrude", at = GERTRUDE, options = listOf("Yes."))
                give("coins", 100)
                talk(
                    "wilough",
                    at = WILOUGH,
                    options = listOf("What will make you tell me?", "I'm not paying you a penny."),
                )
                expectState(GertrudesCat.STARTED)
                expectCarrying("coins", 100)
                talk(
                    "wilough",
                    options = listOf("What will make you tell me?", "Okay then, I'll pay."),
                )
                expectState(GertrudesCat.TOLD)
                expectNotCarrying("coins")
            }
        )

    /*
     * BUG (interruption): GertrudesCat.feedMilk (GertrudesCat.kt:150-158) deletes the milk and
     * adds the bucket before the "Mew!" dialogue but sets MILKED only after it. Closing the
     * dialogue (walking off) cancels the script there: the milk is gone and the state stays TOLD,
     * so the player has to fetch more milk. feedSardine (:166/:168) and returnKitten (:173/:175)
     * have the same order (the sardine has to be made again; the kitten searched for again). Fix:
     * set the state before the dialogue, as OSRS advances on the use itself.
     */
    @Test
    fun GameTestState.`gertrudes cat close fluffs dialogue at the milk`() =
        runPlaythrough(
            playthrough(GERTRUDES_CAT, GertrudesCat::class) {
                talk("gertrude", at = GERTRUDE, options = listOf("Yes."))
                give("coins", 100)
                talk(
                    "shilop",
                    at = SHILOP,
                    options = listOf("What will make you tell me?", "Okay then, I'll pay."),
                )
                give("bucket_milk")
                useOnNpc(
                    "bucket_milk",
                    "gertrudescat",
                    at = FLUFFS,
                    closeAt = CloseAt.AfterPages(0),
                )
                expectNotCarrying("bucket_milk")
                expectCarrying("bucket_empty")
                expectState(GertrudesCat.MILKED)
            }
        )

    /** Quick guide 3-6: Fluffs drinks the milk, the seasoned sardine is made and eaten. */
    private fun PlaythroughBuilder.fluffsFed() {
        // Quick guide 3: up the lumber mill's ladder (the real loc, as a player climbs it), Fluffs
        // won't be picked up.
        locOp("fai_varrock_ladder", "Climb-up", near = LADDER, radius = 2)
        expectLevel(1)
        npcOp("gertrudescat", "Pick-up", at = FLUFFS)
        expectState(GertrudesCat.TOLD)
        // Quick guide 4: a bucket of milk.
        give("bucket_milk")
        useOnNpc("bucket_milk", "gertrudescat")
        expectState(GertrudesCat.MILKED)
        expectNotCarrying("bucket_milk")
        expectCarrying("bucket_empty")
        // Quick guide 5: Gertrude suggests doogle sardines.
        talk("gertrude")
        expectState(GertrudesCat.MILKED)
        // Quick guide 6: rub doogle leaves on a raw sardine and feed it to Fluffs.
        give("doogleleaves")
        give("raw_sardine")
        useOnHeld("doogleleaves", "raw_sardine")
        expectCarrying("seasoned_sardine")
        expectNotCarrying("raw_sardine")
        expectNotCarrying("doogleleaves")
        // Back from Gertrude's house: up the lumber mill's ladder again, as a player climbs it (B4 strict run
        // 50774040529 step 24 stopped looking for a way up to Fluffs).
        locOp("fai_varrock_ladder", "Climb-up", near = LADDER, radius = 2)
        expectLevel(1)
        useOnNpc("seasoned_sardine", "gertrudescat")
        expectState(GertrudesCat.FED)
        expectNotCarrying("seasoned_sardine")
    }

    private companion object {
        val GERTRUDE = coords("0_49_53_15_17")
        val SHILOP = coords("0_50_53_20_43")
        val WILOUGH = coords("0_50_53_21_42")
        val FLUFFS = coords("1_51_54_46_52")
        /** The Lumber Yard's ground floor, under Fluffs. */
        val YARD = coords("0_51_54_46_50")
        /** The lumber mill's ladder up to Fluffs (3310, 3509, 0). */
        val LADDER = coords("0_51_54_46_53")
    }
}
