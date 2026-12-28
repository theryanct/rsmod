package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye.Companion.TEMPLE_OF_THE_EYE
import org.rsmod.map.CoordGrid

/**
 * Temple of the Eye, one step per OSRS Wiki Quick guide step: Wizard Persten in Al Kharid, the
 * Mage of Zamorak (Varrock, `rcu_zammy_mage1_edge` base) and the Tea Seller, the Dark Mage and the
 * six runic energies in the Abyss, Sedridor, Traiborn and his apprentices, the basement portal.
 * The Guardians of the Rift tutorial is played as dialogue by the quest (ui owns the minigame), so
 * entering the portal and reading the sequence to its end completes it.
 *
 * Npcs are the world spawns (multinpc parents: `tote_persten_*_parent`, `tote_*_wizard_tower_parent`,
 * `head_wizard`). Requirements: 10 Runecraft and Enter the Abyss.
 *
 * Traiborn's "Enter amount:" count dialog (the riddle's answer, 11) is answered with a `#11`
 * option (the runner's count-dialog support).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleOfTheEyePlaythroughTest {
    @Test
    fun GameTestState.`temple of the eye playthrough`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                requirements()
                toIncantation()
                toPortal()
                // Quick guide (Guardians of the Rift): through the portal; the tutorial plays
                // as dialogue and Sedridor sends you home with the reward.
                // A chat closed mid-sequence leaves the player in the temple (state 100): the way back is the
                // temple exit (GuardiansOfTheRift leaveTemple: a teleport to the basement), then the portal again.
                redoFirst { standAt(BASEMENT, teleport = true) }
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
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                setLevel("runecrafting", 9)
                completeOtherQuest(ENTER_THE_ABYSS)
                completeOtherQuest(RUNE_MYSTERIES)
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
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                setLevel("runecrafting", 10)
                completeOtherQuest(RUNE_MYSTERIES)
                talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = listOf(WIZARD_IN_AL_KHARID))
                expectState(0)
                expectNotCarrying("tote_amulet")
            }
        )

    /** Requirement (B2-25): 10 Runecraft + Enter the Abyss, no Rune Mysteries: "Yes." is hidden, so the lone "No." runs (the real refusal). */
    @Test
    fun GameTestState.`temple of the eye needs rune mysteries`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                setLevel("runecrafting", 10)
                completeOtherQuest(ENTER_THE_ABYSS)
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
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                requirements()
                talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = START)
                expectState(TempleOfTheEye.AMULET)
                expectCarrying("tote_amulet")
            }
        )

    /**
     * Interruption at the tea hand-in: closing at "The Mage of Zamorak takes the strong cup of
     * tea..." keeps the hand-in (the tea is gone, the stage is 40, commitOnClose) without the
     * teleport; the Mage offers the one-time Abyss teleport again.
     */
    @Test
    fun GameTestState.`temple of the eye close at the tea hand-in`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                requirements()
                toTea()
                useOnNpc("tote_cup_of_tea_strong", MAGE, options = listOf(HELP_NOW), closeAt = CloseAt.Box)
                expectState(TempleOfTheEye.ABYSS)
                expectNotCarrying("tote_cup_of_tea_strong")
                // His Talk-to is Enter the Abyss's (not loaded here); the amulet use runs the same chat.
                useOnNpc("tote_amulet", MAGE, options = listOf(HELP_NOW, "Yes."))
                expectState(TempleOfTheEye.ABYSS)
                expectNear(ABYSS_ARRIVAL, 3)
            }
        )

    /**
     * Interruption: closing at "You give the incantation to Sedridor." saves the hand-in with the
     * stage (the scroll is gone and Sedridor has it).
     */
    @Test
    fun GameTestState.`temple of the eye close at the incantation hand-in`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                requirements()
                toIncantation()
                useOnNpc(
                    "tote_incantation",
                    "head_wizard",
                    at = SEDRIDOR,
                    options = listOf(HELP_INCANTATION),
                    closeAt = CloseAt.Box,
                )
                expectState(TempleOfTheEye.SEDRIDOR)
                expectNotCarrying("tote_incantation")
            }
        )

    /**
     * Interruption in the portal sequence (rsmod-backlog#1191, Ryan 2026-12-14): a chat closed
     * part-way neither completes the quest nor gives its rewards; the portal plays it again (the
     * replay to completion is the closed-chat sweep's run of the playthrough above).
     */
    @Test
    fun GameTestState.`temple of the eye close in the portal sequence does not complete it`() =
        runPlaythrough(
            playthrough(TEMPLE_OF_THE_EYE, TempleOfTheEye::class) {
                strictTeleportArea(3008..3071, 4800..4863, "Temple of the Eye / the Abyss: quest teleports in and out")
                requirements()
                toIncantation()
                toPortal()
                // The sweep's way back after its own close, as in the full playthrough.
                redoFirst { standAt(BASEMENT, teleport = true) }
                locOp(
                    "tote_portal_to_gotr_child",
                    "Enter",
                    near = BASEMENT,
                    radius = 12,
                    closeAt = CloseAt.AfterPages(20),
                )
                expectState(TempleOfTheEye.PORTAL)
                expectNotCarrying("rcu_pouch_medium")
            }
        )

    private fun PlaythroughBuilder.requirements() {
        setLevel("runecrafting", 10)
        completeOtherQuest(ENTER_THE_ABYSS)
        completeOtherQuest(RUNE_MYSTERIES)
    }

    /** Quick guide (An Eye for a Favour) 1-3: Persten's amulet, the Mage, the Tea Seller. */
    private fun PlaythroughBuilder.toTea() {
        // Before the quest no quest wants him: the Tea Seller's ordinary talk (Wiki standard dialogue).
        talk("tea_seller", at = TEA_SELLER, options = listOf("No thanks."))
        expectState(0)
        talk("tote_persten_alkharid_parent", at = PERSTEN_AK, options = START)
        expectState(TempleOfTheEye.AMULET)
        expectCarrying("tote_amulet")
        // The amulet on the Mage of Zamorak in Varrock's Chaos Temple.
        // rsmod-backlog#1556: looking around tells nothing (stays 10); the chat closed a few pages after his
        // request for the tea still saves 15, so the Tea Seller has the strong tea.
        useOnNpc("tote_amulet", MAGE, at = VARROCK_MAGE, options = listOf("Nothing. I'm just looking around."))
        expectState(TempleOfTheEye.AMULET)
        useOnNpc(
            "tote_amulet",
            MAGE,
            at = VARROCK_MAGE,
            options = listOf("I need your help with an amulet."),
            closeAt = CloseAt.AfterPages(20),
        )
        expectState(TempleOfTheEye.SHOWN)
        talk("tea_seller", at = TEA_SELLER, options = listOf(STRONG_TEA))
        expectCarrying("tote_cup_of_tea_strong")
        give("bucket_water")
    }

    /** Quick guide (An Eye for a Favour) 4-7: the teleport, the Dark Mage, the energies. */
    private fun PlaythroughBuilder.toIncantation() {
        toTea()
        useOnNpc("tote_cup_of_tea_strong", MAGE, options = listOf(HELP_NOW, "Yes."), resumeObj = "tote_amulet")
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
        expectState(TempleOfTheEye.ENERGIES_DONE)
        talk("rcu_zammy_mage2")
        expectState(TempleOfTheEye.INCANTATION)
        expectCarrying("tote_incantation")
        // Quick guide (Help from Some Wizards) 1: Persten's one-time teleport to the tower.
        // (TempleOfTheEye.talkPersten INCANTATION: the amulet is never taken back, see report.)
        talk("tote_persten_alkharid_parent", options = listOf("Yes."))
        expectState(TempleOfTheEye.TOWER)
        // A chat closed before the teleport leaves the player in Al Kharid at TOWER: the way to the
        // Wizards' Tower is then a walk (the next step's Sedridor is at the tower).
        expectNear(BASEMENT, 3, plainOnly = true)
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
        expectState(TempleOfTheEye.MET_TRAIBORN)
        // The three apprentices' riddles, any order.
        talk("tote_felix_wizard_tower_parent", at = FELIX)
        expectVarbit("tote_spoken_to_felix", 1)
        talk("tote_tamara_wizard_tower_parent", at = TAMARA)
        expectVarbit("tote_spoken_to_tamara", 1)
        talk("tote_cordelia_wizard_tower_parent", at = CORDELIA)
        expectVarbit("tote_spoken_to_cordelia", 1)
        expectState(TempleOfTheEye.RIDDLES_SEEN)
        // Traiborn's riddle: his menu, then an "Enter amount:" count dialog answered 11.
        talk("traiborn", at = TRAIBORN, options = listOf("I think I know what a thingummywut is!", "#11"))
        expectState(TempleOfTheEye.RIDDLE)
        // Sedridor (or Persten) in the basement: "Not yet." first (state 90, the incantation is
        // ready), then the incantation cutscene opens the portal.
        talk("head_wizard", options = listOf("Not yet."))
        expectState(TempleOfTheEye.READY)
        expectJournal("Speak to Archmage Sedridor or Wizard Persten in the basement.")
        talk("head_wizard", options = listOf("Let's do it."))
        expectState(TempleOfTheEye.PORTAL)
    }

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, TEMPLE_OF_THE_EYE.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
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
