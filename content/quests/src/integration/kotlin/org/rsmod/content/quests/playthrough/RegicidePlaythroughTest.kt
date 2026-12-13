@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.regicide.IsafdarObstacles
import org.rsmod.content.quests.regicide.Regicide
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.quests.regicide.RegicideScenes
import org.rsmod.content.quests.regicide.RegicideStill
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS

/**
 * Regicide, one step per OSRS Wiki quick guide step: King Lathas, Idris and the elves, Lord
 * Iorwerth, the Elf Tracker and the crystal pendant, the tracks, the Tyras guard, General Hining,
 * the Big Book of Bangs (quicklime, ground sulphur, coal tar distilled at the Rimmington still, a
 * cloth fuse), the catapult guard's rabbit, the catapult, Iorwerth's message and King Lathas.
 * Loc coords are the real map's (cache loc placements). Travel through Isafdar isn't under test
 * (the runner stands the player by each npc/loc); the guard fight isn't simulated (`npcKilled`).
 * The cloth comes from the generic loom recipe (crafting.tsv), so it is given here. The catapult
 * guard is hidden while `regicide_given_rabbit` is set (his multinpc config) and back once fired.
 * The King's Messenger (optional; he walks up after a login) is not driven.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RegicidePlaythroughTest {
    @Test
    fun GameTestState.`regicide playthrough`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, RegicideStill::class, RegicideScenes::class, IsafdarObstacles::class) {
                completeOtherQuest(BIOHAZARD)
                completeOtherQuest(UNDERGROUND_PASS)
                setLevel("agility", 56)
                talk("kinglathas", at = LATHAS, options = listOf("I assume you have a plan?", "Yes."))
                expectState(Regicide.STARTED)

                talk("regicide_good_elf1", at = IDRIS)
                expectState(Regicide.ELVES_MET)
                talk("lord_iorwerth", at = IORWERTH)
                expectState(Regicide.IORWERTH_MET)
                talk("regicide_old_camp_tracker", at = TRACKER)
                expectState(Regicide.TRACKER_DOUBTS)
                talk("lord_iorwerth", at = IORWERTH)
                expectCarrying("regicide_crystal_pendant")
                talk("regicide_old_camp_tracker", at = TRACKER)
                expectState(Regicide.PENDANT_SHOWN)
                locOp("regicide_old_camp_footprints", "Follow", near = TRACKS, radius = 1, expectDialogue = true)
                expectState(Regicide.TRACKS_FOUND)
                talk("regicide_old_camp_tracker", at = TRACKER)
                expectState(Regicide.FOREST)
                npcKilled("regicide_old_camp_guard", at = OLD_CAMP_GUARD)
                expectState(Regicide.GUARD_DEAD)
                talk("regicide_general_hining", at = HINING)
                expectState(Regicide.CAMP_FOUND)
                talk("lord_iorwerth", at = IORWERTH)
                expectState(Regicide.BOOK)
                expectCarrying("regicide_alchemy")

                bomb()

                // The catapult guard: warned off, then a cooked rabbit, then the catapult.
                give("tinderbox")
                useOnLoc("regicide_barrel_lid_fused", "regicide_catapult_right", near = CATAPULT, radius = 1, expectDialogue = true)
                expectState(Regicide.BOOK)
                give("cooked_rabbit")
                talk("regicide_tyras_lazy_guard", at = LAZY_GUARD)
                expectNotCarrying("cooked_rabbit")
                useOnLoc("regicide_barrel_lid_fused", "regicide_catapult_right", near = CATAPULT, radius = 1)
                expectState(Regicide.FIRED)
                expectNotCarrying("regicide_barrel_lid_fused")

                talk("lord_iorwerth", at = IORWERTH)
                expectState(Regicide.MESSAGE)
                expectCarrying("regicide_iorwerth_message")
                // Arianwyn walks up at the castle grounds and unseals the message.
                standAt(CASTLE_GATE, teleport = true)
                // Test worlds fire no area triggers on their own (as Demon Slayer's stone circle).
                server("walk into the castle grounds (area regicide_castle)") { it.engineQueueArea(CASTLE_AREA) }
                idle(4)
                expectState(Regicide.UNSEALED)
                talk("kinglathas", at = LATHAS)
                expectComplete()
                expectNotCarrying("regicide_iorwerth_message")
                // Wiki {{Quest rewards}}: 15,000 coins (B2-15).
                expectCarrying("coins", 15_000)
            }
        )

    /** Requirements: Underground Pass and 56 Agility (Wiki). */
    @Test
    fun GameTestState.`regicide requirements`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, RegicideStill::class, RegicideScenes::class, IsafdarObstacles::class) {
                completeOtherQuest(BIOHAZARD)
                completeOtherQuest(UNDERGROUND_PASS)
                setLevel("agility", 55)
                talk("kinglathas", at = LATHAS)
                expectState(0)
                setLevel("agility", 56)
                talk("kinglathas", options = listOf("I assume you have a plan?", "Yes."))
                expectState(Regicide.STARTED)
            }
        )

    /** Quick guide "Making a bomb": quicklime, sulphur, naphtha, the barrel and the fuse. */
    private fun PlaythroughBuilder.bomb() {
        give("limestone")
        give("leather_gloves")
        give("pestle_and_mortar")
        give("pot_empty")
        give("coal", 10)
        give("regicide_cloth")
        wear("leather_gloves")
        useOnLoc("limestone", "regicide_furnace", near = FURNACE, radius = 1)
        expectCarrying("regicide_quicklime")
        useOnHeld("pestle_and_mortar", "regicide_quicklime")
        expectCarrying("regicide_quicklime_dust")
        locOp("regicide_sulphar1", "Take", near = SULPHUR, radius = 1)
        expectCarrying("regicide_sulphar")
        useOnHeld("pestle_and_mortar", "regicide_sulphar")
        expectCarrying("regicide_sulphar_dust")
        pickUp("regicide_barrel_empty", near = CAMP_BARREL, radius = 1)
        locOp("regicide_tar_collection", "Take", near = TAR, radius = 1)
        expectCarrying("regicide_barrel_tar")
        talk("chemist", at = CHEMIST) // Biohazard is complete: Regicide is his only topic
        distil()
        useOnHeld("regicide_quicklime_dust", "regicide_barrel_naphtha")
        expectCarrying("regicide_barrel_naphtha_quicklime_mix")
        useOnHeld("regicide_sulphar_dust", "regicide_barrel_naphtha_quicklime_mix")
        expectCarrying("regicide_barrel_lid")
        useOnHeld("regicide_cloth", "regicide_barrel_lid")
        expectCarrying("regicide_barrel_lid_fused")
    }

    /**
     * The still (Wiki "easy way"): tar regulator full open, pressure valve to the middle once the
     * needle is in the green, two coal, then one each time the heat sags; close it when the bar is
     * full. Clicks don't settle (the dials move every tick).
     */
    private fun PlaythroughBuilder.distil() {
        useOnLoc("regicide_barrel_tar", "regicide_fractionalizing_still", near = STILL, radius = 1)
        ifButton(TAR_UP, settle = false)
        ifButton(TAR_UP, settle = false)
        idle(3)
        ifButton(PRESSURE_UP, settle = false)
        ifButton(ADD_COAL, settle = false)
        ifButton(ADD_COAL, settle = false)
        idle(8)
        repeat(5) {
            ifButton(ADD_COAL, settle = false)
            idle(10)
        }
        server("close the still") {}
        expectCarrying("regicide_barrel_naphtha")
        expectNotCarrying("regicide_barrel_tar")
    }

    private companion object {
        const val TAR_UP = "regicide_still:regicide_tar_valve_up"
        const val PRESSURE_UP = "regicide_still:regicide_pressure_valve_up"
        const val ADD_COAL = "regicide_still:regicide_add_coal"
        /** East of the castle drawbridge, inside the custom `regicide_castle` area. */
        val CASTLE_GATE = coords("0_40_51_28_33") // 2588,3297: inside regicide_castle (x 2565..2594, z 3282..3312), 6 from QH 2582,3298
        /** area.sym regicide_castle. */
        const val CASTLE_AREA: Short = 32740
        val LATHAS = coords("1_40_51_18_30")
        /** npcs.toml spawns (Quest Helper positions). */
        val IDRIS = coords("0_35_50_55_20")
        val IORWERTH = coords("0_34_50_27_55")
        val TRACKER = coords("0_35_49_18_12")
        val LAZY_GUARD = coords("0_34_49_7_49")
        /** World spawns. */
        val OLD_CAMP_GUARD = coords("0_34_49_6_11")
        val HINING = coords("0_34_49_11_12")
        val CAMP_BARREL = coords("0_34_49_13_4")
        val CHEMIST = coords("0_45_50_52_10") // 2932,3210
        /** Cache loc placements. */
        val TRACKS = coords("0_35_49_1_14") // 2241,3150
        val FURNACE = coords("0_34_49_17_10") // 2193,3146
        val SULPHUR = coords("0_34_48_46_53") // 2222,3125: an outer rock of the clump
        val TAR = coords("0_34_48_47_51") // 2223,3123
        val STILL = coords("0_45_50_47_12") // 2927,3212
        val CATAPULT = coords("0_34_49_8_47") // 2184,3183
    }
}
