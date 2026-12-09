package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.events.PlayEmote
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.DialogueVariants
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.content.quests.playthrough.LunarDreamTestScript
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid

/**
 * Lunar Diplomacy on the shared spec harness, state 0 to complete (190), in Quest Helper order: the
 * seal from Brundt, Lokar's ship and the jinx (Captain Bentley's crew, the five symbols with the
 * emerald lantern), Lunar Isle (the Oneiromancer, Baba Yaga's waking sleep vial, the Lunar staff at
 * the four altars, the eight pieces of the suit), then the dream (brazier, kindling, the Ethereal
 * Being, the built trials, Me) and the report to the Oneiromancer.
 *
 * Travel is not under test: the plain runner puts the player beside each npc / loc, so the
 * galleon's stairs (generic travel, LadderFallback is not loaded here), the trips to the runes
 * altars and the Rellekka smithy are not clicked. The dream steps are the focused Lunar*
 * playthroughs' own sequences and pins, chained through the spring platforms from the centre.
 *
 * Bought / gathered items not under test are given (a working bullseye lantern: the spec does not
 * wire the lantern frame's lamp oil; herbs, coins, tools, the Lost City dramen staff).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarDiplomacySpecPlaythroughTest {
    @Test
    fun GameTestState.`lunar diplomacy spec playthrough`() =
        runSpecPlaythrough(
            "lunar_diplomacy",
            LUNAR_DIPLOMACY,
            LunarDiplomacy::class,
            SpadeDig::class,
            LunarDreamTestScript::class,
        ) { spec ->
            // Wiki: logging out in the dream wakes you by the brazier.
            expectLoginRelocation(
                1720..1845,
                5050..5120,
                WAKE,
                "Wiki: logging out wakes you",
                level = 2,
            )
            // [requirements]: the start rule checks them.
            completeOtherQuest(FREMENNIK_TRIALS)
            completeOtherQuest(LOST_CITY)
            completeOtherQuest(RUNE_MYSTERIES)
            completeOtherQuest(SHILO_VILLAGE)
            completeOtherQuest(JUNGLE_POTION)
            completeOtherQuest(DRUIDIC_RITUAL)
            setLevel("herblore", 5)
            setLevel("crafting", 61)
            setLevel("firemaking", 49)
            setLevel("woodcutting", 55)
            setLevel("mining", 60) // LunarIsleHooks: the lunar ore needs 60
            setLevel("smithing", 99)
            setLevel("defence", 99) // the Lunar gear's wear levels
            setLevel("magic", 99)

            // Start: lunar_fremennik_pirate (Quick guide step 1).
            talk(
                "lunar_fremennik_pirate",
                at = spec.npcAt("lunar_fremennik_pirate_by_pirateship"),
                options =
                    listOf(
                        "You've been away from these parts a while?",
                        "Why did you leave?",
                        "Yes.",
                    ),
            )
            expectState(10)

            // 10: Brundt's Seal of Passage (kept in the backpack all quest: SealCheck).
            talk(
                "viking_brundt_child",
                at = spec.npcAt("viking_brundt_child"),
                options = listOf("Ask about a Seal of Passage."),
            )
            expectState(20)
            expectCarrying("lunar_seal_of_passage")

            // 20: Lokar sails you to Pirates' Cove.
            talk(
                "lunar_fremennik_pirate",
                at = spec.npcAt("lunar_fremennik_pirate_by_pirateship"),
                options = listOf("Arrr! Yar! Let's be on our way, yar!"),
            )
            expectState(30)
            expectNear(CoordGrid(2213, 3794, 0), radius = 2)

            // 30 -> 100: the jinx, crewmember by crewmember.
            talk(
                CAPTAIN,
                at = spec.npcAt(CAPTAIN),
                options = listOf("Can we sail to Lunar Isle now?"),
            )
            expectState(40)
            talk(NAVIGATOR, at = spec.npcAt(NAVIGATOR))
            expectState(45)
            talk(
                CAPTAIN,
                at = spec.npcAt(CAPTAIN),
                options = listOf("Perhaps it's the Navigator's fault?"),
            )
            expectState(50)
            talk(NAVIGATOR, at = spec.npcAt(NAVIGATOR))
            expectState(60)
            talk("lunar_pirate_lookout", at = spec.npcAt("lunar_pirate_lookout"))
            expectState(70)
            talk("lunar_pirate_cook", at = spec.npcAt("lunar_pirate_cook"))
            expectState(80)
            talk("lunar_pirate_generic_pirate_9", at = spec.npcAt("lunar_pirate_generic_pirate_9"))
            expectState(90)
            talk("lunar_pirate_first_mate", at = spec.npcAt("lunar_pirate_first_mate"))
            expectState(100)

            // 100: the Cabin boy's emerald lens and lantern frame.
            give("bullseye_lantern_unlit") // a working bullseye lantern (bought / crafted)
            give("tinderbox")
            // GAP: no galleon spawn of the Cabin boy in world-spawns (only Lunar Isle,
            // 2087,3924): staged on the top deck at Quest Helper's tile.
            talk(CABIN_BOY, at = CABIN_BOY_SHIP, scripted = true)
            expectState(110)
            expectCarrying("bullseye_lantern_lens_lunar_quest")
            expectCarrying("bullseye_lantern_nolens")

            // 110: the emerald lantern, lit; the five symbols in Quest Helper's order (2 each).
            useOnHeld("bullseye_lantern_lens_lunar_quest", "bullseye_lantern_unlit")
            expectCarrying("bullseye_lantern_unlit_lunar_quest")
            useOnHeld("tinderbox", "bullseye_lantern_unlit_lunar_quest")
            expectCarrying(LIT_LANTERN)
            rubOut("quest_lunar_sack_pile_symbol_multi", CoordGrid(2226, 3790, 0))
            expectState(112)
            rubOut("quest_lunar_support_symbol_multi", CoordGrid(2224, 3793, 0))
            expectState(114)
            rubOut("quest_lunar_chest_symbol_multi", CoordGrid(2223, 3811, 0))
            expectState(116)
            rubOut("quest_lunar_wallchart_symbol_multi", CoordGrid(2222, 3790, 2))
            expectState(118)
            rubOut("quest_lunar_cannon_symbol_multi", CoordGrid(2227, 3785, 3))
            expectState(120)

            // 120: Bentley sets sail; the pier, then walking into the town is 130.
            talk(CAPTAIN, at = spec.npcAt(CAPTAIN))
            expectState(125)
            expectNear(CoordGrid(2130, 3895, 2), radius = 2)
            standAt(TOWN) // Quest Helper "Enter the town on Lunar Isle"
            idle(4) // LunarIsleHooks' town check runs every 2 ticks
            expectState(130)

            // 130: the Oneiromancer; 135: Baba Yaga's special vial.
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER))
            expectState(135)
            talk(
                "lunar_moonclan_baba_yaga",
                at = spec.npcAt("lunar_moonclan_baba_yaga"),
                options = listOf("The Oneiromancer told me you may be able to help..."),
            )
            expectState(140)
            expectCarrying("lunar_moonclan_liminal_vial_empty")

            // 140: the waking sleep vial: water, guam, marrentill, a ground Suqah tooth.
            useOnLoc(
                "lunar_moonclan_liminal_vial_empty",
                "lunar_moonclan_sink",
                near = CoordGrid(2090, 3922, 0),
            )
            expectCarrying("lunar_moonclan_liminal_vial_water")
            give("guam_leaf")
            give("marentill")
            useOnHeld("guam_leaf", "lunar_moonclan_liminal_vial_water")
            expectCarrying("lunar_moonclan_liminal_guam")
            useOnHeld("marentill", "lunar_moonclan_liminal_guam")
            expectCarrying("lunar_moonclan_liminal_guammarr")
            // The Suqah: the tooth, and the four hides for the suit (picked up as they drop).
            kill("lunar_suqka", at = SUQAH_1)
            pickUp("suqka_tooth", near = SUQAH_1)
            pickUp("suqka_hide_untanned", near = SUQAH_1)
            kill("lunar_suqka2", at = SUQAH_2)
            pickUp("suqka_hide_untanned", near = SUQAH_2)
            kill("lunar_suqka3", at = SUQAH_3)
            pickUp("suqka_hide_untanned", near = SUQAH_3)
            kill("lunar_suqka4", at = SUQAH_4)
            pickUp("suqka_hide_untanned", near = SUQAH_4)
            expectCarrying("suqka_tooth")
            expectCarrying("suqka_hide_untanned", 4)
            give("pestle_and_mortar")
            useOnHeld("suqka_tooth", "pestle_and_mortar")
            expectCarrying("lunar_groundtooth")
            useOnHeld("lunar_groundtooth", "lunar_moonclan_liminal_guammarr")
            expectCarrying("lunar_moonclan_liminal_vial_full")
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER))
            expectState(145)
            expectNotCarrying("lunar_moonclan_liminal_vial_full")

            // 145: the dramen staff on the air, fire, water and earth altars (Wiki order).
            give("dramen_staff") // Lost City's reward (a requirement)
            standAt(CoordGrid(2843, 4831, 0), teleport = true) // inside the Air temple (talisman)
            useOnLoc("dramen_staff", "air_altar", near = CoordGrid(2843, 4833, 0), radius = 4)
            expectCarrying("dramen_staff_air")
            standAt(CoordGrid(2585, 4836, 0), teleport = true) // the Fire temple
            useOnLoc("dramen_staff_air", "fire_altar", near = CoordGrid(2584, 4837, 0), radius = 4)
            expectCarrying("dramen_staff_fire")
            standAt(CoordGrid(2716, 4834, 0), teleport = true) // the Water temple
            useOnLoc(
                "dramen_staff_fire",
                "water_altar",
                near = CoordGrid(2715, 4835, 0),
                radius = 4,
            )
            expectCarrying("dramen_staff_water")
            standAt(CoordGrid(2658, 4838, 0), teleport = true) // the Earth temple
            useOnLoc(
                "dramen_staff_water",
                "earth_altar",
                near = CoordGrid(2657, 4840, 0),
                radius = 4,
            )
            expectCarrying("lunar_moonclan_liminal_staff")
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER), options = SUIT_MENU)
            expectState(155)
            expectNotCarrying("lunar_moonclan_liminal_staff")

            // 155: the suit. Torso, legs, gloves, boots: Rimae tans the hides, then needle +
            // thread.
            give("coins", 400)
            give("needle")
            give("thread")
            talk(
                "lunar_moonclan_monk5",
                at = spec.npcAt("lunar_moonclan_monk5"),
                options = listOf("You know the ceremonial clothes?", "That seems like a fair deal."),
            )
            expectCarrying("suqka_hide", 4)
            expectNotCarrying("suqka_hide_untanned")
            for (piece in listOf("Torso", "Legs", "Gloves", "Boots")) {
                useOnHeld("needle", "suqka_hide", options = listOf(piece), expectDialogue = true)
            }
            expectCarrying("lunar_torso")
            expectCarrying("lunar_legs")
            expectCarrying("lunar_gloves")
            expectCarrying("lunar_boots")

            // The cape: Pauline Polaris' alias (the first of the Wiki's three random chats).
            server("first alias variant") { DialogueVariants.fixed = 0 }
            talk(
                "lunar_moonclan_monk1",
                at = spec.npcAt("lunar_moonclan_monk1"),
                options = listOf("Pauline?", "Jane Blud-Hagic-Maid"),
            )
            server("random variants again") { DialogueVariants.fixed = null }
            expectCarrying("lunar_cape")

            // The amulet: Meteora's tiara from a Suqah.
            talk("lunar_moonclan_monk2", at = spec.npcAt("lunar_moonclan_monk2"))
            expectVarbit("lunar_monk_amulet_intro", 1)
            kill("lunar_suqka6", at = SUQAH_6)
            pickUp("lunar_tiara", near = SUQAH_6)
            talk("lunar_moonclan_monk2", at = spec.npcAt("lunar_moonclan_monk2"))
            expectNotCarrying("lunar_tiara")
            expectCarrying("lunar_amulet")

            // The ring: Selene's riddle, then dig on the blue flowers.
            talk(
                "lunar_moonclan_monk4",
                at = spec.npcAt("lunar_moonclan_monk4"),
                options = listOf("I'm looking for a ring."),
            )
            expectVarbit("lunar_monk_ring_intro", 1)
            give("spade")
            standAt(RING_SPOT)
            heldOp("spade", "Dig", expectDialogue = true)
            expectCarrying("lunar_ring")

            // The helm: lunar ore from the mine, a bar at a furnace, the helm on an anvil.
            give("bronze_pickaxe")
            give("hammer")
            standAt(CoordGrid(2330, 10351, 2), teleport = true) // down the mine's slanted ladder
            locOp("lunar_mine_stalagmite_small", "Mine", near = CoordGrid(2331, 10328, 2))
            expectCarrying("quest_lunar_magic_ore")
            // No furnace or anvil on Lunar Isle: the Rellekka smithy (the trip is not under test).
            standAt(CoordGrid(2618, 3664, 0), teleport = true)
            useOnLoc("quest_lunar_magic_ore", "viking_furnace", near = CoordGrid(2616, 3666, 0))
            expectCarrying("quest_lunar_magic_bar")
            useOnLoc("quest_lunar_magic_bar", "viking_anvil", near = CoordGrid(2620, 3663, 0))
            expectCarrying("lunar_helmet")

            // The hand-in: every piece at once (the menu first), then the 11 items back (160).
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER), options = SUIT_MENU)
            expectState(155)
            expectVarbit("lunar_pt2_oneiro_given_helm", 1)
            expectVarbit("lunar_pt2_oneiro_given_ring", 1)
            expectNotCarrying("lunar_torso")
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER))
            expectState(160)
            for (gear in GEAR) expectCarrying(gear)
            expectCarrying("lunar_moonclan_kindling")
            expectCarrying("lunar_moonclan_liminal_vial_full")

            // 160: the soaked kindling, the full gear, the lit brazier -> the dream (165).
            useOnHeld("lunar_moonclan_liminal_vial_full", "lunar_moonclan_kindling")
            expectCarrying("lunar_moonclan_kindling_soaked")
            for (gear in GEAR) wear(gear)
            // The tools are done with: drop them so the logging race has its 20 free slots.
            for (tool in TOOLS) heldOp(tool, "Drop")
            useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER)
            expectVarbit("lunar_brazier_lit", 1)
            useOnLoc(
                "lunar_moonclan_kindling_soaked",
                "lunar_moonclan_brazier_multi",
                near = BRAZIER,
                expectDialogue = true,
            )
            expectState(165)
            expectNotCarrying("lunar_moonclan_kindling_soaked")
            expectNear(DREAM_ARRIVAL, radius = 2, walkable = true)
            talk(BEING, at = BEING_AT, scripted = true)
            expectState(170)

            // 170: the trials (LunarNumbersPlaythroughTest's sequence and pins).
            numbersTrial()
            talk(BEING, at = BEING_AT, scripted = true) // the lesson
            expectVarbit("lunar_spoken_centre", 0)
            clearPins()

            // LunarTreesPlaythroughTest: seal, lantern, frame, tinderbox + 3 bones + the axe
            // leave exactly 20 free slots.
            give("bones", 3)
            locOp("quest_lunar_spring_tree_multi", "Step-on", near = TREES_CENTRE, radius = 2)
            expectNear(CoordGrid(1767, 5112, 2), radius = 2)
            talk(
                "lunar_moon_dream_trees_game_man",
                at = PERCEPTIVE,
                options = listOf("Ok, let's go!"),
                scripted = true,
            )
            expectCarrying("bronze_axe")
            expectVarbit("lunar_tree_playing", 1)
            locOp("lunar_dream_dream_tree", "Chop", near = OWN_TREE)
            expectCarrying("lunar_dream_logs", 20)
            locOp("lunar_dream_logplay_multi", "Deposit", near = OWN_PILE, expectDialogue = true)
            expectVarbit("lunar_tree_prog", 1)
            expectVarbit("lunar_tree_playing", 0)
            expectNotCarrying("lunar_dream_logs")
            expectNear(TREES_CENTRE, radius = 2, walkable = true)
            talk(BEING, at = BEING_AT, scripted = true)
            expectVarbit("lunar_spoken_centre", 0)
            clearPins()

            // LunarMimicPlaythroughTest's emotes and pins.
            mimicTrial()
            talk(BEING, at = BEING_AT, scripted = true)
            expectVarbit("lunar_spoken_centre", 0)
            clearPins()

            // LunarDicePlaythroughTest's rolls and pins.
            diceTrial()
            talk(BEING, at = BEING_AT, scripted = true)
            expectVarbit("lunar_spoken_centre", 0)
            clearPins()

            // GAP: Memory/Race trials pending (world)
            setVarbit("lunar_floor_prog", 1)
            // GAP: Memory/Race trials pending (world)
            setVarbit("lunar_skill_prog", 1)

            // All six: the Being offers the final challenge (175); Me (LunarMePlaythroughTest).
            talk(BEING, at = BEING_AT, options = listOf("Of course. I'm ready."), scripted = true)
            expectState(175)
            expectNear(ARENA, radius = 2, walkable = true)
            npcKilled("quest_lunar_mirror_of_player", at = ME, scripted = true)
            expectState(180)
            expectNear(DREAM_ARRIVAL, radius = 2, walkable = true)
            locOp(
                "lunar_dream_dream_plinth",
                "Read",
                near = PLINTH,
                options = listOf("Yes"),
                expectDialogue = true,
            )
            expectNear(WAKE, radius = 2, walkable = true)

            // 180: report to the Oneiromancer.
            // GAP: [[talk]] lunar_oneiromancer's `when = ["started"]` rule ("Oneiromancer random
            // replacement lines") sits before the state=180 -> complete rule; rules are
            // first-match, so this talk plays the replacement lines and never completes.
            talk(ONEIROMANCER, at = spec.npcAt(ONEIROMANCER))
            expectComplete()
            expectCarrying("lunar_seal_of_passage")
        }

    /** The lit emerald lantern on a jinx symbol: "Rub away!" (Quest Helper's symbol steps). */
    private fun PlaythroughBuilder.rubOut(loc: String, at: CoordGrid) {
        useOnLoc(LIT_LANTERN, loc, near = at, options = listOf("Rub away!"), expectDialogue = true)
    }

    /** LunarNumbersPlaythroughTest from the centre: a wrong press, then six sequences. */
    private fun PlaythroughBuilder.numbersTrial() {
        standAt(NUM_CENTRE_SIDE)
        locOp("quest_lunar_spring_numbers_multi", "Step-on", near = NUM_CENTRE, radius = 2)
        expectNear(NUM_ISLAND_SIDE, radius = 2)

        // Before talking: the Wiki's box, nothing starts.
        press(0)
        expectVarbit("lunar_num_intro", 0)

        pinRandom(0) // curseq 0: 1, 3, 5 -> 7, 9
        talk(NUMERATOR, at = NUMERATOR_AT, scripted = true)
        expectVarbit("lunar_num_intro", 1)
        expectVarbit("lunar_num_curseq", 0)
        expectVarbit("lunar_pt3_num_seq_n", 0)

        // Wrong (7 is right): a new sequence, nothing lost.
        pinRandom(5) // curseq 5: 1, 2, 3 -> 4, 5
        press(1)
        expectVarbit("lunar_num_curseq", 5)
        expectVarbit("lunar_pt3_num_seq_n", 0)
        expectVarbit("lunar_num_prog", 0)

        // Six sequences: (curseq answer, next curseq rolled on completion).
        val plan =
            listOf(
                Triple(4, 5, 4), // 1, 2, 3 -> 4, 5; next 8, 6, 4
                Triple(2, 0, 7), // 8, 6, 4 -> 2, 0; next 1, 1, 2, 2, 3
                Triple(3, 4, 13), // -> 3, 4; next 7, 3, 6, 2
                Triple(5, 1, 11), // -> 5, 1; next 2, 3, 5, 6
                Triple(8, 9, 3), // -> 8, 9; next 1, 1, 1, 2, 1, 3, 1, 4
            )
        for ((i, step) in plan.withIndex()) {
            val (first, second, next) = step
            press(first)
            expectVarbit("lunar_pt3_num_seq_n", 1)
            pinRandom(next)
            press(second)
            expectVarbit("lunar_num_prog", i + 1)
            expectVarbit("lunar_num_curseq", next)
            expectVarbit("lunar_pt3_num_seq_n", 0)
        }
        // The sixth (curseq 3: -> 1, 5) finishes: back to the centre platform's side.
        press(1)
        press(5)
        expectVarbit("lunar_num_prog", 6)
        expectVarbit("lunar_spoken_centre", 1)
        expectNear(NUM_CENTRE, radius = 2, walkable = true)
    }

    private fun PlaythroughBuilder.press(digit: Int) {
        locOp(
            "lunar_dream_number_$digit",
            "Press",
            near = PADS[digit],
            radius = 1,
            expectDialogue = true,
        )
    }

    /** LunarMimicPlaythroughTest from the centre: five copied emotes. */
    private fun PlaythroughBuilder.mimicTrial() {
        locOp("quest_lunar_spring_music_multi", "Step-on", near = MIMIC_CENTRE, radius = 2)
        expectNear(MIMIC_ISLAND, radius = 2)
        // His first spot: 1 (Cry).
        pinRandom(1)
        talk(
            MIMIC,
            at = MIMIC_HOME,
            options = listOf("Suppose I may as well have a go."),
            scripted = true,
        )
        expectVarbit("lunar_emote_canmimic", 1)
        expectVarbit("lunar_emote_loc", 1)
        expectNpc(MIMIC, near = spot(1), radius = 1)

        // A wrong emote: "NO no no!", nothing gained.
        emote("wave", seqs.emote_wave)
        pauseButton("chat_left:continue", -1)
        expectVarbit("lunar_emote_prog", 0)

        // Spots 1 (Cry) -> 2 (Bow) -> 4 (Wave) -> 3 (Dance) -> 5 (Think): each roll is
        // 1..4 over the other four spots.
        copy(1, seqs.emote_cry, roll = 1, prog = 1)
        expectNpc(MIMIC, near = spot(2), radius = 1)
        copy(2, seqs.emote_bow_loop, roll = 3, prog = 2)
        copy(4, seqs.emote_wave, roll = 3, prog = 3)
        copy(3, seqs.emote_dance, roll = 4, prog = 4)
        expectVarbit("lunar_emote_loc", 5)

        // The fifth: the lesson, then "Ok, back you go!".
        npcOp(MIMIC, "Talk-to", at = spot(5), expectDialogue = false, scripted = true)
        emote("think", seqs.emote_think)
        pauseButton("chat_left:continue", -1)
        pauseButton("chat_left:continue", -1)
        pauseButton("chat_right:continue", -1)
        pauseButton("chat_left:continue", -1)
        expectVarbit("lunar_emote_prog", 5)
        expectVarbit("lunar_emote_canmimic", 0)
        expectVarbit("lunar_spoken_centre", 1)
        expectNear(MIMIC_CENTRE, radius = 2, walkable = true)
    }

    /** Clicks him at [loc]'s spot and copies [seq]; the next spot is rolled from [roll]. */
    private fun PlaythroughBuilder.copy(loc: Int, seq: SeqType, roll: Int, prog: Int) {
        npcOp(MIMIC, "Talk-to", at = spot(loc), expectDialogue = false, scripted = true)
        pinRandom(roll)
        emote("for spot $loc", seq)
        pauseButton("chat_left:continue", -1)
        expectVarbit("lunar_emote_prog", prog)
    }

    private fun PlaythroughBuilder.emote(name: String, seq: SeqType) {
        server("emote $name") { player -> LunarDreamTestScript.bus.publish(PlayEmote(player, seq)) }
    }

    /**
     * LunarDicePlaythroughTest from the centre: the called number is `random.of(12, 29)`, plus one
     * at or above the dice's total. Pins: 20 (total 21) -> 20; 24 (20) -> 25; 22 (25) -> 22; 22
     * (22) -> 23; 18 (23) -> 18.
     */
    private fun PlaythroughBuilder.diceTrial() {
        standAt(DICE_CENTRE_SIDE)
        locOp("quest_lunar_spring_dice_multi", "Step-on", near = DICE_CENTRE, radius = 2)
        expectNear(DICE_ISLAND_SIDE, radius = 2, walkable = true)

        // Before the Fluke has called a number: the Wiki's box, the die stays.
        locOp(DIE + 1 + MULTI, "Roll", near = D1, radius = 1, expectDialogue = true)
        expectVarbit("lunar_quest_dicepos1", 0)

        pinRandom(20)
        talk(FLUKE, at = FLUKE_AT, scripted = true)
        expectVarbit("lunar_dice_curnum", 20)

        // 20: the north-east 4 flips to 3 (21 - 1).
        pinRandom(24)
        locOp(DIE + 4 + MULTI, "Roll", near = D4, radius = 1, expectDialogue = true)
        expectVarbit("lunar_dice_prog", 1)
        expectVarbit("lunar_dice_curnum", 25)

        // 25: the centre-west 1 flips to 6 (20 + 5).
        pinRandom(22)
        locOp(DIE + 1 + MULTI, "Roll", near = D1, radius = 1, expectDialogue = true)
        expectVarbit("lunar_dice_prog", 2)
        expectVarbit("lunar_dice_curnum", 22)

        // 22: the north-west 5 flips to 2 (25 - 3).
        pinRandom(22)
        locOp(DIE + 5 + MULTI, "Roll", near = D5, radius = 1, expectDialogue = true)
        expectVarbit("lunar_dice_prog", 3)
        expectVarbit("lunar_dice_curnum", 23)

        // 23: the south-east 3 flips to 4 (22 + 1).
        pinRandom(18)
        locOp(DIE + 3 + MULTI, "Roll", near = D3, radius = 1, expectDialogue = true)
        expectVarbit("lunar_dice_prog", 4)
        expectVarbit("lunar_dice_curnum", 18)

        // 18: the centre-east 6 flips to 1 (23 - 5): the fifth answer ends the trial.
        locOp(DIE + 6 + MULTI, "Roll", near = D6, radius = 1, expectDialogue = true)
        expectVarbit("lunar_dice_prog", 5)
        expectNear(DICE_CENTRE, radius = 2, walkable = true)
    }

    private companion object {
        const val CAPTAIN = "lunar_pirate_captain_1op"
        const val NAVIGATOR = "lunar_pirate_navigator"
        const val CABIN_BOY = "lunar_pirate_cabin_boy_base_config"
        const val ONEIROMANCER = "lunar_oneiromancer"
        const val LIT_LANTERN = "bullseye_lantern_lit_lunar_quest"
        const val BEING = "lunar_moon_dream_man"

        /** Quest Helper's talkToCabinBoy tile (the galleon's top deck). */
        val CABIN_BOY_SHIP = CoordGrid(2225, 3789, 3)

        /** Quest Helper's enterTown tile. */
        val TOWN = CoordGrid(2100, 3914, 0)

        /** The Suqah's world spawns (npcs_members.toml), one per kill. */
        val SUQAH_1 = CoordGrid(2064, 3880, 0)
        val SUQAH_2 = CoordGrid(2070, 3878, 0)
        val SUQAH_3 = CoordGrid(2075, 3886, 0)
        val SUQAH_4 = CoordGrid(2079, 3882, 0)
        val SUQAH_6 = CoordGrid(2101, 3871, 0)

        /** Wiki: "Dig on the blue flowers to the very south-west of the island". */
        val RING_SPOT = CoordGrid(2078, 3863, 0)

        /** The Oneiromancer's suit menu: Helm/Cape/Amulet -> Next -> Next -> Exit. */
        val SUIT_MENU = listOf("Next", "Next", "Exit")

        val GEAR =
            listOf(
                "lunar_helmet",
                "lunar_torso",
                "lunar_legs",
                "lunar_gloves",
                "lunar_boots",
                "lunar_cape",
                "lunar_amulet",
                "lunar_ring",
                "lunar_moonclan_liminal_staff",
            )
        val TOOLS =
            listOf("spade", "bronze_pickaxe", "hammer", "pestle_and_mortar", "needle", "thread")

        val BRAZIER = CoordGrid(2072, 3911, 0)
        val WAKE = CoordGrid(2074, 3911, 0)
        val DREAM_ARRIVAL = CoordGrid(1761, 5085, 2)
        val BEING_AT = CoordGrid(1761, 5088, 2)
        val PLINTH = CoordGrid(1759, 5087, 2)
        val ARENA = CoordGrid(1829, 5087, 2)
        val ME = CoordGrid(1823, 5087, 2)

        // Numbers.
        const val NUMERATOR = "lunar_moon_dream_numbers_game_man"
        val NUMERATOR_AT = CoordGrid(1786, 5066, 2)
        val NUM_CENTRE = CoordGrid(1768, 5080, 2)
        val NUM_CENTRE_SIDE = CoordGrid(1767, 5081, 2)
        val NUM_ISLAND_SIDE = CoordGrid(1788, 5066, 2)
        val PADS =
            listOf(
                CoordGrid(1783, 5062, 2),
                CoordGrid(1786, 5065, 2),
                CoordGrid(1787, 5063, 2),
                CoordGrid(1786, 5061, 2),
                CoordGrid(1784, 5060, 2),
                CoordGrid(1781, 5061, 2),
                CoordGrid(1780, 5063, 2),
                CoordGrid(1781, 5065, 2),
                CoordGrid(1782, 5066, 2),
                CoordGrid(1784, 5067, 2),
            )

        // Trees.
        val PERCEPTIVE = CoordGrid(1765, 5112, 2)
        val OWN_TREE = CoordGrid(1751, 5114, 2)
        val OWN_PILE = CoordGrid(1759, 5110, 2)
        val TREES_CENTRE = CoordGrid(1764, 5098, 2)

        // Mimic.
        const val MIMIC = "lunar_moon_dream_music_game_man"
        val MIMIC_HOME = CoordGrid(1770, 5070, 2)
        val MIMIC_ISLAND = CoordGrid(1774, 5069, 2)
        val MIMIC_CENTRE = CoordGrid(1765, 5079, 2)

        /** Quest Helper's MimicChallenge points per lunar_emote_loc. */
        fun spot(loc: Int): CoordGrid =
            when (loc) {
                1 -> CoordGrid(1769, 5058, 2)
                2 -> CoordGrid(1770, 5063, 2)
                3 -> CoordGrid(1772, 5070, 2)
                4 -> CoordGrid(1767, 5061, 2)
                else -> CoordGrid(1772, 5070, 2)
            }

        // Dice.
        val DICE_CENTRE = CoordGrid(1751, 5080, 2)
        val DICE_CENTRE_SIDE = CoordGrid(1752, 5081, 2)
        val DICE_ISLAND_SIDE = CoordGrid(1734, 5068, 2)
        const val FLUKE = "lunar_moon_dream_dice_game_man"
        val FLUKE_AT = CoordGrid(1737, 5068, 2)
        const val DIE = "quest_lunar_dice_"
        const val MULTI = "up_multi"
        val D1 = CoordGrid(1735, 5064, 2)
        val D3 = CoordGrid(1739, 5060, 2)
        val D4 = CoordGrid(1739, 5067, 2)
        val D5 = CoordGrid(1732, 5067, 2)
        val D6 = CoordGrid(1737, 5063, 2)
    }
}
