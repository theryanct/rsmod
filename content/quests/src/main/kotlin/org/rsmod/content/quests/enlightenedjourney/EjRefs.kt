package org.rsmod.content.quests.enlightenedjourney

import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences

// Every cache ref Enlightened Journey and the balloon transport system use (re-check after cache
// updates). No server symbols: progress lives in the cache `zep_var` / `zep_if_var` varbits.

internal object EjNpcs : NpcReferences() {
    /** Auguste: plain on Entrana; at Taverley he is child 1 of `zep_multi_piccard`. */
    val auguste = find("zep_piccard")
    val stan = find("zep_assist_tav")
    val brock = find("zep_assist_craft")
    val serf = find("zep_assist_varr")
    val marrow = find("zep_assist_cast")
    val le_smith = find("zep_assist_gno")
    /** The flash mob's Moe (second experiment). */
    val moe = find("zep_peasant_3")
}

internal object EjLocs : LocReferences() {
    /** Child 0 of `zep_multi_basket_entrana` (before the basket is woven). */
    val metal_frame = find("zep_basket_metal_frame")
    /** Children 1-2 of `zep_multi_basket_entrana`. */
    val basket_entrana = find("zep_basket_entrana")
    /** The basket at every other station (child 1 of each station's multi). */
    val basket = find("zep_basket")
    val candles = find("zep_candles")
    /** Wiki "Sand pit": Entrana/Zanaris, Rellekka, Yanille, Dorgesh-Kaan, Prifddinas, others. */
    val sandpits =
        listOf(
            find("sandpit"),
            find("viking_sandpit_op"),
            find("viking_sandpit_noop"),
            find("handsand_sandpit_anim"),
            find("dorgesh_sandpit"),
            find("prif_sandpit"),
            find("sandpit_2"),
        )
}

internal object EjObjs : ObjReferences() {
    val papyrus = find("papyrus")
    val ball_of_wool = find("ball_of_wool")
    val unlit_candle = find("unlit_candle")
    val unlit_black_candle = find("unlit_black_candle")
    val sack_of_potatoes = find("sack_potato_10")
    val structure = find("zep_test_balloon_struc")
    val origami = find("zep_test_balloon")
    val tinderbox = find("tinderbox")
    val red_dye = find("reddye")
    val yellow_dye = find("yellowdye")
    val silk = find("silk")
    val bowl = find("bowl_empty")
    val unfired_bowl = find("bowl_unfired")
    val empty_sack = find("sack_empty")
    val sandbag = find("zep_sandbag")
    val bucket_sand = find("bucket_sand")
    val bucket = find("bucket_empty")
    val sapling = find("zep_plantpot_willow_sapling")
    val apples = find("basket_apple_5")
    val willow_branch = find("willow_branch")
    val coins = find("coins")
    val bomber_jacket = find("zep_bomber_jacket")
    val bomber_cap = find("zep_bomber_cap")
    val cap_goggles = find("zep_bomber_cap_goggles")
    val gnome_goggles = find("aluft_gnome_goggles")
    val logs = find("logs")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val yew_logs = find("yew_logs")
    val magic_logs = find("magic_logs")

    /** Origami balloon colours: dye -> balloon (Wiki "Origami balloon"). */
    val dyed =
        listOf(
            yellow_dye to find("zep_toy_balloon_yel"),
            find("bluedye") to find("zep_toy_balloon_blue"),
            red_dye to find("zep_toy_balloon_red"),
            find("orangedye") to find("zep_toy_balloon_orange"),
            find("greendye") to find("zep_toy_balloon_green"),
            find("purpledye") to find("zep_toy_balloon_purple"),
            find("handsand_pink_dye") to find("zep_toy_balloon_pink"),
        )

    /** Every origami balloon that can be released with a tinderbox. */
    val balloons = listOf(origami) + dyed.map { it.second } + find("zep_toy_balloon_black")
}

internal object EjVarBits : VarBitReferences() {
    val quest = find("zep_quest")
    /** 0 metal frame, 1 woven basket, 2 balloon + log storage (Entrana). */
    val basket = find("zep_multi_basket")
    /** Taverley station: 0 rock, 1 Auguste, 2 Assistant Stan. */
    val piccard = find("zep_multi_piccard")
    /** Station unlocks: each shows that station's balloon, storage and assistant. */
    val castle_wars = find("zep_multi_cast")
    val grand_tree = find("zep_multi_gno")
    val crafting_guild = find("zep_multi_craft")
    val varrock = find("zep_multi_varr")
    /** Grand Tree assistant visibility (`zep_multi_assistant_gno`; MM2 would clear it). */
    val gnome_pilot = find("mm2_zep_gnome_pilot")
    val red_dye = find("zep_rdye")
    val yellow_dye = find("zep_ydye")
    val all_dye = find("zep_alldye")
    val sandbags = find("zep_sandbags")
    val silk = find("zep_silk")
    val bowl = find("zep_bowl")
    /** Auguste's sapling planted (set by Farming; no replacement after this). */
    val sapling_planted = find("zep_sapling_check")
    /** Used here as "heard Auguste's post-quest introduction". */
    val return_check = find("zep_return_check")
}

internal object EjInterfaces : InterfaceReferences() {
    val blueprint = find("zep_if_balloon_blueprint")
}
