package org.rsmod.content.other.trails

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object TrailObjs : ObjReferences() {
    /** The one beginner clue obj: its current step lives in [TrailVarps.beginner_step]. */
    val clue_beginner = find("trail_clue_beginner")
    /** The one master clue obj: its current step lives in [TrailVarps.master_step]. */
    val clue_master = find("trail_clue_master")
    val casket_beginner = find("trail_reward_casket_beginner")
    val casket_easy = find("trail_reward_casket_easy")
    val casket_medium = find("trail_reward_casket_medium")
    val casket_hard = find("trail_reward_casket_hard")
    val casket_elite = find("trail_reward_casket_elite")
    val casket_master = find("trail_reward_casket_master")

    /** The stackable "Scroll box (<tier>)" objs (Unlimited stacked clue scrolls). */
    val box_beginner = find("league_clue_box_beginner")
    val box_easy = find("league_clue_box_easy")
    val box_medium = find("league_clue_box_medium")
    val box_hard = find("league_clue_box_hard")
    val box_elite = find("league_clue_box_elite")
    val box_master = find("league_clue_box_master")

    /** Coordinate clue navigation: "Look through" the sextant with a watch and chart. */
    val sextant = find("trail_sextant")
    val watch = find("trail_watch")
    val chart = find("trail_chart")
    /** Beginner hot/cold "strange device" (from Reldo). */
    val strange_device = find("beginner_device")
    /** Master hot/cold strange device (from Jorral). */
    val master_device = find("master_device")
    /** Master light box ("Open"); hard+ puzzle boxes are per step (clue obj name + _puzzlebox). */
    val light_box = find("light_puzzle_box")

    // Charlie the Tramp's beginner requests (cluehelper_skillchallenge_beginner_0..7).
    val trout = find("trout")
    val pike = find("pike")
    val raw_herring = find("raw_herring")
    val raw_trout = find("raw_trout")
    val iron_ore = find("iron_ore")
    val iron_dagger = find("iron_dagger")
    val leather_body = find("leather_armour")
    val leather_chaps = find("leather_chaps")

    // STASH unit building.
    val plank = find("woodplank")
    val oak_plank = find("plank_oak")
    val teak_plank = find("plank_teak")
    val mahogany_plank = find("plank_mahogany")
    val gold_leaf = find("gold_leaf")
    val hammer = find("hammer")
    val saw = find("poh_saw")
    /** Any one metal, ten of it (dragon nails don't work). */
    val nails =
        listOf(
            find("nails_bronze"),
            find("nails_iron"),
            find("nails_black"),
            find("nails_mithril"),
            find("nails_adamant"),
            find("nails_rune"),
        )
}

internal object TrailSeqs : SeqReferences() {
    val build = find("human_poh_build")
}

internal object TrailNpcs : NpcReferences() {
    val uri = find("trail_beginner_uri")
}

internal object TrailInterfaces : InterfaceReferences() {
    val cluetext = find("trail_cluetext")
    val rewardscreen = find("trail_rewardscreen")

    // Map clue interfaces, matched to dig spots in [MapInterfaces].
    val map01 = find("trail_map01")
    val map02 = find("trail_map02")
    val map03 = find("trail_map03")
    val map06 = find("trail_map06")
    val map11 = find("trail_map11")
    val easy_map006 = find("trail_clue_easy_map006")

    /** Puzzle box: onload cs2 688 draws [TrailInvs.puzzle] as set `if1` (1..3). */
    val slidepuzzle = find("trail_slidepuzzle")
    /** Light box: onload cs2 1333 draws varp trail_lights. */
    val light_puzzle = find("light_puzzle")
}

internal object TrailComponents : ComponentReferences() {
    val cluetext = find("trail_cluetext:text")
    /** The puzzle's pieces (comsub = slot 0..24, op1 "Move"). */
    val puzzle_pieces = find("trail_slidepuzzle:pieces")
    /** Light box buttons A..H (op1 "Press"). */
    val light_buttons =
        listOf(
            find("light_puzzle:button1"),
            find("light_puzzle:button2"),
            find("light_puzzle:button3"),
            find("light_puzzle:button4"),
            find("light_puzzle:button5"),
            find("light_puzzle:button6"),
            find("light_puzzle:button7"),
            find("light_puzzle:button8"),
        )
}

internal object TrailInvs : InvReferences() {
    /** What the reward screen lists (its onload draws this inv). */
    val reward = find("trail_rewardinv")
    /** The sliding puzzle's 25 slots (piece objs from enums 1354..1356). */
    val puzzle = find("trail_puzzleinv")
}

/** Custom (ui range 65310-65324), saved per character. */
internal object TrailVarps : VarpReferences() {
    /** The beginner clue's current step: its cluehelper dbrow id (0 = not chosen yet). */
    val beginner_step = find("trail_beginner_step")
    /** Steps left on the current trail, counting the one in hand (0 = not chosen yet). */
    val beginner_remaining = find("trail_beginner_remaining")
    val easy_remaining = find("trail_easy_remaining")
    val beginner_completed = find("trail_beginner_completed")
    val easy_completed = find("trail_easy_completed")
    /** STASH units holding their emote outfit: bit = the unit's index among its tier's units. */
    val stash_beginner = find("trail_stash_beginner")
    val stash_easy = find("trail_stash_easy")
    /** Medium to master STASH units, one bit per unit as above (65334-65337). */
    val stash_medium = find("trail_stash_medium")
    val stash_hard = find("trail_stash_hard")
    val stash_elite = find("trail_stash_elite")
    val stash_master = find("trail_stash_master")
    val medium_remaining = find("trail_medium_remaining")
    val hard_remaining = find("trail_hard_remaining")
    val elite_remaining = find("trail_elite_remaining")
    val master_remaining = find("trail_master_remaining")
    val medium_completed = find("trail_medium_completed")
    val hard_completed = find("trail_hard_completed")
    val elite_completed = find("trail_elite_completed")
    val master_completed = find("trail_master_completed")
    /** The step (dbrow) whose puzzle / light box is solved, 0 = none (65325). */
    val box_solved = find("trail_box_solved")
    /** The master clue's current step: its cluehelper dbrow id (0 = not chosen yet) (65326). */
    val master_step = find("trail_master_step")
    /** Cache varp the light box draws from (bit set = unlit). */
    val lights = find("trail_lights")
}

internal object TrailVarpBuilder : VarpBuilder() {
    init {
        build("trail_beginner_step")
        build("trail_beginner_remaining")
        build("trail_easy_remaining")
        build("trail_beginner_completed")
        build("trail_easy_completed")
        build("trail_stash_beginner")
        build("trail_stash_easy")
        build("trail_medium_remaining")
        build("trail_hard_remaining")
        build("trail_elite_remaining")
        build("trail_master_remaining")
        build("trail_medium_completed")
        build("trail_hard_completed")
        build("trail_elite_completed")
        build("trail_master_completed")
        build("trail_box_solved")
        build("trail_master_step")
        build("trail_stash_medium")
        build("trail_stash_hard")
        build("trail_stash_elite")
        build("trail_stash_master")
    }
}
