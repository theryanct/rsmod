package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye.Companion.TEMPLE_OF_THE_EYE
import org.rsmod.map.CoordGrid

/**
 * Temple of the Eye, one step per OSRS Wiki Quick guide step: Wizard Persten in Al Kharid, the
 * Mage of Zamorak (Varrock, `rcu_zammy_mage1_edge` base) and the Tea Seller, the Dark Mage and the
 * six runic energies in the Abyss, Sedridor, Traiborn and his apprentices, the basement portal.
 * The Guardians of the Rift tutorial is played as dialogue by the quest (ui owns the minigame), so
 * entering the portal completes it.
 *
 * Npcs are the world spawns (multinpc parents: `tote_persten_*_parent`, `tote_*_wizard_tower_parent`,
 * `head_wizard`). Requirements: 10 Runecraft and Enter the Abyss.
 *
 * Not driven: Traiborn's "Enter amount:" count dialog (the riddle's answer, 11): the runner can't
 * answer count inputs, so the riddle is skipped with forceState(RIDDLE).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleOfTheEyePlaythroughTest {
    @Test
    fun GameTestState.`temple of the eye playthrough`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                requirements()
                toIncantation()
                toPortal()
                // Quick guide (Guardians of the Rift): through the portal; the tutorial plays
                // as dialogue and Sedridor sends you home with the reward.
                locOp("tote_portal_to_gotr_child", "Enter", near = BASEMENT, radius = 12)
                expectComplete()
                expectCarrying("rcu_pouch_medium")
            }
        )

    /** Requirement: at 9 Runecraft Persten turns you away (start box, state 0, no amulet). */
    @Test
    fun GameTestState.`temple of the eye needs 10 runecraft`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                setLevel("runecrafting", 9)
                completeOtherQuest(ENTER_THE_ABYSS)
                talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = listOf(WIZARD_IN_AL_KHARID))
                expectState(0)
                expectNotCarrying("tote_amulet")
            }
        )

    /** Requirement: at 10 Runecraft but without Enter the Abyss she turns you away too. */
    @Test
    fun GameTestState.`temple of the eye needs enter the abyss`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                setLevel("runecrafting", 10)
                talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = listOf(WIZARD_IN_AL_KHARID))
                expectState(0)
                expectNotCarrying("tote_amulet")
            }
        )

    /** Requirement met exactly (10 Runecraft + Enter the Abyss): the quest starts. */
    @Test
    fun GameTestState.`temple of the eye starts at 10 runecraft`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                requirements()
                talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = START)
                expectState(TempleOfTheEye.AMULET)
                expectCarrying("tote_amulet")
            }
        )

    /**
     * Interruption at the tea hand-in: closing at "The Mage of Zamorak takes the strong cup of
     * tea..." leaves the stage at 20 (no Abyss teleport); the Tea Seller makes another cup and the
     * hand-in runs again.
     *
     * Note (quest code): TempleOfTheEye.talkMage deletes the tea before the dialogue and sets 40
     * after it, so a close at that box loses the tea; recoverable via the Tea Seller (state 20).
     */
    @Test
    fun GameTestState.`temple of the eye close at the tea hand-in`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                requirements()
                toTea()
                useOnNpc("tote_cup_of_tea_strong", MAGE, options = listOf(HELP_NOW), closeAt = CloseAt.Box)
                expectState(TempleOfTheEye.SHOWN)
                talk("tea_seller", options = listOf(STRONG_TEA))
                expectCarrying("tote_cup_of_tea_strong")
                useOnNpc("tote_cup_of_tea_strong", MAGE, options = listOf(HELP_NOW, "Yes."))
                expectState(TempleOfTheEye.ABYSS)
            }
        )

    /*
     * BUG (TempleOfTheEye.talkSedridor): the box hook "You give the incantation to Sedridor."
     * deletes the incantation, but the stage (70) is only set after the whole section. Closing at
     * that box keeps 62 with no incantation, and nobody gives another at 62 (Persten Al Kharid
     * wants <= 60, the Dark Mage 40-60): soft-lock. OSRS: the hand-in and the stage go together.
     * Fix: setState(SEDRIDOR) in the box hook (or delete the scroll after the section).
     */
    @Disabled("Sedridor's incantation hand-in: closing at the box loses the scroll, stage stays 62")
    @Test
    fun GameTestState.`temple of the eye close at the incantation hand-in`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                requirements()
                toIncantation()
                useOnNpc(
                    "tote_incantation",
                    "head_wizard",
                    at = SEDRIDOR,
                    options = listOf(HELP_INCANTATION),
                    closeAt = CloseAt.Box,
                )
                // Correct: the scroll is still held at 62, and handing it in again works.
                expectState(TempleOfTheEye.TOWER)
                expectCarrying("tote_incantation")
                useOnNpc("tote_incantation", "head_wizard", options = listOf(HELP_INCANTATION, "Okay, thanks."))
                expectState(TempleOfTheEye.SEDRIDOR)
            }
        )

    private fun PlaythroughBuilder.requirements() {
        setLevel("runecrafting", 10)
        completeOtherQuest(ENTER_THE_ABYSS)
    }

    /** Quick guide (An Eye for a Favour) 1-3: Persten's amulet, the Mage, the Tea Seller. */
    private fun PlaythroughBuilder.toTea() {
        talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = START)
        expectState(TempleOfTheEye.AMULET)
        expectCarrying("tote_amulet")
        // The amulet on the Mage of Zamorak in Varrock's Chaos Temple.
        useOnNpc(
            "tote_amulet",
            MAGE,
            at = VARROCK_MAGE,
            options = listOf("I need your help with an amulet.", "I'll be back soon."),
        )
        expectState(TempleOfTheEye.SHOWN)
        talk("tea_seller", at = TEA_SELLER, options = listOf(STRONG_TEA))
        expectCarrying("tote_cup_of_tea_strong")
        give("bucket_water")
    }

    /** Quick guide (An Eye for a Favour) 4-7: the teleport, the Dark Mage, the energies. */
    private fun PlaythroughBuilder.toIncantation() {
        toTea()
        useOnNpc("tote_cup_of_tea_strong", MAGE, options = listOf(HELP_NOW, "Yes."))
        expectState(TempleOfTheEye.ABYSS)
        expectNotCarrying("tote_cup_of_tea_strong")
        expectNear(ABYSS_ARRIVAL, 3)
        // The amulet on the Dark Mage (with the bucket of water): the runic energies appear.
        useOnNpc(
            "tote_amulet",
            "rcu_zammy_mage2",
            at = DARK_MAGE,
            options = listOf("I need your help with an amulet."),
        )
        expectState(TempleOfTheEye.ENERGIES)
        expectNotCarrying("bucket_water")
        expectCarrying("bucket_empty")
        // Touch each energy until all are white (OSRS: a random order per player, resetting on
        // a wrong touch; the quest accepts any order).
        for (energy in ENERGIES) {
            locOp("tote_abyssal_energy_${energy}_vis", "Touch", near = DARK_MAGE, radius = 12)
            expectVarbit("tote_abyssal_energy_$energy", 2)
        }
        talk("rcu_zammy_mage2")
        expectState(TempleOfTheEye.INCANTATION)
        expectCarrying("tote_incantation")
        // Quick guide (Help from Some Wizards) 1: Persten's one-time teleport to the tower.
        // (TempleOfTheEye.talkPersten INCANTATION: the amulet is never taken back, see report.)
        talk("tote_persten_alkharid_parent", options = listOf("Yes."))
        expectState(TempleOfTheEye.TOWER)
        expectNear(BASEMENT, 3)
    }

    /** Quick guide (Help from Some Wizards) 2-6: Sedridor, Traiborn's riddle, the gate. */
    private fun PlaythroughBuilder.toPortal() {
        useOnNpc(
            "tote_incantation",
            "head_wizard",
            at = SEDRIDOR,
            options = listOf(HELP_INCANTATION, "Okay, thanks."),
        )
        expectState(TempleOfTheEye.SEDRIDOR)
        expectNotCarrying("tote_incantation")
        talk("traiborn", at = TRAIBORN, options = listOf("I need your apprentices to help with an incantation."))
        expectVarbit("tote_pre_story", 1)
        // The three apprentices' riddles, any order.
        talk("tote_felix_wizard_tower_parent", at = FELIX)
        expectVarbit("tote_spoken_to_felix", 1)
        talk("tote_tamara_wizard_tower_parent", at = TAMARA)
        expectVarbit("tote_spoken_to_tamara", 1)
        talk("tote_cordelia_wizard_tower_parent", at = CORDELIA)
        expectVarbit("tote_spoken_to_cordelia", 1)
        // TODO(runner): Traiborn opens an "Enter amount:" count dialog (answer 11) that the runner
        // can't answer; skip the riddle by setting its stage.
        forceState(TempleOfTheEye.RIDDLE)
        // Sedridor (or Persten) in the basement: the incantation cutscene opens the portal.
        talk("head_wizard", options = listOf("Let's do it."))
        expectState(TempleOfTheEye.PORTAL)
    }

    private companion object {
        const val MAGE = "rcu_zammy_mage1_edge"
        const val WIZARD_IN_AL_KHARID = "What's a wizard doing in Al Kharid?"
        val START = listOf(WIZARD_IN_AL_KHARID, "Yes.")
        const val STRONG_TEA = "Could I have a strong cup of tea?"
        const val HELP_NOW = "Could you help me with that amulet now?"
        const val HELP_INCANTATION = "I need your help with an incantation."

        val PERSTEN_AK = coords("0_51_50_20_31")
        val VARROCK_MAGE = coords("0_50_52_59_58")
        val TEA_SELLER = coords("0_51_53_6_21")
        val DARK_MAGE = coords("0_47_75_31_34")
        val SEDRIDOR = coords("0_48_149_31_35")
        val TRAIBORN = coords("1_48_49_40_21")
        val CORDELIA = coords("1_48_49_40_27")
        /** Felix and Tamara share a spawn tile (Wiki map 3109,3160 plane 2); Tamara one east. */
        val FELIX = coords("2_48_49_37_24")
        val TAMARA = CoordGrid(3110, 3160, 2)
        /** The quest's Abyss arrival (beside the Dark Mage) and the tower basement. */
        val ABYSS_ARRIVAL = CoordGrid(3039, 4836, 0)
        val BASEMENT = CoordGrid(3104, 9572, 0)
        val ENERGIES = listOf("earth", "cosmic", "death", "nature", "law", "fire")
    }
}
