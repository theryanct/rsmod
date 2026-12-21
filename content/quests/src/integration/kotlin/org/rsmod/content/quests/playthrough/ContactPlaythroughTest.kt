package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.contact.Contact
import org.rsmod.content.quests.contact.ContactFightLog
import org.rsmod.content.quests.contact.Contact.Companion.CONTACT
import org.rsmod.content.quests.contact.ContactDungeon
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.princeali.PrinceAliRescue
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.map.CoordGrid

/**
 * Contact!, one block per OSRS Wiki Quick guide step: the High Priest (cut scene 1, "from below"),
 * Jex, the temple ladder and the cellar trapdoor, the chasm ladder (QH 2116,4365,2: the maze walk
 * itself is skipped with `from`), Kaleef's body and parchment, Maisa (Draynor Village, Leela),
 * Osman in Al Kharid and outside Sophanem, the Giant Scarab, Osman in the chasm, the keris and the
 * High Priest's rewards (7,000 Thieving xp, the combat lamp).
 *
 * Stages (Contact.Companion): 10 started, 20 cut scene, 30 to Jex, 40 investigating, 50 parchment,
 * 60 Maisa agreed, 70 Osman persuaded, 80 Osman inside, 90 the fight, 110 scarab dead, 120 report.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ContactPlaythroughTest {
    @Test
    fun GameTestState.`contact playthrough`() =
        runPlaythrough(
            playthrough(CONTACT, Contact::class, ContactDungeon::class, PrinceAliRescue::class, IcthlarinsLittleHelper::class) {
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                completeOtherQuest(PRINCE_ALI_RESCUE)
                sturdy()
                // Quick guide: the High Priest; cut scene 1; "Is there any way into Menaphos from below?".
                talk("ics_little_hipriest_town", at = HIGH_PRIEST, options = listOf("Yes.", FROM_BELOW))
                expectState(Contact.TO_JEX)
                // Quick guide: Jex (his directions end on "I'd better get down there.", a line, not an option).
                talk("contact_jex_nospots", at = JEX)
                expectState(Contact.INVESTIGATE)
                expectVarbit("contact_people_vis", 1)
                // Quick guide: the ladder in the building, then the trapdoor.
                locOp("contact_temple_trapdoor_open", "Climb-down", near = TEMPLE_TRAPDOOR)
                expectNear(CELLAR, radius = 4)
                locOp("contact_ladder_barricaded", "Climb-down", near = CELLAR, expectDialogue = true)
                expectNear(DUNGEON, radius = 4)
                expectVarbit("contact_been_downstairs", 1)
                // The right ladder down to Kaleef's chasm (the maze walk skipped).
                locOp("contact_ug_boss_ladder", "Climb-down", near = CHASM_LADDER, from = CHASM_LADDER.translateZ(1))
                expectNear(CHASM, radius = 4)
                // Quick guide: search Kaleef's body, read the parchment.
                locOp("contact_dead_body_kaleef_vis", "Search", near = KALEEF, radius = 4)
                expectCarrying("contact_kaleef_scroll")
                heldOp("contact_kaleef_scroll", "Read", expectDialogue = true)
                expectState(Contact.PARCHMENT_READ)
                // Quick guide: Maisa, "Draynor Village", "Leela".
                // Across the chasm (Wiki: "at the other end of a gaping chasm"), from its edge on Kaleef's side.
                talk("contact_maisa_multi", at = MAISA, from = MAISA_ACROSS, options = listOf("Draynor Village.", "Leela."))
                expectState(Contact.MAISA_AGREED)
                // Quick guide: Osman in front of the Al Kharid palace (with Maisa's word he goes
                // straight to the persuasion menu).
                talk("osman", at = OSMAN, options = listOf(WEDGE))
                expectState(Contact.OSMAN_PERSUADED)
                // Wiki requirements: "A Shantay pass (entry to the Kharidian Desert)" (strict 50812373776 stopped at the gate).
                give("shantay_pass")
                // Quick guide: Osman outside the gates; cut scene 2.
                talk("contact_osman_desert_multi", at = OSMAN_DESERT)
                expectState(Contact.OSMAN_INSIDE)
                // Quick guide: back down to the chasm; cut scene 3 and the Giant Scarab. The way in again, as the first time:
                // the temple trapdoor and the barricaded ladder (quest-code transports a strict walk can't plan through, #1306;
                // strict 50813225913 stopped here).
                locOp("contact_temple_trapdoor_open", "Climb-down", near = TEMPLE_TRAPDOOR)
                expectNear(CELLAR, radius = 4)
                locOp("contact_ladder_barricaded", "Climb-down", near = CELLAR)
                expectNear(DUNGEON, radius = 4)
                locOp("contact_ug_boss_ladder", "Climb-down", near = CHASM_LADDER, from = CHASM_LADDER.translateZ(1), expectDialogue = true)
                expectState(Contact.FIGHT)
                killSpawned("contact_scarab_boss", near = BOSS, radius = 12)
                expectState(Contact.SCARAB_DEAD)
                // Quick guide: talk to Osman; pick up the keris.
                talk("contact_osman_cave_instance", at = OSMAN_CAVE)
                expectState(Contact.REPORT)
                pickUp("contact_keris", near = BOSS, radius = 12)
                expectCarrying("contact_keris")
                // Out the way in: the chasm ladder, the labyrinth, then the dungeon's and the cellar's ladders up (quest-code
                // transports a strict walk can't plan through, #1306; strict 50814864602 stopped here).
                locOp("contact_boss_ug_ladder", "Climb-up", near = CHASM_LANDING, radius = 4)
                locOp("contact_ug_entrance_ladder", "Climb-up", near = DUNGEON, radius = 6)
                expectNear(CELLAR, radius = 4)
                locOp("contact_bank_broke_ladder", "Climb-up", near = CELLAR, radius = 6)
                expectNear(ContactDungeon.TEMPLE_LANDING, radius = 4)
                // Quick guide: the High Priest.
                talk("ics_little_hipriest_town", at = HIGH_PRIEST)
                expectComplete()
                expectCarrying("contact_lantern")
            }
        )

    /** Leaving the chasm mid-fight puts the quest back at 80 (the Giant Scarab waits below). */
    @Test
    fun GameTestState.`leaving the chasm mid-fight resets the fight`() =
        runPlaythrough(
            playthrough(CONTACT, Contact::class, ContactDungeon::class, PrinceAliRescue::class, IcthlarinsLittleHelper::class) {
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                completeOtherQuest(PRINCE_ALI_RESCUE)
                sturdy()
                forceState(Contact.OSMAN_INSIDE)
                // As after Jex and the first trip down (the chasm ladder is a multiloc on these).
                setVarbit("contact_people_vis", 1)
                setVarbit("contact_been_downstairs", 1)
                // Into the maze beside the chasm ladder (`from` only picks the side; it does not teleport).
                standAt(CHASM_LADDER.translateZ(1), teleport = true)
                locOp("contact_ug_boss_ladder", "Climb-down", near = CHASM_LADDER, from = CHASM_LADDER.translateZ(1), expectDialogue = true)
                // Diagnostics: did the climb land, and what is the state right after it?
                expectNear(CHASM, radius = 4)
                server("state after the descent") { player ->
                    check(player.questState(CONTACT) == Contact.FIGHT) {
                        "at ${player.coords}, state ${player.questState(CONTACT)}; fight log ${ContactFightLog.events}"
                    }
                }
                expectState(Contact.FIGHT)
                locOp("contact_boss_ug_ladder", "Climb-up", near = CHASM_LANDING, radius = 4)
                expectState(Contact.OSMAN_INSIDE)
            }
        )

    /**
     * The labyrinth's traps (ContactDungeon's hazard scan reads the placed map locs on the first
     * tick): stepping onto a floor trap hurts, Evade hops its 2x2 block from either side, and the
     * scarab on the wall drops the player to the lower level and puts out the torch.
     */
    @Test
    fun GameTestState.`labyrinth traps hurt, evade and drop`() =
        runPlaythrough(
            // PlayerHitScript: the runner only loads npc hits; without it the trap's queued hit is
            // consumed with no damage.
            playthrough(
                CONTACT,
                Contact::class,
                ContactDungeon::class,
                PrinceAliRescue::class,
                IcthlarinsLittleHelper::class,
                PlayerHitScript::class,
            ) {
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                completeOtherQuest(PRINCE_ALI_RESCUE)
                sturdy()
                forceState(Contact.INVESTIGATE)
                setVarbit("contact_people_vis", 1)
                setVarbit("contact_been_downstairs", 1)
                for (dx in 0..1) for (dz in 0..1) placeLoc("contact_spiketrap_floor", SPIKES.translate(dx, dz))
                placeLoc("quest_contact_scarab", SCARAB)
                locOp("contact_ladder_barricaded", "Climb-down", near = CELLAR)
                expectNear(DUNGEON, radius = 4)
                // Walking onto the trap: 10% of current hitpoints + 10.
                standAt(SPIKES.translateX(-1), teleport = true)
                standAt(SPIKES, teleport = true)
                idle(3)
                server("the floor trap hit") { player ->
                    check(player.hitpoints < 99) { "floor trap did no damage (hp ${player.hitpoints})" }
                }
                // Evade from the west lands east of the block, and back from the east lands west.
                // `from`: op from that exact side (the runner's approach may pick another tile).
                standAt(SPIKES.translate(-1, 1), teleport = true)
                locOp("contact_spiketrap_floor", "Evade", near = SPIKES.translateZ(1), radius = 1, from = SPIKES.translate(-1, 1))
                expectNear(SPIKES.translate(2, 1), radius = 0)
                locOp("contact_spiketrap_floor", "Evade", near = SPIKES.translate(1, 1), radius = 1, from = SPIKES.translate(2, 1))
                expectNear(SPIKES.translate(-1, 1), radius = 0)
                // The scarab on the wall: down to level 0, the torch out.
                // Onto the scarab's tile unchecked: the pit drops the player at once, so a checked
                // teleport would see level 0 and fail.
                standAt(SCARAB.translateX(-1), teleport = true)
                server("step onto the wall scarab") { player -> player.coords = SCARAB }
                idle(3)
                expectLevel(0)
                expectCarrying("torch_unlit")
            }
        )

    /** The dungeon's light and the fight: keep the test player lit and alive. */
    private fun PlaythroughBuilder.sturdy() {
        give("torch_lit")
        // A light that never goes out (Wiki: the bruma torch): a doused torch means insect bites,
        // and a queued hit ends an open conversation (Maisa's).
        give("wint_torch")
        setLevel("hitpoints", 99)
        setLevel("attack", 99)
        setLevel("strength", 99)
        setLevel("defence", 99)
    }

    private companion object {
        const val FROM_BELOW = "Is there any way into Menaphos from below?"
        const val WEDGE = "It could drive a wedge between the Menaphite cities."

        /** Spawns: the High Priest 0_51_43_17_18, Jex 0_51_43_48_47, Maisa 0_35_67_13_32. */
        val HIGH_PRIEST = CoordGrid(3281, 2770, 0)
        val JEX = CoordGrid(3312, 2799, 0)
        val MAISA = CoordGrid(2253, 4320, 0)
        /** The chasm's edge on Kaleef's side nearest Maisa (8 off, line of sight; npc_barriers.tsv). */
        val MAISA_ACROSS = CoordGrid(2261, 4322, 0)
        /** Prince Ali Rescue's Osman (0_51_49_22_44) and Contact!'s outside Sophanem. */
        val OSMAN = CoordGrid(3286, 3180, 0)
        val OSMAN_DESERT = CoordGrid(3285, 2812, 0)
        /** Map: the temple ladder (3315,2797) and ContactDungeon's landings. */
        val TEMPLE_TRAPDOOR = CoordGrid(3315, 2797, 0)
        val CELLAR = ContactDungeon.CELLAR_LANDING
        val DUNGEON = ContactDungeon.DUNGEON_LANDING
        val CHASM_LADDER = CoordGrid(2116, 4365, 2)
        val CHASM = ContactDungeon.CHASM_LANDING
        val CHASM_LANDING = CoordGrid(2297, 4297, 0)
        val KALEEF = CoordGrid(2284, 4315, 0)
        /** Map: a 2x2 floor trap's SW tile and a wall scarab (quest_contact_scarab), plane 2. */
        val SPIKES = CoordGrid(2138, 4408, 2)
        val SCARAB = CoordGrid(2148, 4384, 2)
        val BOSS = CoordGrid(2276, 4320, 0)
        val OSMAN_CAVE = CoordGrid(2272, 4323, 0)
    }
}
