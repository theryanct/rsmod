package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.handinthesand.HandInTheSand
import org.rsmod.content.quests.handinthesand.HandInTheSand.Companion.HAND_IN_THE_SAND
import org.rsmod.map.CoordGrid

/**
 * The Hand in the Sand, one step per OSRS Wiki Quick guide step, from state 0 to complete through
 * the real ops: Bert, the Guard Captain's beer, Zavistic Rarve (through the Wizards' Guild bell),
 * Bert's rota, Sandy's desk and pockets, Bert's scroll, the magical orb and Zavistic's teleport,
 * Betty's bottled water, the pink dye and rose-tinted lens, the counter, the sand, Sandy distracted
 * and his coffee, the activated orb and his confession, the runes and sand, Mazion's head and
 * Zavistic. Every Quest Helper value the quest writes is asserted in order (10 to 160 in tens),
 * with a relog after each stage.
 *
 * Random rolls: Sandy's pickpocket (1 in 2) is repeated until the sand comes (later attempts find
 * nothing, as the quest has it); the distraction (1 in 2) can only be tried once per chat (a
 * success ends the chat with Sandy staring out of the window), so the test random is seeded with
 * zeros right before it ([seedRolls], as LostTribePlaythroughTest's SEEDED_ROLLS).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HandInTheSandPlaythroughTest {
    /** Set by the scope setup: queues zeros on the test random (every 1-in-n roll succeeds). */
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`hand in the sand playthrough`() =
        runPlaythrough(
            playthrough(HAND_IN_THE_SAND, HandInTheSand::class) {
                setLevel("thieving", 17)
                setLevel("crafting", 49)

                // Sandy Hand 1: Bert in Yanille (Quick guide 2, 1).
                talk("handsand_bert", at = BERT, options = listOf(BERT_START, "Yes."))
                expectState(HandInTheSand.HAND)
                expectCarrying("handsand_sandyhand")
                relog()
                // 2: a beer for the Guard Captain in the Dragon Inn.
                give("beer")
                talk("handsand_guard_captain", at = CAPTAIN)
                expectState(HandInTheSand.BEER_HAND)
                expectCarrying("handsand_beerhand")
                expectNotCarrying("beer")
                relog()
                // 3: the bell outside the Wizards' Guild: Zavistic takes the hand.
                locOp("zogre_outdoor_bell", "Ring", near = BELL, radius = 2, expectDialogue = true)
                expectState(HandInTheSand.TOLD_WIZARD)
                expectNotCarrying("handsand_beerhand")
                relog()

                // Sandy the Slavedriver 1: Bert's rota.
                talk("handsand_bert", at = BERT)
                expectState(HandInTheSand.BERT_ROTA)
                expectCarrying("handsand_rota_bert")
                relog()
                // 2-3: Sandy's desk in Brimhaven.
                locOp("handsand_desk", "Search", near = DESK, radius = 2, expectDialogue = true)
                expectState(HandInTheSand.SANDY_ROTA)
                expectCarrying("handsand_rota_sandy")
                relog()
                // 4: pickpocket Sandy until the sand comes (a 1 in 2 roll; see the class doc).
                repeat(PICKPOCKET_ATTEMPTS) { npcOp("handsand_sandy", "Pickpocket", at = SANDY, expectDialogue = false) }
                expectCarrying("handsand_sand")
                relog()

                // Truth Serum 1: Bert swaps the rotas for the magic scroll.
                talk("handsand_bert", at = BERT)
                expectState(HandInTheSand.SCROLL)
                expectCarrying("handsand_scroll_magic")
                expectNotCarrying("handsand_rota_sandy")
                expectNotCarrying("handsand_rota_bert")
                relog()
                // 2: the bell: Zavistic swaps the scroll for the magical orb.
                locOp("zogre_outdoor_bell", "Ring", near = BELL, radius = 2, options = listOf(SANDY_PROBLEM))
                expectState(HandInTheSand.ORB)
                expectCarrying("handsand_orb_storage")
                expectNotCarrying("handsand_scroll_magic")
                relog()
                // 3: with a vial, Zavistic teleports you to Betty's shop in Port Sarim.
                give("vial_empty")
                locOp(
                    "zogre_outdoor_bell",
                    "Ring",
                    near = BELL,
                    radius = 2,
                    options = listOf(SANDY_PROBLEM, "Can you help me more?", "Yes, that would be great!"),
                )
                expectNear(BETTY_SHOP, radius = 1)
                expectVarbit("handsand_tele", 1)
                relog()
                // 4: Betty fills the vial.
                talk("betty", at = BETTY, options = listOf(HITS))
                expectVarbit("handsand_serum", 1)
                expectCarrying("handsand_bottle_water")
                expectNotCarrying("vial_empty")
                expectState(HandInTheSand.ORB)
                // 5-6: redberries, then white berries: pink dye; the dye on the lantern lens.
                give("redberries")
                give("white_berries")
                give("bullseye_lantern_lens")
                useOnHeld("redberries", "handsand_bottle_water", expectDialogue = true)
                expectCarrying("handsand_redberry_juice")
                useOnHeld("white_berries", "handsand_redberry_juice")
                expectCarrying("handsand_pink_dye")
                useOnHeld("handsand_pink_dye", "bullseye_lantern_lens", expectDialogue = true)
                expectCarrying("handsand_rose_lens")
                relog()
                // 7: Betty puts a vial on her counter.
                talk("betty", options = listOf(HITS))
                expectVarbit("handsand_counter_multi", 1)
                // 8: the lens on the counter: the truth serum.
                useOnLoc("handsand_rose_lens", "handsand_counter", near = COUNTER, radius = 2, expectDialogue = true)
                expectCarrying("handsand_truthserum")
                expectNotCarrying("handsand_rose_lens")
                expectVarbit("handsand_serum", 5)
                expectVarbit("handsand_counter_multi", 0)
                relog()
                // 9: Betty again with the sand.
                talk("betty", options = listOf(HITS))
                expectState(HandInTheSand.SERUM_DONE)
                expectNotCarrying("handsand_sand")
                relog()

                // Sandy Truth-Be-Told 1: distract Sandy (seeded: the roll succeeds), the serum in
                // his coffee.
                server("seed the distraction roll") { seedRolls?.invoke() ?: error("no seeded random") }
                talk("handsand_sandy", at = SANDY, options = listOf(HERRING))
                expectState(HandInTheSand.DISTRACTED)
                relog()
                useOnLoc("handsand_truthserum", "handsand_coffee", near = COFFEE, radius = 2, expectDialogue = true)
                expectState(HandInTheSand.POURED)
                expectNotCarrying("handsand_truthserum")
                relog()
                // 2: activate the orb, then every question.
                heldOp("handsand_orb_storage", "Activate", expectDialogue = true)
                expectState(HandInTheSand.ORB_ACTIVE)
                relog()
                talk("handsand_sandy", options = QUESTIONS)
                expectState(HandInTheSand.RECORDED)
                expectCarrying("handsand_orb_recording")
                expectNotCarrying("handsand_orb_storage")
                relog()

                // Drat-foiled again 1: the bell: the orb's recording.
                locOp("zogre_outdoor_bell", "Ring", near = BELL, radius = 2, options = listOf(SANDY_PROBLEM))
                expectState(HandInTheSand.TOLD_STORY)
                expectNotCarrying("handsand_orb_recording")
                relog()
                // 2: 5 earth runes and a bucket of sand: the cutscene.
                give("earthrune", 5)
                give("bucket_sand")
                locOp("zogre_outdoor_bell", "Ring", near = BELL, radius = 2, options = listOf(SANDY_PROBLEM))
                expectHeard("I've brought what you wanted")
                expectState(HandInTheSand.SANDPIT)
                expectNotCarrying("earthrune")
                expectNotCarrying("bucket_sand")
                relog()
                // 3: Mazion at the Entrana sandpit: the wizard's head.
                talk("handsand_naziom", at = MAZION)
                expectState(HandInTheSand.HEAD)
                expectCarrying("handsand_wizhead")
                relog()
                // 4: the bell: the head to Zavistic.
                locOp("zogre_outdoor_bell", "Ring", near = BELL, radius = 2, expectDialogue = true)
                expectComplete()
                expectNotCarrying("handsand_wizhead")
                relog()
                expectComplete()
            }
        ) {
            val scope = this
            seedRolls = { repeat(SEEDED_ROLLS) { scope.random.next = 0 } }
        }

    /** Bert won't hand over the hand below 17 Thieving and 49 Crafting; at both he does. */
    @Test
    fun GameTestState.`hand in the sand needs 17 thieving and 49 crafting`() =
        runPlaythrough(
            playthrough(HAND_IN_THE_SAND, HandInTheSand::class) {
                setLevel("thieving", 16)
                setLevel("crafting", 49)
                npcOp("handsand_bert", "Talk-to", at = BERT, expectDialogue = false)
                expectState(0)
                expectNotCarrying("handsand_sandyhand")
                setLevel("thieving", 17)
                setLevel("crafting", 48)
                npcOp("handsand_bert", "Talk-to", at = BERT, expectDialogue = false)
                expectState(0)
                setLevel("crafting", 49)
                talk("handsand_bert", options = listOf(BERT_START, "Yes."))
                expectState(HandInTheSand.HAND)
                expectCarrying("handsand_sandyhand")
            }
        )

    private companion object {
        /** Most of the test random's sequence capacity (128, GameTestScope.VariableGameRandom). */
        const val SEEDED_ROLLS = 120
        const val PICKPOCKET_ATTEMPTS = 12

        const val BERT_START = "Eww a hand, in the sand! Why haven't you told the authorities?"
        const val SANDY_PROBLEM = "I have a rather sandy problem that I'd like to palm off on you."
        const val HITS = "Talk to Betty about the Hand in the Sand."
        const val HERRING = "There's a herd of huge mutant herring about to drop from the sky!"
        val QUESTIONS =
            listOf(
                "Why is Bert's rota different from the original?",
                "Why doesn't Bert remember the change in his hours?",
                "What happened to the wizard?",
            )

        /** World spawns (handsand_bert / handsand_sandy are the multinpc bases). */
        val BERT = coords("0_39_48_55_28")
        val CAPTAIN = coords("0_39_48_56_8")
        val SANDY = coords("0_43_49_38_40")
        val MAZION = coords("0_44_52_1_15")
        val BETTY = coords("0_47_50_5_59")

        /** Real map locs: the Wizards' Guild bell, Sandy's desk and coffee, Betty's counter. */
        val BELL = CoordGrid(2598, 3085, 0)
        val DESK = CoordGrid(2788, 3174, 0)
        val COFFEE = CoordGrid(2789, 3176, 0)
        val COUNTER = CoordGrid(3013, 3258, 0)

        /** HandInTheSand's teleport tile (Zavistic's "Off you go then"). */
        val BETTY_SHOP = CoordGrid(3013, 3257, 0)
    }
}
