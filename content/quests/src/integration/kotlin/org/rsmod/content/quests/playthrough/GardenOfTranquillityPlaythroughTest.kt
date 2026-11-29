package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain.Companion.CREATURE_OF_FENKENSTRAIN
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.gardenoftranquillity.GardenOfTranquillity
import org.rsmod.content.quests.gardenoftranquillity.GotqGardeners
import org.rsmod.content.quests.gardenoftranquillity.GotqStatues
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingClock
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.farming.Seedlings

/**
 * Garden of Tranquillity, one step per OSRS Wiki Quick guide step, through the real farming
 * patches (raked, planted and grown by the farming module; growth time is skipped with the farming
 * clock, [FarmingClock.skewMinutes]) and the quest's trolley, cutscenes and garden.
 *
 * Interruptions: each hand-in is first closed part-way (nothing handed over, the re-talk works).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GardenOfTranquillityPlaythroughTest {
    @Test
    fun GameTestState.`garden of tranquillity playthrough`() = withFarmingClock {
        runPlaythrough(
            playthrough(GOTQ, *SCRIPTS) {
                setLevel("farming", 25)
                completeOtherQuest(CREATURE_OF_FENKENSTRAIN)
                give("ring_of_charos")
                wear("ring_of_charos")

                // Starting out: Ellamaria (closed once before she hands over the list).
                talkAndClose("queen_ellamaria", closeAfter = 2, at = QUEEN)
                expectState(0)
                expectNotCarrying("garden_list")
                talk("queen_ellamaria", options = listOf("Yes."))
                expectState(10)
                expectCarrying("garden_list")
                relog()

                // The Wise Old Man and the diplomacy test (closed once mid-story).
                talkAndClose("wom_multi", closeAfter = 3, options = listOf(WOM_GUIDANCE), at = WOM)
                expectState(10)
                talk("wom_multi", options = listOf(WOM_GUIDANCE) + QUIZ + listOf("Thanks for your help, wise old man."))
                expectState(20)
                relog()

                give("rake")
                give("dibber")
                give("spade")
                give("secateurs")
                give("watering_can_8")
                give("gardening_trowel")

                // Lyra: onions in her allotment.
                talk("lyra", at = LYRA, options = LYRA_CHARM)
                expectVarbit("garden_lyra_varbit", 1)
                rake("farming_veg_patch_7", LYRA_PATCH)
                give("onion_seed", 3)
                useOnLoc("onion_seed", "farming_veg_patch_7", near = LYRA_PATCH)
                expectVarbit("garden_patch_7_varbit", 1)
                grow(45)
                talkAndClose("lyra", closeAfter = 1)
                expectNotCarrying("garden_orchid_pink_seed")
                talk("lyra")
                expectCarrying("garden_orchid_pink_seed", 3)
                expectCarrying("garden_orchid_yellow_seed", 3)
                expectVarbit("garden_lyra_varbit", 2)

                // Kragen: cabbages in his allotment.
                talk("kragen", at = KRAGEN, options = KRAGEN_CHARM)
                expectVarbit("garden_kragen_varbit", 1)
                rake("farming_veg_patch_5", KRAGEN_PATCH)
                give("cabbage_seed", 3)
                useOnLoc("cabbage_seed", "farming_veg_patch_5", near = KRAGEN_PATCH)
                expectVarbit("garden_kragen_patch_5_varbit", 1)
                grow(45)
                talkAndClose("kragen", closeAfter = 1, options = listOf(KRAGEN_GROWN))
                expectNotCarrying("garden_snowdrop_seed")
                talk("kragen", options = listOf(KRAGEN_GROWN))
                expectCarrying("garden_snowdrop_seed", 4)

                // Elstan: marigolds in his flower patch, harvested and handed in.
                talk("elstan", at = ELSTAN, options = ELSTAN_CHARM)
                expectVarbit("garden_elstan_varbit", 1)
                rake("farming_flower_patch_1", ELSTAN_PATCH)
                give("marigold_seed")
                useOnLoc("marigold_seed", "farming_flower_patch_1", near = ELSTAN_PATCH)
                expectVarbit("garden_elstan_varbit", 2)
                grow(25)
                // Harvested (noted if the player has noted gathering on: Elstan takes either).
                locOp("farming_flower_patch_1", "Pick", near = ELSTAN_PATCH)
                talkAndClose("elstan", closeAfter = 1, options = listOf(ELSTAN_HANDIN))
                expectVarbit("garden_elstan_varbit", 2)
                expectNotCarrying("garden_delphinium_seed")
                talk("elstan", options = listOf(ELSTAN_HANDIN))
                expectVarbit("garden_elstan_varbit", 3)
                expectCarrying("garden_delphinium_seed", 4)
                relog()

                // Dantaera and the White Tree on Ice Mountain.
                talk("dantaera", at = DANTAERA, options = DANTAERA_CHARM)
                expectVarbit("garden_dantaera_varbit", 1)
                useOnLoc("secateurs", "garden_white_tree_dead", near = WHITE_TREE, expectDialogue = true)
                expectCarrying("garden_white_tree_shoot")
                give("plantpot_compost")
                useOnHeld("garden_white_tree_shoot", "plantpot_compost")
                useOnHeld("watering_can_8", "garden_white_tree_plantpot_shoot")
                expectCarrying("garden_white_tree_plantpot_shoot_watered")
                grow(6)
                expectCarrying("garden_white_tree_plantpot_sapling")

                // Brother Althric: the ring down the Edgeville well, the roses, the ring fished out.
                talk("brother_althric", at = ALTHRIC, options = listOf("[Charm] These are the most beautiful rosebushes I've ever seen."))
                expectVarbit("garden_althric_varbit", 1)
                unequip("ring_of_charos_unlocked")
                useOnLoc("ring_of_charos_unlocked", "well", near = WELL, expectDialogue = true)
                expectVarbit("garden_ring_in_well_varbit", 1)
                expectNotCarrying("ring_of_charos_unlocked")
                locOp("garden_roses_red", "Take-seed", near = ROSES_RED, expectDialogue = true)
                locOp("garden_roses_white", "Take-seed", near = ROSES_WHITE, expectDialogue = true)
                locOp("garden_roses_pink", "Take-seed", near = ROSES_PINK, expectDialogue = true)
                expectCarrying("garden_rosebush_seed_red", 4)
                expectCarrying("garden_rosebush_seed_white", 4)
                expectCarrying("garden_rosebush_seed_pink", 4)
                give("fishing_rod")
                // The ring comes up within four casts; later casts find nothing (a line, no ring).
                repeat(4) { useOnLoc("fishing_rod", "well", near = WELL, expectDialogue = true) }
                expectVarbit("garden_ring_in_well_varbit", 0)
                expectCarrying("ring_of_charos_unlocked")
                wear("ring_of_charos_unlocked")

                // Bernald's vines and Alain's stronger plant cure.
                talk("bernald", at = BERNALD, options = listOf("[Charm] But it is the only way that these vines will be cured.", "I accept the deal."))
                expectVarbit("garden_bernald_varbit", 1)
                give("plant_cure", 2)
                useOnLoc("plant_cure", "garden_burthorpe_vines", near = VINES, expectDialogue = true)
                expectVarbit("garden_bernald_varbit", 2)
                talk("bernald")
                expectVarbit("garden_bernald_varbit", 3)
                talk("farming_gardener_tree_1", at = ALAIN, options = listOf("I need to ask you about strong plant cures.", "Are you sure there's nothing you can suggest?"))
                give("hammer")
                give("blankrune")
                give("pestle_and_mortar")
                useOnHeld("hammer", "blankrune", expectDialogue = true)
                useOnHeld("pestle_and_mortar", "rune_shards", expectDialogue = true)
                useOnHeld("rune_dust", "plant_cure", expectDialogue = true)
                expectCarrying("plant_cure_strong")
                useOnLoc("plant_cure_strong", "garden_burthorpe_vines", near = VINES, expectDialogue = true)
                expectVarbit("garden_bernald_varbit", 4)
                talkAndClose("bernald", closeAfter = 1)
                expectNotCarrying("garden_vine_seed")
                talk("bernald")
                expectCarrying("garden_vine_seed", 4)
                relog()

                // The statues: Ellamaria's trolley, the king from Lumbridge.
                talk("queen_ellamaria", options = listOf("How am I supposed to move statues all the way here?"))
                expectCarrying("garden_trolley_obj")
                useOnLoc("garden_trolley_obj", "garden_lumbridge_statue", near = LUMBRIDGE_STATUE)
                expectVarbit("garden_king_statue_varbit", 1)
                // Real collision: east to x 3236 (the river starts at 3243), north onto the
                // bridge (z 3226), then east across it (x 3237-3254).
                npcOpFrom("garden_trolley", "Big-push", dx = -1, dz = 0)
                npcOpFrom("garden_trolley", "Push", dx = -1, dz = 0)
                repeat(2) { npcOpFrom("garden_trolley", "Big-push", dx = 0, dz = -1) }
                repeat(4) { npcOpFrom("garden_trolley", "Big-push", dx = -1, dz = 0) }
                expectNear(BACKYARD, radius = 2)
                // South through the archway (x 3230), then east to the north-eastern plinth.
                npcOpFrom("garden_trolley", "Big-push", dx = 0, dz = 1)
                repeat(2) { npcOpFrom("garden_trolley", "Push", dx = 0, dz = 1) }
                // Pull it one square east (you step back), then push it one more.
                npcOpFrom("garden_trolley", "Pull", dx = 1, dz = 0)
                npcOpFrom("garden_trolley", "Push", dx = -1, dz = 0)
                npcOpFrom("garden_trolley", "Place", dx = 0, dz = 1, expectDialogue = true)
                expectVarbit("garden_king_statue_varbit", 2)
                expectCarrying("garden_trolley_obj")

                // Saradomin from Falador square (Billy and Bob's cutscene), out of the north gate.
                useOnLoc("garden_trolley_obj", "falador_statue_saradomin", near = FALADOR_STATUE, expectDialogue = true)
                expectVarbit("garden_saradomin_statue_varbit", 1)
                expectVarbit("garden_cutscene_billybob", 1)
                repeat(4) { npcOpFrom("garden_trolley", "Big-push", dx = 0, dz = -1) }
                expectNear(BACKYARD, radius = 2)
                npcOpFrom("garden_trolley", "Big-push", dx = 0, dz = 1)
                repeat(6) { npcOpFrom("garden_trolley", "Push", dx = 0, dz = 1) }
                npcOpFrom("garden_trolley", "Push", dx = -1, dz = 0)
                // Still five squares short: "You need to move the trolley next to a plinth...".
                npcOpFrom("garden_trolley", "Place", dx = 0, dz = 1, expectDialogue = true)
                expectVarbit("garden_saradomin_statue_varbit", 1)
                repeat(4) { npcOpFrom("garden_trolley", "Push", dx = 0, dz = 1) }
                npcOpFrom("garden_trolley", "Place", dx = 0, dz = 1, expectDialogue = true)
                expectVarbit("garden_saradomin_statue_varbit", 2)
                relog()

                // Gardening: compost in the plant pots, rake, plant everything, let it grow.
                give("bucket_compost", 2)
                useOnLoc("bucket_compost", "garden_orchid_pink_patch", near = ORCHID_PINK)
                useOnLoc("bucket_compost", "garden_orchid_yellow_patch", near = ORCHID_YELLOW)
                expectVarbit("garden_orchids_pink_varbit", 1)
                for ((patch, near) in WEEDY_PATCHES) rake(patch, near)
                for ((seed, patch, near) in PLANTINGS) useOnLoc(seed, patch, near = near, expectDialogue = true)
                useOnLoc("garden_white_tree_plantpot_sapling", "garden_white_tree_patch", near = WHITE_TREE_PATCH)
                expectVarbit("garden_white_tree_varbit", 4)
                // Not grown yet: Ellamaria lists what isn't finished.
                talk("queen_ellamaria")
                expectState(20)
                grow(40)
                talkAndClose("queen_ellamaria", closeAfter = 2)
                expectState(20)
                talk("queen_ellamaria")
                expectState(50)
                expectVarbit("garden_snowdrops_varbit", 7)
                expectVarbit("garden_white_tree_varbit", 8)
                relog()

                // King Roald, charmed into the garden: the tour and the reward.
                talkAndClose("king_roald", closeAfter = 1, at = ROALD)
                expectState(50)
                talk("king_roald", options = ROALD_CHARM)
                expectComplete()
                expectCarrying("supercompost_potion_4")
                expectCarrying("guam_seed", 5)
                expectVarbit("garden_white_tree_varbit", 12)
            }
        )
    }

    /** Wiki requirements: 25 Farming (not boostable) and Creature of Fenkenstrain. */
    @Test
    fun GameTestState.`garden of tranquillity needs 25 farming`() =
        runPlaythrough(
            playthrough(GOTQ, *SCRIPTS) {
                setLevel("farming", 24)
                completeOtherQuest(CREATURE_OF_FENKENSTRAIN)
                talk("queen_ellamaria", at = QUEEN)
                expectState(0)
                expectNotCarrying("garden_list")
            }
        )

    @Test
    fun GameTestState.`garden of tranquillity needs creature of fenkenstrain`() =
        runPlaythrough(
            playthrough(GOTQ, *SCRIPTS) {
                setLevel("farming", 25)
                talk("queen_ellamaria", at = QUEEN)
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`garden of tranquillity starts at the requirements`() =
        runPlaythrough(
            playthrough(GOTQ, *SCRIPTS) {
                setLevel("farming", 25)
                completeOtherQuest(CREATURE_OF_FENKENSTRAIN)
                talk("queen_ellamaria", at = QUEEN, options = listOf("No."))
                expectState(0)
                talk("queen_ellamaria", options = listOf("Yes."))
                expectState(10)
            }
        )

    /** A failed diplomacy test can be retaken (the Wise Old Man's "again" sections). */
    @Test
    fun GameTestState.`garden of tranquillity diplomacy retake`() =
        runPlaythrough(
            playthrough(GOTQ, *SCRIPTS) {
                setLevel("farming", 25)
                completeOtherQuest(CREATURE_OF_FENKENSTRAIN)
                give("ring_of_charos")
                talk("queen_ellamaria", at = QUEEN, options = listOf("Yes."))
                talk("wom_multi", at = WOM, options = listOf(WOM_GUIDANCE) + WRONG_QUIZ + listOf("Oh well, that's that I suppose."))
                expectState(18)
                expectCarrying("ring_of_charos")
                talk("wom_multi", options = listOf("Can I retake the diplomacy test?") + QUIZ)
                expectState(20)
                expectCarrying("ring_of_charos_unlocked")
            }
        )

    private inline fun withFarmingClock(block: () -> Unit) {
        try {
            block()
        } finally {
            FarmingClock.skewMinutes = 0
        }
    }

    private fun PlaythroughBuilder.grow(minutes: Int) {
        server("farming clock +$minutes min") { player ->
            FarmingClock.skewMinutes += minutes
            FarmingHooks.refresh(player)
        }
    }

    /**
     * Rakes a patch clear (3 weeds), then drops the weeds (they'd fill the inventory). The patch
     * visuals are refreshed first: the test relog() fires no login event, so farming's refresh
     * timer is gone after one (a real login restarts it).
     */
    private fun PlaythroughBuilder.rake(patch: String, near: org.rsmod.map.CoordGrid) {
        server("farming refresh") { player -> FarmingHooks.refresh(player) }
        // One click rakes all three weed stages (the rake re-ops itself until the patch is clear).
        locOp(patch, "Rake", near = near)
        server("drop the weeds") { player ->
            // Noted gathering (a player toggle) may have noted them.
            val raked = player.inv.indices.filter { player.inv[it]?.id in WEED_IDS }
            check(raked.isNotEmpty()) { "raking $patch gave no weeds" }
            for (slot in raked) player.inv[slot] = null
        }
    }

    private companion object {
        /** `GARDEN_OF_TRANQUILLITY` is internal to the quests module; the registry has it by name. */
        val GOTQ = BuiltQuests.all.single { it.name == "Garden of Tranquillity" }

        val SCRIPTS =
            arrayOf(
                GardenOfTranquillity::class,
                GotqGardeners::class,
                GotqStatues::class,
                Farming::class,
                Seedlings::class,
            )

        /** obj.sym `weeds` and `cert_weeds`. */
        val WEED_IDS = setOf(6055, 6056)

        val QUEEN = coords("0_50_54_29_21")
        val WOM = coords("0_48_50_17_54")
        val LYRA = coords("0_56_55_16_4")
        val KRAGEN = coords("0_41_52_43_47")
        val ELSTAN = coords("0_47_51_45_41")
        val DANTAERA = coords("0_43_54_58_8")
        val ALTHRIC = coords("0_47_54_44_49")
        val BERNALD = coords("0_45_55_39_16")
        val ALAIN = coords("0_45_53_57_47")
        val ROALD = coords("0_50_54_22_16")

        val LYRA_PATCH = org.rsmod.map.CoordGrid(3597, 3526, 0)
        val KRAGEN_PATCH = org.rsmod.map.CoordGrid(2662, 3378, 0)
        val ELSTAN_PATCH = org.rsmod.map.CoordGrid(3054, 3307, 0)
        val WHITE_TREE = org.rsmod.map.CoordGrid(3007, 3497, 0)
        val WELL = org.rsmod.map.CoordGrid(3084, 3502, 0)
        val ROSES_RED = org.rsmod.map.CoordGrid(3048, 3504, 0)
        val ROSES_WHITE = org.rsmod.map.CoordGrid(3055, 3504, 0)
        val ROSES_PINK = org.rsmod.map.CoordGrid(3051, 3506, 0)
        val VINES = org.rsmod.map.CoordGrid(2914, 3534, 0)
        val LUMBRIDGE_STATUE = org.rsmod.map.CoordGrid(3231, 3217, 0)
        val FALADOR_STATUE = org.rsmod.map.CoordGrid(2965, 3381, 0)
        val BACKYARD = org.rsmod.map.CoordGrid(3230, 3495, 0)
        val ORCHID_PINK = org.rsmod.map.CoordGrid(3229, 3486, 0)
        val ORCHID_YELLOW = org.rsmod.map.CoordGrid(3231, 3486, 0)
        val WHITE_TREE_PATCH = org.rsmod.map.CoordGrid(3230, 3475, 0)

        val WEEDY_PATCHES =
            listOf(
                "garden_delphinium_patch" to org.rsmod.map.CoordGrid(3227, 3476, 0),
                "garden_rosebush_patch_white" to org.rsmod.map.CoordGrid(3232, 3472, 0),
                "garden_rosebush_patch_red" to org.rsmod.map.CoordGrid(3229, 3472, 0),
                "garden_rosebush_patch_pink" to org.rsmod.map.CoordGrid(3227, 3472, 0),
                "garden_white_tree_patch" to WHITE_TREE_PATCH,
                "garden_snowdrop_patch" to org.rsmod.map.CoordGrid(3232, 3481, 0),
                "garden_vine_patch" to org.rsmod.map.CoordGrid(3227, 3484, 0),
            )

        val PLANTINGS =
            listOf(
                Triple("garden_delphinium_seed", "garden_delphinium_patch", org.rsmod.map.CoordGrid(3227, 3476, 0)),
                Triple("garden_rosebush_seed_white", "garden_rosebush_patch_white", org.rsmod.map.CoordGrid(3232, 3472, 0)),
                Triple("garden_rosebush_seed_red", "garden_rosebush_patch_red", org.rsmod.map.CoordGrid(3229, 3472, 0)),
                Triple("garden_rosebush_seed_pink", "garden_rosebush_patch_pink", org.rsmod.map.CoordGrid(3227, 3472, 0)),
                Triple("garden_orchid_pink_seed", "garden_orchid_pink_patch", ORCHID_PINK),
                Triple("garden_orchid_yellow_seed", "garden_orchid_yellow_patch", ORCHID_YELLOW),
                Triple("garden_snowdrop_seed", "garden_snowdrop_patch", org.rsmod.map.CoordGrid(3232, 3481, 0)),
                Triple("garden_vine_seed", "garden_vine_patch", org.rsmod.map.CoordGrid(3227, 3484, 0)),
            )

        const val WOM_GUIDANCE = "Queen Ellamaria has sent me to seek your guidance."

        /** Wiki: the diplomatic answers (any answer to the 7th). */
        val QUIZ =
            listOf(
                "Show them a range of colours so that they can come to a compromise.",
                "Take his generous gift even though you have no need for it.",
                "It's absolutely, unquestionably the most interesting thing I've ever done!",
                "Put on the silly helmet and jump into the cannon.",
                "You of course Pkmaster0036, no one could ever challenge your greatness!",
                "Ask me nicely and I might consider it.",
                "No, especially not that wise old man, who doesn't look at all suspicious.",
            )

        val WRONG_QUIZ = listOf("Kill them both and steal their bronze spears.") + QUIZ.drop(1)

        val LYRA_CHARM =
            listOf(
                "Do you have any orchid seeds to spare?",
                "[Charm] Yes, I was wondering about that.",
                "[Charm] Times must be very hard for you.",
                "[Charm] Whatever you've done, I'm sure you had just cause.",
                "[Charm] And what is the nature of this fee that you pay?",
                "[Charm] If not yours, then whose blood are you offering?",
                "[Charm] How can you deal with so much guilt?",
                "That's a deal - I'll grow a patch of onions for you.",
            )

        val KRAGEN_CHARM =
            listOf(
                "Do you have any snowdrop seeds to spare?",
                "[Charm] You seem to be a little irritable, my friend.",
                "[Charm] I don't like to see a fellow human being so upset.",
                "[Charm] So what ails you, my friend?",
                "[Charm] Well, is there anything I can do for you?",
                "[Charm] So what can I do for you?",
                "That's a deal - I'll let you know when your cabbages are ready.",
            )
        const val KRAGEN_GROWN = "Okay, I've grown those cabbages like you asked."

        val ELSTAN_CHARM =
            listOf(
                "Do you have any delphinium seeds to spare?",
                "[Charm] That is why I have come to an expert for advice.",
                "[Charm] Not just AN expert, Elstan - they say you are THE expert.",
                "[Charm] Oh no, I love listening to gardening stories...",
                "[Charm] Millions? Ah, just what I wanted to hear...",
                "Okay, I'll grow you some marigolds.",
            )
        const val ELSTAN_HANDIN = "I have those marigolds for you."

        val DANTAERA_CHARM =
            listOf(
                "Do you know how I could grow a White Tree?",
                "[Charm] I think that there is something that you are not telling me.",
                "[Charm] A secret is a dreadful burden to have to keep to yourself.",
                "[Charm] Unless you allow me to do this she will die anyway.",
            )

        val ROALD_CHARM =
            listOf(
                "Would you like to follow me for a minute?",
                "[Charm] Of course, your majesty - please forgive me.",
                "[Charm] The Queen asked me to bring you.",
            )
    }
}
