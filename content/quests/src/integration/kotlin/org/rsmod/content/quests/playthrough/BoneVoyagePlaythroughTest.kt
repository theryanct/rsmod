package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.teleportjewellery.TeleportJewelleryScript
import org.rsmod.content.quests.bonevoyage.BoneVoyage
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.bonevoyage.BoneVoyageSailingScript
import org.rsmod.content.quests.bonevoyage.BoneVoyageTesting
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.map.CoordGrid

/**
 * Bone Voyage, one step per OSRS Wiki quick guide step: the curator, the barge foreman, the Varrock
 * sawmill's proposal, the Woodcutting Guild's operator signs it, back to Varrock, the foreman, the
 * barge guard's Embark, the navigators, Jack Seagull, the potion of sealegs (the apothecary) and the
 * bone charm (the Odd Old Man), then the voyage: once aborted (state 35, try again with the lead
 * navigator) and once sailed to Fossil Island. The sail is steered from the server side (the sim's
 * heading, as the junior navigator calls it): the client's arrow is not under test. Afterwards the
 * Museum Camp rowboat and the guard's Quick-Travel.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BoneVoyagePlaythroughTest {
    /** The calm-wind switch is global: a red mid-voyage must not leave the next test becalmed. */
    @AfterEach
    fun resetWind() {
        BoneVoyageTesting.calmWind = false
    }

    @Test
    fun GameTestState.`bone voyage playthrough`() =
        runPlaythrough(
            playthrough(BONE_VOYAGE, BoneVoyage::class, BoneVoyageSailingScript::class) {
                var qpBefore = 0
                completeOtherQuest(DIG_SITE)
                setVarbit("vm_kudos", BoneVoyage.REQUIRED_KUDOS)
                setLevel("woodcutting", 60)

                standAt(CURATOR.translate(0, -1), teleport = true)
                talk("curator", at = CURATOR, options = listOf("Have you any interesting news?", "Yes."))
                expectState(BoneVoyage.FOREMAN)

                standAt(FOREMAN.translate(0, -1), teleport = true)
                talk("vm_canal_barge_foremen_talking", at = FOREMAN)
                expectState(BoneVoyage.SAWMILL)

                // The Varrock sawmill's proposal; the Woodcutting Guild's operator signs it.
                talk("poh_sawmill_opp", at = SAWMILL, from = SAWMILL_FROM, options = listOf(MUSEUM))
                expectState(BoneVoyage.PROPOSAL)
                expectCarrying("fossilquest_sawmill_proposal")
                standAt(GUILD_SAWMILL.translate(0, -1), teleport = true)
                talk("poh_sawmill_opp", at = GUILD_SAWMILL, options = listOf(MUSEUM))
                expectState(BoneVoyage.AGREEMENT)
                expectCarrying("fossilquest_sawmill_agreement")
                expectNotCarrying("fossilquest_sawmill_proposal")
                talk("poh_sawmill_opp", at = SAWMILL, from = SAWMILL_FROM, options = listOf(MUSEUM))
                expectState(BoneVoyage.REINFORCED)
                expectNotCarrying("fossilquest_sawmill_agreement")

                standAt(FOREMAN.translate(0, -1), teleport = true)
                talk("vm_canal_barge_foremen_talking", at = FOREMAN)
                expectState(BoneVoyage.BARGE)

                // Aboard: the guard's Embark, the navigators, then Jack Seagull at the Rusty Anchor.
                standAt(GUARD.translate(0, -1), teleport = true)
                npcOp("fossilquest_barge_guard_port", "Embark", at = GUARD, expectDialogue = false)
                expectNear(BoneVoyage.BARGE_DECK, radius = 1)
                talk("fossilquest_lead_navigator", at = LEAD, options = listOf("Yep, that would be me.", "I'm aware, no need to tell me about them."))
                expectState(BoneVoyage.JACK)
                npcOp("fossilquest_barge_guard_barge", "Disembark", at = BARGE_GUARD, expectDialogue = false)
                expectNear(BoneVoyage.DIGSITE_QUAY, radius = 1)

                // Asked of Longbow Ben, it carries on as Jack Seagull's answer (Wiki transcript).
                talk("sarim_pub_drinker_2", at = BEN, options = listOf("Ever made any cursed voyages?"))
                expectHeard("Aye! I've sailed many a treacherous journey in my time!")
                expectState(BoneVoyage.NAVIGATORS)
                standAt(BoneVoyage.BARGE_DECK, teleport = true)
                talk("fossilquest_lead_navigator", at = LEAD)
                expectState(BoneVoyage.ITEMS)

                // The potion of sealegs and the bone charm.
                standAt(APOTHECARY.translate(0, -1), teleport = true)
                talk("apothecary", at = APOTHECARY, options = listOf("Talk about something else.", "Talk about Bone Voyage."))
                expectVarbit("fossilquest_potion", BoneVoyage.POTION_ASKED)
                give("vodka", 2)
                give("marrentillvial")
                talk("apothecary", at = APOTHECARY, options = listOf("Talk about something else.", "Talk about Bone Voyage."))
                expectVarbit("fossilquest_potion", BoneVoyage.POTION_MADE)
                expectCarrying("fossilquest_potion")
                expectNotCarrying("vodka")
                standAt(OLD_MAN.translate(0, -1), teleport = true)
                talk("rag_odd_old_man", at = OLD_MAN, options = speakAbout("Bone Voyage") + listOf("Talk about lucky charms.", "I'm making a cursed voyage."))
                expectVarbit("fossilquest_lucky_charm", BoneVoyage.CHARM_GOT)
                expectCarrying("fossilquest_bone_charm")

                standAt(BoneVoyage.BARGE_DECK, teleport = true)
                talk("fossilquest_jr_navigator", at = JUNIOR)
                expectVarbit("fossilquest_lucky_charm", BoneVoyage.CHARM_GIVEN)
                // The voyage is a sailing minigame a logout ends (as in OSRS): no auto-relog inside.
                timedRun(SAILING) {
                    talk("fossilquest_lead_navigator", at = LEAD, options = listOf("I'm ready, let's go."))
                    expectState(BoneVoyage.READY)
                    expectVarbit("fossilquest_potion", BoneVoyage.POTION_GIVEN)
                    // The crew drink it as the voyage starts (Wiki), not at the hand-over.
                    expectNotCarrying("fossilquest_potion")
                    // The controls (no server{} step while they're open: it closes them). The sails
                    // down a notch, then Abort (state 35, back on the deck).
                    ifButton("fossilquest_sailing:throttle_decrease")
                    ifButton("fossilquest_sailing:abort_button")
                    idle(2)
                }
                expectState(BoneVoyage.FAILED)
                expectNear(BoneVoyage.BARGE_DECK, radius = 1)

                // Again, in a calm (test switch: no random wind), steered with the helm's buttons by the
                // junior navigator's calls: left a notch drifts the barge to port, he calls it, two
                // notches right bring her back, one left centres the rudder, then on to Fossil Island.
                server("calm wind; quest points before") {
                    BoneVoyageTesting.calmWind = true
                    it.syncQuestPoints() // the setup's Dig Site counts too; completion recomputes
                    qpBefore = it.questPoints
                }
                timedRun(SAILING) {
                    talk("fossilquest_lead_navigator", at = LEAD, options = listOf("I'm ready, let's go."))
                    ifButton("fossilquest_sailing:direction_left")
                    idle(OFF_COURSE_TICKS)
                    expectMessage("Junior Navigator: We're drifting to port, steer right!")
                    ifButton("fossilquest_sailing:direction_right")
                    ifButton("fossilquest_sailing:direction_right")
                    idle(OFF_COURSE_TICKS)
                    ifButton("fossilquest_sailing:direction_left")
                    idle(HELM_TICKS)
                }
                expectComplete()
                // The arrival opens the Junior Navigator's "Finishing up" (three lines, BoneVoyage.arrive): read to its
                // end here. Left open, the next steps' clicks met it stale (strict run 52144704428 step 81: a continue
                // with no dialogue waiting, UNHANDLED_RESUME at the rowboat).
                repeat(FINISHING_UP_LINES) { pauseButton("chat_left:continue", -1) }
                server("rewards: 1 quest point; wind back") {
                    BoneVoyageTesting.calmWind = false
                    assertEquals(1, it.questPoints - qpBefore)
                }
                expectCarrying("fossil_note_book")
                expectNear(BoneVoyage.ISLAND_LANDING, radius = 1)

                // After the quest: the Museum Camp rowboat back, the guard's Quick-Travel out.
                standAt(ROWBOAT.translate(1, 0), teleport = true)
                locOp(
                    "fossil_rowboat_camp",
                    "Travel",
                    near = ROWBOAT,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("The Digsite"),
                )
                expectNear(BoneVoyage.DIGSITE_QUAY, radius = 1)
                standAt(GUARD.translate(0, -1), teleport = true)
                npcOp("fossilquest_barge_guard_port", "Quick-Travel", at = GUARD, expectDialogue = false)
                expectNear(BoneVoyage.ISLAND_LANDING, radius = 1)
            }
        )

    /** The barge crew: Talk-to is on their visible forms (the multinpc bases have no ops). */
    @Test
    fun GameTestState.`bone voyage barge crew john and david talk`() =
        runPlaythrough(
            playthrough(BONE_VOYAGE, BoneVoyage::class) {
                talk("fossilquest_john", at = JOHN)
                expectHeard("the lead navigator should be able to answer any questions")
                talk("fossilquest_david", at = DAVID)
                expectHeard("You should talk to the lead navigator.")
            }
        )

    /** Wiki (Digsite pendant): its Fossil Island teleport is locked until Bone Voyage is done. */
    @Test
    fun GameTestState.`digsite pendant fossil island teleport needs bone voyage`() =
        runPlaythrough(
            playthrough(BONE_VOYAGE, BoneVoyage::class, TeleportJewelleryScript::class) {
                give("necklace_of_digsite_5")
                heldSubOp("necklace_of_digsite_5", "Rub", "Fossil Island")
                expectMessage("You need to complete Bone Voyage to teleport to Fossil Island.")
                expectCarrying("necklace_of_digsite_5")
                forceState(BoneVoyage.COMPLETE)
                heldSubOp("necklace_of_digsite_5", "Rub", "Fossil Island")
                expectCarrying("necklace_of_digsite_4")
                expectNear(CoordGrid(3763, 3869, 1), radius = 3)
            }
        )

    private companion object {
        const val MUSEUM = "I'm here on behalf of the museum archaeological team."
        /** Ticks for the steered voyage (the sim needs ~50 on course at full sail). */
        const val HELM_TICKS = 160
        const val SAILING = "Bone Voyage sailing minigame"
        /** Ticks for one rudder notch to swing the heading past on-course (2 a tick, 15). */
        const val OFF_COURSE_TICKS = 10

        val CURATOR = coords("0_50_53_56_56")
        /** World spawn (npcs_members_infobox). */
        val FOREMAN = coords("0_52_53_35_52")
        val SAWMILL = coords("0_51_54_38_36")
        val SAWMILL_FROM = CoordGrid(3302, 3491, 0)
        /** Quests npcs.toml: the Woodcutting Guild's sawmill operator. */
        val GUILD_SAWMILL = CoordGrid(1623, 3500, 0) // construction's spawn (Wiki map)
        val GUARD = CoordGrid(3362, 3446, 0)
        val BARGE_GUARD = CoordGrid(3362, 3452, 1)
        val LEAD = CoordGrid(3365, 3453, 1)
        val JOHN = CoordGrid(3358, 3452, 1) // quests npcs.toml
        val DAVID = CoordGrid(3357, 3454, 1) // quests npcs.toml
        val JUNIOR = CoordGrid(3360, 3453, 1)
        /** World spawn: Jack Seagull in the Rusty Anchor. */
        val JACK = coords("0_47_50_41_56")
        val BEN = coords("0_47_50_39_58")
        val APOTHECARY = coords("0_49_53_59_12")
        val OLD_MAN = coords("0_52_54_32_48")
        /** Cache map: fossil_rowboat_camp. */
        val ROWBOAT = CoordGrid(3723, 3805, 0)
        /** bone_voyage.dialogue "Finishing up": the Junior Navigator's three lines. */
        const val FINISHING_UP_LINES = 3
    }
}
