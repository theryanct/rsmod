package org.rsmod.content.minigames.mta

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object MtaNpcs : NpcReferences() {
    val entrance_guardian = find("magictraining_guard_entrance")
    val rewards_guardian = find("magictraining_guard_rewards")
    /** Only used for the progress hat's chathead. */
    val pizazz_hat = find("magictraining_pizazz_hat")
}

internal object MtaLocs : LocReferences() {
    /** The arena's front "Doorway" (3363,3299): Enter from either side. */
    val doorway = find("magictraining_temple_door")
    val tele_portal = find("magictraining_teledoor")
    val alchem_portal = find("magictraining_alchemdoor")
    val encha_portal = find("magictraining_enchantdoor")
    val grave_portal = find("magictraining_gravedoor")
    /** "Exit Teleport": one per room (and one per Telekinetic Theatre maze). */
    val exit_portal = find("magictraining_returndoor")
}

internal object MtaObjs : ObjReferences() {
    val hat_dull = find("magictraining_proghat_dull")
    val hat_energised = find("magictraining_proghat_energised")
    val hat_full = find("magictraining_proghat_full")
    val arena_book = find("magictraining_arenalorebook")
    val coins = find("coins")
    /** Any of these counts as owning a rune pouch (the shop sells one only if none is owned). */
    val rune_pouches =
        listOf(
            find("bh_rune_pouch"),
            find("bh_rune_pouch_trouver"),
            find("divine_rune_pouch"),
            find("divine_rune_pouch_trouver"),
        )
}

internal object MtaInterfaces : InterfaceReferences() {
    /** Lobby points HUD; the four counters are plain text the server sets (no var hooks). */
    val hud = find("magictraining_main")
    /** Rewards shop; its cs2 (3253..3262) reads the cost enums 2755-2758 and varps if1..if4. */
    val shop = find("magictraining_shop")
}

internal object MtaComponents : ComponentReferences() {
    val hud_tele = find("magictraining_main:magictrain_tele_points")
    val hud_alch = find("magictraining_main:magictrain_alch_points")
    val hud_ench = find("magictraining_main:magictrain_ench_points")
    val hud_grave = find("magictraining_main:magictrain_grave_points")

    /** Reward list; children 0..24 are enum 2753's slots (ops Select / Examine). */
    val shop_content = find("magictraining_shop:content")
    val shop_make1 = find("magictraining_shop:make1")
    val shop_make5 = find("magictraining_shop:make5")
    val shop_make10 = find("magictraining_shop:make10")
    val shop_makeall = find("magictraining_shop:makeall")
    val shop_buyx = find("magictraining_shop:buyx")
    val shop_confirm = find("magictraining_shop:confirm")
}

/**
 * The four pizazz point totals. No named cache var holds them; these are the unnamed cache varbits
 * 1485/1486 (varp 624) and 1488/1489 (varp 625), named in varbit.sym by this branch. They sit
 * right before the named magictraining varbits (1498+) and their widths (13/14/15/13 bits) fit
 * the caps in HUD order (8000/16000/32000/8000). The client never reads them.
 */
internal object MtaVarbits : VarBitReferences() {
    val points_tele = find("magictraining_points_tele")
    val points_alchem = find("magictraining_points_alchem")
    val points_encha = find("magictraining_points_encha")
    val points_grave = find("magictraining_points_grave")
    /** 1 once the Entrance Guardian has handed out the first progress hat. */
    val met_guardian = find("magictraining_entra_noob")
    val bones_to_peaches = find("magictraining_bonespeaches")
    /** Selected shop slot (enum 2753 key, 63 = none); on varp smithbars, transmitted. */
    val shop_selected = find("magictraining_shop")
}

internal object MtaVarps : VarpReferences() {
    /** Temporary interface varps the shop cs2 reads: Telekinetic, Alchemist, Enchantment, Graveyard. */
    val if1 = find("if1")
    val if2 = find("if2")
    val if3 = find("if3")
    val if4 = find("if4")
    /** Shop quantity (cs2 shows "x N"). */
    val quantity = find("makexcrafting")
}

internal object MtaNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<MtaNpcSpawns>("npcs.toml")
    }
}
