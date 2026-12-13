package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Animal Magnetism, one step per OSRS Wiki Quick guide step: Ava in Draynor Manor, Alice and
 * Malcolm's quarrel on the ghost farm, the old crone's amulet, Malcolm's undead chickens, the
 * Witch's selected iron hammered into a magnet in Rimmington mine, Turael's blessed axe, the undead
 * twigs, the research notes and the container.
 *
 * Npcs are the world's spawns: Ava, the Witch and Malcolm are the multinpc bases
 * (`anma_assistant_multi`, `anma_witch_multi`, `anma_ghost_farmer_multi`); the quest binds their
 * children.
 *
 * Not driven: the ecto-tokens (Ectofuntus; given) and facing north in the mine (not tracked). The
 * blessed-axe chop on the `nasty_tree` multinpc (a 1 in 3 roll) is driven with the roll pinned, and
 * the mithril axe's bounce (150 -> 160) is driven.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AnimalMagnetismPlaythroughTest {
    @Test
    fun GameTestState.`animal magnetism playthrough`() =
        runPlaythrough(
            playthrough(ANIMAL_MAGNETISM, AnimalMagnetism::class) {
                toMagnetMade()
                // Magnet 5: the magnet to Ava (50 Crafting xp; she wants undead twigs).
                talk(AVA)
                expectState(AnimalMagnetism.MAGNET_GIVEN)
                expectNotCarrying("anma_magnet")
                toComplete()
            }
        )

    /**
     * Interruption: closing Ava's magnet hand-in part-way keeps the magnet and the state; talking
     * again hands it in once.
     */
    @Test
    fun GameTestState.`animal magnetism close the magnet hand-in then talk again`() =
        runPlaythrough(
            playthrough(ANIMAL_MAGNETISM, AnimalMagnetism::class) {
                toMagnetMade()
                talkAndClose(AVA, closeAfter = 2)
                expectState(AnimalMagnetism.IRON_GIVEN)
                expectCarrying("anma_magnet")
                talk(AVA)
                expectState(AnimalMagnetism.MAGNET_GIVEN)
                expectNotCarrying("anma_magnet")
            }
        )

    /** 35 Woodcutting (not boostable): Ava turns you away at 34 and offers the quest at 35. */
    @Test
    fun GameTestState.`animal magnetism needs 35 woodcutting`() =
        runPlaythrough(
            playthrough(ANIMAL_MAGNETISM, AnimalMagnetism::class) {
                requirements()
                setLevel("woodcutting", 34)
                talk(AVA, at = AVA_SPAWN)
                expectState(0)
                setLevel("woodcutting", 35)
                talk(AVA, options = listOf("Yes."))
                expectState(AnimalMagnetism.STARTED)
            }
        )

    /** Without Priest in Peril (the other requirements met) Ava won't start it. */
    @Test
    fun GameTestState.`animal magnetism needs priest in peril`() =
        runPlaythrough(
            playthrough(ANIMAL_MAGNETISM, AnimalMagnetism::class) {
                completeOtherQuest(RESTLESS_GHOST)
                completeOtherQuest(ERNEST)
                levels()
                talk(AVA, at = AVA_SPAWN)
                expectState(0)
            }
        )

    /** Undead chickens 1-8 and Magnet 1-4: up to the magnet made in Rimmington mine. */
    private fun PlaythroughBuilder.toMagnetMade() {
        requirements()
        // Undead chickens 1: Ava in Draynor Manor's west wing.
        talk(AVA, at = AVA_SPAWN, options = listOf("Yes."))
        expectState(AnimalMagnetism.STARTED)
        // Undead chickens 2-3: Alice and Malcolm (ghostspeak amulet on), four times between them.
        // Alice's first talk only sends you to Malcolm (OSRS: Malcolm is 10 -> 20).
        give("amulet_of_ghostspeak")
        wear("amulet_of_ghostspeak")
        talk(ALICE, at = ALICE_SPAWN, options = listOf(QUEST))
        expectState(AnimalMagnetism.STARTED)
        talk(MALCOLM, at = MALCOLM_SPAWN)
        expectState(AnimalMagnetism.LOVE_ANSWER)
        talk(ALICE, options = listOf(QUEST))
        expectState(AnimalMagnetism.SAVINGS)
        talk(MALCOLM)
        expectState(AnimalMagnetism.SAVINGS_ANSWER)
        talk(ALICE, options = listOf(QUEST))
        expectState(AnimalMagnetism.BANKS)
        talk(MALCOLM)
        expectState(AnimalMagnetism.BANKS_ANSWER)
        talk(ALICE, options = listOf(QUEST))
        expectState(AnimalMagnetism.CRONE_ASKED)
        // Undead chickens 4-5: the old crone, east of the Slayer Tower. The first talk takes
        // Alice's hair (70 -> 73); the second ("Speaking to the old crone again") makes the amulet.
        talk("ahoy_crone", at = CRONE_SPAWN)
        expectState(AnimalMagnetism.CRONE_TALKED)
        expectNotCarrying("amulet_of_humanspeak")
        talk("ahoy_crone")
        expectState(AnimalMagnetism.AMULET_MADE)
        expectCarrying("amulet_of_humanspeak")
        // Undead chickens 6: the crone-made amulet to Malcolm.
        talk(MALCOLM, options = listOf("Okay, you need it more than I do, I suppose."))
        expectState(AnimalMagnetism.AMULET_GIVEN)
        expectNotCarrying("amulet_of_humanspeak")
        // Undead chickens 7: Malcolm again, then his chicken chase (80 -> 90 -> 100). Cut short
        // mid-chase (5 pages of "Speaking to Malcolm again", then the chase) it stays at 90 and
        // the next talk runs the chase again (QH 90: talk to Malcolm again).
        talkAndClose(MALCOLM, closeAfter = 7)
        expectState(AnimalMagnetism.CATCHING)
        talk(MALCOLM)
        expectState(AnimalMagnetism.CHICKENS)
        // Undead chickens 8 / Magnet 1: one undead chicken at a time (10 ecto-tokens each) to
        // Ava: the first 100 -> 110, the second 110 -> 120.
        give("ectotoken", 20)
        talk(
            MALCOLM,
            options = listOf("Could I buy those chickens now, then?", "Could I buy 1 chicken now?"),
        )
        expectCarrying("anma_chicken_sack_full", 1)
        expectCarrying("ectotoken", 10)
        talk(AVA)
        expectState(AnimalMagnetism.ONE_CHICKEN)
        expectNotCarrying("anma_chicken_sack_full")
        talk(
            MALCOLM,
            options = listOf("Could I buy those chickens now, then?", "Could I buy 1 chicken now?"),
        )
        expectCarrying("anma_chicken_sack_full", 1)
        expectNotCarrying("ectotoken")
        talk(AVA)
        expectState(AnimalMagnetism.BOTH_CHICKENS)
        expectNotCarrying("anma_chicken_sack_full")
        // Magnet 2-3: the Witch takes five iron bars for her selected iron.
        // The first Witch chat ("Helpful Witch", 120 -> 130) asks for the bars; the next one
        // trades them.
        give("iron_bar", 5)
        talk(WITCH, at = WITCH_SPAWN)
        expectState(AnimalMagnetism.MET_WITCH)
        expectCarrying("iron_bar", 5)
        talk(WITCH)
        expectState(AnimalMagnetism.IRON_GIVEN)
        expectNotCarrying("iron_bar")
        expectCarrying("anma_iron_bar")
        // Magnet 4: hammer on the selected iron in the centre of Rimmington mine.
        give("hammer")
        standAt(RIMMINGTON_MINE)
        useOnHeld("hammer", "anma_iron_bar")
        expectNotCarrying("anma_iron_bar")
        expectCarrying("anma_magnet")
    }

    /** Undead twigs 1-10: the blessed axe, the twigs, the notes and the container. */
    private fun PlaythroughBuilder.toComplete() {
        // Undead twigs 1-2: the mithril axe bounces off an undead tree (150 -> 160); Ava
        // points to Turael.
        give("mithril_axe")
        give("blessedstar")
        npcOp("nasty_tree", "Chop", at = UNDEAD_TREE, expectDialogue = false)
        expectState(AnimalMagnetism.TREE_TRIED)
        talk(AVA)
        expectState(AnimalMagnetism.TREE_TRIED)
        // Undead twigs 3-4: a mithril axe and a holy symbol on Turael (his Talk-to is the Slayer
        // module's): he explains (160 -> 170), then the blessed axe (170 -> 180).
        useOnNpc("mithril_axe", TURAEL, at = TURAEL_SPAWN)
        expectState(AnimalMagnetism.ASKED_TURAEL)
        expectCarrying("mithril_axe")
        useOnNpc("mithril_axe", TURAEL, options = listOf("I'd love one, thanks."))
        expectState(AnimalMagnetism.BLESSED_AXE)
        expectCarrying("anma_axe")
        expectNotCarrying("mithril_axe")
        expectNotCarrying("blessedstar")
        // Undead twigs 5: chop an undead tree with the blessed axe. The chop succeeds 1 time in 3
        // (random.of(1, 3) == 1): pinned to succeed.
        pinRandom(1)
        npcOp("nasty_tree", "Chop", at = UNDEAD_TREE, expectDialogue = false)
        expectCarrying("anma_wood")
        // Undead twigs 6-7: the twigs to Ava (180 -> 190); asked again, her garbled research
        // notes (190 -> 200).
        talk(AVA)
        expectState(AnimalMagnetism.TWIGS_GIVEN)
        expectNotCarrying("anma_wood")
        expectNotCarrying("anma_garb_notes")
        talk(AVA)
        expectState(AnimalMagnetism.NOTES_HANDED)
        expectCarrying("anma_garb_notes")
        // Translate: every orb off except the 2nd, 5th and 9th (200 -> 210).
        heldOp("anma_garb_notes", "Translate")
        for (orb in ORBS_OFF) ifButton("anma_rgb:anma_buton_${orb}_on")
        expectNotCarrying("anma_garb_notes")
        expectCarrying("anma_trans_notes")
        expectState(AnimalMagnetism.TRANSLATED)
        // Undead twigs 8: the notes to Ava; her pattern.
        talk(AVA)
        expectState(AnimalMagnetism.NOTES_GIVEN)
        expectNotCarrying("anma_trans_notes")
        expectCarrying("anma_pattern")
        // Undead twigs 9: pattern + polished buttons + hard leather.
        give("hard_leather")
        give("anma_p_buttons")
        useOnHeld("anma_pattern", "hard_leather")
        expectCarrying("anma_container")
        expectNotCarrying("anma_pattern")
        expectState(AnimalMagnetism.CONTAINER_MADE)
        // Undead twigs 10: the container to Ava (30 Ranged: the attractor).
        talk(AVA)
        expectComplete()
        expectNotCarrying("anma_container")
        expectCarrying("anma_30_reward")
    }

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(RESTLESS_GHOST)
        completeOtherQuest(ERNEST)
        completeOtherQuest(PRIEST_IN_PERIL)
        levels()
    }

    private fun PlaythroughBuilder.levels() {
        setLevel("slayer", 18)
        setLevel("crafting", 19)
        setLevel("ranged", 30)
        setLevel("woodcutting", 35)
    }

    private companion object {
        const val AVA = "anma_assistant_multi"
        const val ALICE = "farming_shopkeeper_4"
        const val MALCOLM = "anma_ghost_farmer_multi"
        const val WITCH = "anma_witch_multi"
        const val TURAEL = "slayer_master_1_tureal"
        const val QUEST = "I'm here about a quest."

        val AVA_SPAWN = coords("0_48_52_22_29")
        /** Wiki map 3101,3370: the manor's north-west room. */
        val WITCH_SPAWN = coords("0_48_52_29_42")
        val ALICE_SPAWN = coords("0_56_55_44_6")
        val MALCOLM_SPAWN = coords("0_56_55_45_8")
        val CRONE_SPAWN = coords("0_54_55_7_38")
        val TURAEL_SPAWN = coords("0_45_55_51_16")

        /** An undead tree (nasty_tree spawn) in front of Draynor Manor. */
        val UNDEAD_TREE = coords("0_48_52_36_15")

        /** The centre of Rimmington mine (Wiki quick guide map 2979,3240). */
        val RIMMINGTON_MINE = CoordGrid(2979, 3240, 0)

        /** The orbs (1-based, left to right) to turn off: all but the 2nd, 5th and 9th. */
        val ORBS_OFF = listOf(1, 3, 4, 6, 7, 8)
    }
}
