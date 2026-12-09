package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fremenniktrials.FremennikTrials
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.map.CoordGrid

/**
 * The Fremennik Trials, one step per OSRS Wiki Quick guide step: Brundt, then all seven trials
 * (Sigmund's chain of favours first, so no other council member shows the merchant's-trial menu
 * during their own trial), then Brundt again. The trials' progress lives in server varps (ft_*),
 * which the DSL can't read: each trial is checked through the items it takes and gives, and the
 * seven votes through Brundt completing the quest.
 *
 * Not driven by the real mechanic (say which):
 * - Sigli: the Draugen waits at a random spot (FtSigli.pickSpot), so it is `npcKilled` directly.
 * - Thorvald: the Koschei fights are combat, so each form is `npcKilled`.
 * - Peer: the door's riddle is random and answered in a string-input dialogue the runner can't
 *   type into (TODO: drive stringDialog), so the runner walks straight to the puzzle room's locs.
 * - Ground items (the longhall's kegs, the vegetables, Lanzig's lyre) are `give`n.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikTrialsPlaythroughTest {
    @Test
    fun GameTestState.`fremennik trials playthrough`() =
        runPlaythrough(
            playthrough(FREMENNIK_TRIALS, FremennikTrials::class) {
                start()
                merchantTrial()
                revellerTrial()
                huntsmanTrial()
                bardTrial()
                navigatorTrial()
                seerTrial()
                warriorTrial()
                // A townsperson asked about the council (Wiki "The Non-Council Members"): Inga.
                talk("viking_woman_indoors", at = coords("0_41_57_52_28"))
                expectHeard("I'm a council member.")
                // Finishing up: seven votes, Brundt names you.
                talk("viking_brundt")
                expectComplete()
                expectCarrying("herring")
            }
        )

    /** Interruption: closing Sigli's chat at the talisman hand-in keeps it; talking again finishes. */
    @Test
    fun GameTestState.`fremennik trials close sigli at the talisman hand-in`() =
        runPlaythrough(
            playthrough(FREMENNIK_TRIALS, FremennikTrials::class) {
                start()
                talk("viking_sigli", at = SIGLI, options = listOf("What's a Draugen?", "Yes"))
                expectCarrying("viking_draugen_talisman")
                // Random spot (FtSigli.pickSpot): the kill is published directly.
                npcKilled("viking_draugen")
                talkAndClose("viking_sigli", closeAfter = 1)
                expectCarrying("viking_draugen_talisman")
                talk("viking_sigli")
                expectNotCarrying("viking_draugen_talisman")
                expectState(STARTED)
            }
        )

    /** Requirement: the swaying tree needs 40 Woodcutting for the lyre's branch. */
    @Test
    fun GameTestState.`fremennik trials branch needs 40 woodcutting`() =
        runPlaythrough(
            playthrough(FREMENNIK_TRIALS, FremennikTrials::class) {
                start()
                talk("viking_olaf", at = OLAF, options = listOf("Yes"))
                give("bronze_axe")
                setLevel("woodcutting", 39)
                locOp("viking_musical_tree", "Cut-branch", near = SWAYING_TREE)
                expectNotCarrying("viking_musical_tree_branch")
                setLevel("woodcutting", 40)
                locOp("viking_musical_tree", "Cut-branch", near = SWAYING_TREE)
                expectCarrying("viking_musical_tree_branch")
            }
        )

    /** Starting out: Brundt in the longhall. */
    private fun PlaythroughBuilder.start() {
        talk(
            "viking_brundt",
            at = BRUNDT,
            options = listOf("Do you have any quests?", "Yes, I am interested.", "Yes."),
        )
        expectState(STARTED)
    }

    /** Sigmund the Merchant: ask the thirteen in order, buy Askeladden's note, hand back. */
    private fun PlaythroughBuilder.merchantTrial() {
        talk("viking_sigmund", at = SIGMUND, options = listOf("Yes"))
        // Asking round: each names their price.
        merchant("viking_sailor", SAILOR)
        merchant("viking_olaf", OLAF)
        merchant("viking_clothing_shopkeeper", YRSA)
        merchant("viking_brundt")
        merchant("viking_sigli", SIGLI)
        merchant("viking_weapons_salesman", SKULGRIMEN)
        merchant("viking_fisherman1", FISHERMAN)
        merchant("viking_hallifred", SWENSEN)
        merchant("viking_peer", PEER)
        merchant("viking_thorvald", THORVALD)
        merchant("viking_reveller_3", MANNI)
        merchant("viking_longhall_barkeep", THORA)
        give("coins", 5000)
        merchant("viking_askelapen", ASKELADDEN, listOf(MERCHANT, "Yes"))
        expectCarrying("viking_promissary_note2")
        expectNotCarrying("coins")
        // Hand-backs: each item buys the next.
        handBack("viking_longhall_barkeep", "viking_promissary_note2", "viking_legendary_cocktail")
        handBack("viking_reveller_3", "viking_legendary_cocktail", "viking_champion_token")
        handBack("viking_thorvald", "viking_champion_token", "viking_promissary_note3")
        handBack("viking_peer", "viking_promissary_note3", "viking_weather_forecast")
        handBack("viking_hallifred", "viking_weather_forecast", "viking_another_map")
        handBack("viking_fisherman1", "viking_another_map", "viking_unique_fish")
        handBack("viking_weapons_salesman", "viking_unique_fish", "viking_bowstring")
        handBack("viking_sigli", "viking_bowstring", "viking_map_to_hunting_grounds")
        handBack("viking_brundt", "viking_map_to_hunting_grounds", "viking_promissary_note")
        handBack("viking_clothing_shopkeeper", "viking_promissary_note", "viking_new_boots")
        handBack("viking_olaf", "viking_new_boots", "viking_song")
        handBack("viking_sailor", "viking_song", "viking_rare_flower")
        talk("viking_sigmund")
        expectNotCarrying("viking_rare_flower")
    }

    /** Manni the Reveller: lose, the strange object in the pipe, swap the kegs, win. */
    private fun PlaythroughBuilder.revellerTrial() {
        talk("viking_reveller_3", options = listOf("Yes"))
        // The keg of beer on the longhall table (a ground spawn).
        give("viking_beerkeg")
        talk("viking_reveller_3", options = listOf("Yes"))
        expectNotCarrying("viking_beerkeg")
        // Seers' Village: the Poison Salesman's low alcohol keg (his topic menu, then the keg).
        give("coins", 250)
        talk(
            "poison_salesman",
            at = POISON_SALESMAN,
            options = listOf("Talk about the Fremennik Trials", "Yes"),
        )
        expectCarrying("viking_low_alcahol_beerkeg")
        // The council workman by the bridge trades a beer for his strange object.
        give("beer")
        useOnNpc("beer", "vt_council_workmen", at = WORKMAN)
        expectCarrying("viking_firecracker")
        give("tinderbox")
        useOnHeld("tinderbox", "viking_firecracker")
        expectCarrying("viking_firecracker_lit")
        useOnLoc(
            "viking_firecracker_lit",
            "viking_pipe_end_longhall",
            near = PIPE,
            radius = 3,
            expectDialogue = true,
        )
        expectNotCarrying("viking_firecracker_lit")
        give("viking_beerkeg")
        useOnHeld("viking_low_alcahol_beerkeg", "viking_beerkeg")
        expectNotCarrying("viking_low_alcahol_beerkeg")
        talk("viking_reveller_3", options = listOf("Yes"))
        expectNotCarrying("viking_beerkeg")
    }

    /** Sigli the Huntsman: the talisman, the Draugen, back to Sigli. */
    private fun PlaythroughBuilder.huntsmanTrial() {
        talk("viking_sigli", options = listOf("What's a Draugen?", "Yes"))
        expectCarrying("viking_draugen_talisman")
        // Random spot (FtSigli.pickSpot) and a fight: the kill is published directly.
        npcKilled("viking_draugen")
        talk("viking_sigli")
        expectNotCarrying("viking_draugen_talisman")
    }

    /** Olaf the Bard: the lyre, Lalli's golden fleece, Fossegrimen's blessing, the stage. */
    private fun PlaythroughBuilder.bardTrial() {
        talk("viking_olaf", options = listOf("Yes"))
        // The lyre: a branch of the swaying tree, carved with a knife.
        setLevel("woodcutting", 40)
        setLevel("crafting", 40)
        setLevel("fletching", 25)
        give("bronze_axe")
        give("knife")
        locOp("viking_musical_tree", "Cut-branch", near = SWAYING_TREE)
        expectCarrying("viking_musical_tree_branch")
        useOnHeld("knife", "viking_musical_tree_branch")
        expectCarrying("viking_unstrung_lyre")
        // Lalli and Askeladden's pet rock.
        talk("viking_lalli_troll", at = LALLI, options = listOf("Other human?"))
        talk("viking_askelapen")
        expectCarrying("vt_useless_rock")
        talk("viking_lalli_troll")
        // The rock soup (the vegetables come from Rellekka's farming patch).
        give("potato")
        give("cabbage")
        give("onion")
        for (item in listOf("vt_useless_rock", "potato", "cabbage", "onion")) {
            useOnLoc(item, "viking_troll_cauldron", near = LALLI_STEW, radius = 3)
            expectNotCarrying(item)
        }
        talk("viking_lalli_troll")
        expectCarrying("viking_golden_fleece")
        // Spun at the Seers' Village wheel (upstairs south-west of the bank), then strung.
        useOnLoc("viking_golden_fleece", "kr_spinningwheel", near = SEERS_WHEEL, radius = 4)
        expectCarrying("viking_golden_wool")
        useOnHeld("viking_golden_wool", "viking_unstrung_lyre")
        expectCarrying("viking_strung_lyre")
        // Fossegrimen's blessing for a raw shark on her altar.
        give("raw_shark")
        useOnLoc("raw_shark", "viking_lake_shrine_altar", near = STRANGE_ALTAR, radius = 3)
        expectCarrying("viking_enchanted_strung_lyre")
        expectNotCarrying("raw_shark")
        // Backstage, onto the stage, and play.
        locOp("viking_bard_backstage_door", "Open", near = STAGE, expectDialogue = true)
        heldOp("viking_enchanted_strung_lyre", "Play", expectDialogue = true)
        expectNotCarrying("viking_enchanted_strung_lyre")
        expectCarrying("viking_strung_lyre")
    }

    /** Swensen the Navigator: the portal maze, S W E N S E N. */
    private fun PlaythroughBuilder.navigatorTrial() {
        talk("viking_hallifred", options = listOf("Yes"))
        locOp("vt_mazeladdertopentrance", "Climb-down", near = SWENSEN_HOUSE)
        expectNear(MAZE_ROOMS[0], 4)
        for (portal in 1..7) {
            locOp("vt_mazeportal_$portal", "Use", near = MAZE_ROOMS[portal - 1], radius = 7)
            expectNear(MAZE_ROOMS[portal], 4)
        }
        locOp("vt_mazeladderexit", "Climb-up", near = MAZE_ROOMS[7], radius = 7, expectDialogue = true)
        expectNear(SWENSEN_HOUSE, 4)
    }

    /** Peer the Seer: his deposit spell, then the puzzle room (the riddle door is skipped). */
    private fun PlaythroughBuilder.seerTrial() {
        // "Yes" to the trial, "Yes" to his spell: everything goes to the bank.
        talk("viking_peer", options = listOf("Yes", "Yes"))
        expectNotCarrying("viking_strung_lyre")
        // TODO: the front door's riddle (random, answered in a string-input dialogue).
        // Upstairs: the bucket, the disks, the jug and the red herring.
        locOp("viking_cupboardhigh", "Open", near = CoordGrid(2629, 3660, UP), radius = 2)
        expectCarrying("viking_bucket_empty")
        locOp("viking_unimountedhead", "Study", near = PEER_UP, radius = 8)
        expectCarrying("viking_red_wooden_coin_old")
        locOp("viking_bullmountedhead", "Study", near = PEER_UP, radius = 8)
        expectCarrying("viking_uncoloured_wooden_coin")
        locOp("viking_seer_chest_closed", "Open", near = CoordGrid(2638, 3662, UP), radius = 2)
        expectCarrying("viking_jug_empty")
        locOp("viking_seer_bookcase", "Search", near = CoordGrid(2634, 3665, UP), radius = 2)
        expectCarrying("viking_red_herring")
        // The herring's goop paints the wooden disk; both red disks go in the mural below.
        useOnLoc("viking_red_herring", "viking_seer_range", near = PEER_UP, radius = 8)
        expectCarrying("viking_red_splat")
        useOnHeld("viking_red_splat", "viking_uncoloured_wooden_coin")
        expectCarrying("viking_red_wooden_coin")
        useOnLoc("viking_red_wooden_coin_old", "viking_seers_mural", near = MURAL, radius = 3)
        useOnLoc("viking_red_wooden_coin", "viking_seers_mural", near = MURAL, radius = 3)
        expectCarrying("viking_vase_lid")
        // 4 litres: fill the 5, pour 3 away, 2 into the jug, refill, top the jug up: 4 left.
        useOnLoc("viking_bucket_empty", "viking_seers_tap", near = PEER_UP, radius = 8)
        useOnHeld("viking_bucket_5", "viking_jug_empty")
        expectCarrying("viking_bucket_2")
        useOnLoc("viking_jug_3", "viking_seers_drain", near = PEER_UP, radius = 8)
        useOnHeld("viking_bucket_2", "viking_jug_empty")
        expectCarrying("viking_jug_2")
        useOnLoc("viking_bucket_empty", "viking_seers_tap", near = PEER_UP, radius = 8)
        useOnHeld("viking_bucket_5", "viking_jug_2")
        expectCarrying("viking_bucket_4")
        useOnLoc("viking_bucket_4", "viking_seer_chest_closed_scales", near = PEER_UP, radius = 8)
        expectCarrying("viking_airtight_vase")
        // The sealed vase of water freezes round the key; the range thaws it.
        useOnLoc("viking_airtight_vase", "viking_seers_tap", near = PEER_UP, radius = 8)
        useOnHeld("viking_vase_lid", "viking_airtight_vase_water")
        expectCarrying("viking_airtight_vase_with_lid_water")
        useOnLoc(
            "viking_airtight_vase_with_lid_water",
            "viking_small_table_frozen",
            near = CoordGrid(2638, 3665, UP),
            radius = 3,
        )
        expectCarrying("viking_key_in_ice")
        useOnLoc("viking_key_in_ice", "viking_seer_range", near = PEER_UP, radius = 8)
        expectCarrying("viking_key")
        // Downstairs, out by the back door (the runner approaches it from the south: inside).
        locOp("viking_seers_door2", "Open", near = MURAL, radius = 8, expectDialogue = true)
        expectNotCarrying("viking_key")
    }

    /** Thorvald the Warrior: down his ladder empty-handed, Koschei beaten three times. */
    private fun PlaythroughBuilder.warriorTrial() {
        talk("viking_thorvald", options = listOf("Yes"))
        // Peer's spell banked everything: nothing forbidden is carried.
        locOp("viking_warrior_ladder", "Climb-down", near = THORVALD_LADDER)
        // The fights are combat: each form's kill is published (the next form spawns on it).
        npcKilled("viking_enemy1")
        npcKilled("viking_enemy2")
        npcKilled("viking_enemy3")
        talk("viking_thorvald")
    }

    /** "Ask about the Merchant's trial" on a link of Sigmund's chain. */
    private fun PlaythroughBuilder.merchant(
        npc: String,
        at: CoordGrid? = null,
        options: List<String> = listOf(MERCHANT),
    ) {
        talk(npc, at = at, options = options)
    }

    private fun PlaythroughBuilder.handBack(npc: String, gives: String, gets: String) {
        merchant(npc)
        expectNotCarrying(gives)
        expectCarrying(gets)
    }

    private companion object {
        const val STARTED = 1
        const val MERCHANT = "Ask about the Merchant's trial"

        /** Peer's upper floor (its map level is resolved at runtime by FtPeer; 1 assumed). */
        const val UP = 2 // Peer's upstairs (map level 2)

        val BRUNDT = coords("0_41_57_35_22")
        val SIGMUND = coords("0_41_57_15_33")
        val SAILOR = coords("0_41_57_5_45")
        val OLAF = coords("0_41_57_49_36")
        val YRSA = coords("0_41_57_0_26")
        val SIGLI = coords("0_41_57_36_1")
        val SKULGRIMEN = coords("0_41_57_41_45")
        val FISHERMAN = coords("0_41_57_18_51")
        val SWENSEN = coords("0_41_57_23_12")
        val PEER = coords("0_41_57_10_20")
        val THORVALD = coords("0_41_57_42_45")
        val MANNI = coords("0_41_57_35_26")
        val THORA = coords("0_41_57_35_25")
        val ASKELADDEN = coords("0_41_57_34_12")
        val LALLI = coords("0_43_56_20_38")
        val WORKMAN = coords("0_41_56_30_9")
        val POISON_SALESMAN = coords("0_42_54_6_38")

        /** Wiki maps. */
        val SWAYING_TREE = CoordGrid(2739, 3639, 0)
        val LALLI_STEW = CoordGrid(2772, 3623, 0)
        val STRANGE_ALTAR = CoordGrid(2626, 3598, 0)
        val PIPE = CoordGrid(2663, 3674, 0)
        val SEERS_WHEEL = CoordGrid(2711, 3471, 1)
        val MURAL = CoordGrid(2634, 3663, 0)
        val PEER_UP = CoordGrid(2634, 3663, UP)

        /** The longhall stage, by the backstage door (FtOlaf.STAGE). */
        val STAGE = CoordGrid(2664, 3683, 0)
        /** Swensen's house, by the ladder down (FtSwensen.HOUSE). */
        val SWENSEN_HOUSE = CoordGrid(2645, 3657, 0)
        /** Thorvald's hut ladder (FtThorvald.TOP). */
        val THORVALD_LADDER = CoordGrid(2668, 3694, 0)

        /** FtSwensen.PATH: the entrance room, the room each correct portal leads to, the exit. */
        val MAZE_ROOMS =
            listOf(
                CoordGrid(2631, 10005, 0),
                CoordGrid(2642, 10015, 0),
                CoordGrid(2653, 10004, 0),
                CoordGrid(2665, 10015, 0),
                CoordGrid(2630, 10026, 0),
                CoordGrid(2653, 10037, 0),
                CoordGrid(2666, 10026, 0),
                CoordGrid(2665, 10037, 0),
            )
    }
}
