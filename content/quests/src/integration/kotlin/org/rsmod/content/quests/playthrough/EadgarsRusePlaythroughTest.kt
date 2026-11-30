package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.map.CoordGrid

/**
 * Eadgar's Ruse, one step per OSRS Wiki Quick guide step: Sanfew, Eadgar, Burntmeat, Parroty Pete
 * and the aviary, the parrot under the prison rack, Tegid's robe, the supplies, the troll thistle
 * potion, the parrot back, the fake man to Burntmeat, the kitchen drawers' key, the storeroom and
 * the goutweed to Sanfew. Loc coords are the real map's (the runner takes the closest loc of that
 * name).
 *
 * The goutweed crate's guards spot you 1 time in 3 (a 0-6 hit and back to the door), so the crate
 * is searched until the goutweed comes (99 Hitpoints so the hits never matter). The thistle is
 * dried on a placed fire (Firemaking isn't loaded).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EadgarsRusePlaythroughTest {
    @Test
    fun GameTestState.`eadgars ruse playthrough`() =
        runPlaythrough(
            playthrough(EADGARS_RUSE, EadgarsRuse::class) {
                requirements()
                toFakeMan()
                // Quick guide: the fake man to Burntmeat; he tells of the drawer's false bottom.
                talk("eadgar_troll_chief_cook", at = BURNTMEAT, options = listOf("So, where can I get some goutweed?"))
                expectState(EadgarsRuse.GIVEN)
                expectNotCarrying("eadgar_fake_man")
                expectCarrying("burnt_meat")
                goutweed()
            }
        )

    /** Interruption: walking off before Burntmeat takes the fake man keeps it; talking again gives it. */
    @Test
    fun GameTestState.`eadgars ruse close at burntmeat then talk again`() =
        runPlaythrough(
            playthrough(EADGARS_RUSE, EadgarsRuse::class) {
                requirements()
                toFakeMan()
                talkAndClose("eadgar_troll_chief_cook", closeAfter = 1, at = BURNTMEAT)
                expectState(EadgarsRuse.FAKE_MAN)
                expectCarrying("eadgar_fake_man")
                expectNotCarrying("burnt_meat")
                talk("eadgar_troll_chief_cook", options = listOf("So, where can I get some goutweed?"))
                expectState(EadgarsRuse.GIVEN)
                expectNotCarrying("eadgar_fake_man")
                expectCarrying("burnt_meat")
            }
        )

    /** The cook first (QH 20): Burntmeat before meeting Eadgar, then Eadgar sets the parrot task. */
    @Test
    fun GameTestState.`eadgars ruse burntmeat before eadgar`() =
        runPlaythrough(
            playthrough(EADGARS_RUSE, EadgarsRuse::class) {
                requirements()
                talk("sanfew", at = SANFEW, options = listOf("Ask general questions.", "Yes."))
                expectState(EadgarsRuse.STARTED)
                talk("eadgar_troll_chief_cook", at = BURNTMEAT)
                expectState(EadgarsRuse.BURNTMEAT)
                talk("troll_eadgar", at = EADGAR, options = listOf(NO_THANKS))
                expectState(EadgarsRuse.PARROT)
            }
        )

    /**
     * Requirements: Sanfew turns you away before Troll Stronghold and below 31 Herblore, and the
     * troll potion needs 31 Herblore to mix.
     */
    @Test
    fun GameTestState.`eadgars ruse requirements`() =
        runPlaythrough(
            playthrough(EADGARS_RUSE, EadgarsRuse::class) {
                completeOtherQuest(DRUIDIC_RITUAL)
                setLevel("herblore", 31)
                talk("sanfew", at = SANFEW, options = listOf("Ask general questions."))
                expectState(0)
                completeOtherQuest(TROLL_STRONGHOLD)
                setLevel("herblore", 30)
                talk("sanfew", options = listOf("Ask general questions."))
                expectState(0)
                setLevel("herblore", 31)
                talk("sanfew", options = listOf("Ask general questions.", "Yes."))
                expectState(EadgarsRuse.STARTED)
                give("eadgar_ground_troll_thistle")
                give("ranarrvial")
                setLevel("herblore", 30)
                useOnHeld("eadgar_ground_troll_thistle", "ranarrvial")
                expectNotCarrying("eadgar_ground_troll_thistle_potion")
                setLevel("herblore", 31)
                useOnHeld("eadgar_ground_troll_thistle", "ranarrvial")
                expectCarrying("eadgar_ground_troll_thistle_potion")
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(DRUIDIC_RITUAL)
        completeOtherQuest(TROLL_STRONGHOLD)
        setLevel("herblore", 31)
        setLevel("hitpoints", 99)
    }

    /** Quick guide: Sanfew to Eadgar handing over the fake man. */
    private fun PlaythroughBuilder.toFakeMan() {
        // Starting out: Sanfew, upstairs in Taverley's herblore shop.
        talk("sanfew", at = SANFEW, options = listOf("Ask general questions.", "Yes."))
        expectState(EadgarsRuse.STARTED)
        // Eadgar in his cave at the top of Trollheim, then Burntmeat, then Eadgar again.
        talk("troll_eadgar", at = EADGAR, options = listOf("I need to find some goutweed."))
        expectState(EadgarsRuse.MET_EADGAR)
        talk("eadgar_troll_chief_cook", at = BURNTMEAT)
        expectState(EadgarsRuse.RETURN)
        talk("troll_eadgar", at = EADGAR, options = listOf(NO_THANKS))
        expectState(EadgarsRuse.PARROT)
        // The parrot: Parroty Pete, alco-chunks, the aviary hatch.
        talk("eadgar_zoo_keeper_aviary", at = PETE, options = listOf("What do you feed them?"))
        give("vodka")
        give("pineapple_chunks")
        useOnHeld("pineapple_chunks", "vodka")
        expectCarrying("eadgar_alco_chunks")
        useOnLoc("eadgar_alco_chunks", "eadgar_aviary_wall_hatch", near = HATCH, radius = 1)
        expectCarrying("eadgar_drunk_parrot")
        talk("troll_eadgar", at = EADGAR, options = listOf(NO_THANKS))
        expectState(EadgarsRuse.SHOWN)
        // The parrot under the rack north of the cells.
        useOnLoc("eadgar_drunk_parrot", "eadgar_rack", near = RACK, radius = 2)
        expectState(EadgarsRuse.HIDDEN)
        expectNotCarrying("eadgar_drunk_parrot")
        // Eadgar hears the parrot is hidden and asks after the other items (Quest Helper 70).
        talk("troll_eadgar", at = EADGAR)
        expectState(EadgarsRuse.SUPPLYING)
        // Making the "human": Sanfew sends you to Tegid for a dirty robe.
        talk("sanfew", at = SANFEW, options = listOf("Ask general questions."))
        talk("eadgar_druid_washing", at = TEGID, options = listOf("Sanfew won't be happy..."))
        expectCarrying("eadgar_dirty_druid_robe")
        give("logs")
        give("raw_chicken", 5)
        give("grain", 10)
        talk("troll_eadgar", at = EADGAR)
        expectState(EadgarsRuse.SUPPLIES)
        expectNotCarrying("eadgar_dirty_druid_robe")
        expectNotCarrying("raw_chicken")
        expectNotCarrying("grain")
        // The troll truth potion: a thistle by the cave, dried, ground and mixed.
        npcOp("eadgar_troll_thistle", "Pick", at = THISTLE, expectDialogue = false)
        expectCarrying("eadgar_troll_thistle")
        placeLoc("fire", at = FIRE)
        useOnLoc("eadgar_troll_thistle", "fire", near = FIRE, radius = 1)
        expectCarrying("eadgar_dried_troll_thistle")
        give("pestle_and_mortar")
        useOnHeld("eadgar_dried_troll_thistle", "pestle_and_mortar")
        expectCarrying("eadgar_ground_troll_thistle")
        give("ranarrvial")
        useOnHeld("eadgar_ground_troll_thistle", "ranarrvial")
        expectCarrying("eadgar_ground_troll_thistle_potion")
        talk("troll_eadgar", at = EADGAR)
        expectState(EadgarsRuse.POTION)
        expectNotCarrying("eadgar_ground_troll_thistle_potion")
        // The educated parrot back from the rack, then Eadgar's fake man.
        locOp("eadgar_rack", "Search", near = RACK, radius = 2)
        expectState(EadgarsRuse.PARROT_BACK)
        expectCarrying("eadgar_drunk_parrot")
        talk("troll_eadgar", at = EADGAR, options = listOf(NO_THANKS))
        expectState(EadgarsRuse.FAKE_MAN)
        expectCarrying("eadgar_fake_man")
        expectNotCarrying("eadgar_drunk_parrot")
    }

    /** Getting the goutweed: the drawer's key, the storeroom, the crate, then Sanfew. */
    private fun PlaythroughBuilder.goutweed() {
        locOp("eadgar_kitchen_drawers", "Open", near = DRAWERS, radius = 1)
        locOp("eadgar_kitchen_drawers_open", "Search", near = DRAWERS, radius = 1)
        expectCarrying("eadgar_troll_storeroom_key")
        locOp("eadgar_storeroomdoor", "Open", near = STOREROOM_DOOR, radius = 1)
        expectState(EadgarsRuse.STOREROOM) // Quest Helper 100: the storeroom is open to you.
        locOpUntil("eadgar_crate_goutweed", "Search", near = CRATE, obj = "eadgar_goutweed_herb", count = 1, radius = 2)
        talk("sanfew", at = SANFEW, options = listOf("Ask general questions."))
        expectComplete()
        expectNotCarrying("eadgar_goutweed_herb")
    }

    private companion object {
        const val NO_THANKS = "No thanks, Eadgar."

        /** World spawns (`sanfew`, `troll_eadgar` in his cave, Burntmeat, Tegid, Pete, a thistle). */
        val SANFEW = coords("1_45_53_17_34")
        val EADGAR = coords("0_45_157_10_29")
        val BURNTMEAT = coords("1_44_157_30_8")
        val TEGID = coords("0_45_53_33_26")
        val PETE = coords("0_40_51_49_23")
        val THISTLE = coords("0_45_57_11_28")
        /** Real map locs. */
        val HATCH = CoordGrid(2611, 3287, 0)
        val RACK = CoordGrid(2828, 10096, 0)
        val DRAWERS = CoordGrid(2852, 10049, 1)
        val STOREROOM_DOOR = CoordGrid(2869, 10085, 0)
        val CRATE = CoordGrid(2856, 10074, 0)
        /** A fire in Eadgar's cave, by the cave exit (placed; the Wiki says light one there). */
        val FIRE = CoordGrid(2895, 10075, 0)
    }
}
