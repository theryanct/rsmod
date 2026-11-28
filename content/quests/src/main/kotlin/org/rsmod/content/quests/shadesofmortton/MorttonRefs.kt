package org.rsmod.content.quests.shadesofmortton

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType

// Every cache ref Shades of Mort'ton and its minigame use (re-check after cache updates).

internal object SmNpcs : NpcReferences() {
    val razmire = find("razmire_keelgan")
    val razmire_afflicted = find("razmire_keelgan_afflicted")
    val ulsquire = find("ulsquire_shauncy")
    val ulsquire_afflicted = find("ulsquire_shauncy_afflicted")
    /** Loar Shade (level 40) and its shadow form: the quest's five kills. */
    val loar_shade = find("shade_level1")
    val loar_shadow = find("shadeshadow_level1")
    /** The afflicted villagers and the Mort'ton local each turns into when cured (same order). */
    val afflicted =
        listOf(
            find("mort_afflicted_man"),
            find("mort_afflicted_woman"),
            find("mort_afflicted_man2"),
            find("mort_afflicted_woman2"),
        )
    val locals = listOf(find("mort_man"), find("mort_woman"), find("mort_man2"), find("mort_woman2"))
}

internal object SmObjs : ObjReferences() {
    val diary = find("serum_book")
    val tarromin_unf = find("tarrominvial")
    val ashes = find("ashes")
    val grimy_tarromin = find("unidentified_tarromin")
    val grimy_rogues_purse = find("unidentified_rogues_purse")
    /** Serum 207 / 208 by doses (index 0 = 1 dose). */
    val serum207 = listOf(find("mort_serum1"), find("mort_serum2"), find("mort_serum3"), find("mort_serum4"))
    val serum208 =
        listOf(find("mort_serum_perm1"), find("mort_serum_perm2"), find("mort_serum_perm3"), find("mort_serum_perm4"))
    val olive_oil = listOf(find("oliveoil1"), find("oliveoil2"), find("oliveoil3"), find("oliveoil4"))
    val sacred_oil = listOf(find("sacred_oil1"), find("sacred_oil2"), find("sacred_oil3"), find("sacred_oil4"))
    val vial = find("vial_empty")
    val vial_water = find("vial_water")
    val coins = find("coins")
    val tinderbox = find("tinderbox")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val flamtaer_hammer = find("flamtaer_hammer")
    val flamtaer_bracelet = find("flamtaer_bracelet")
    val flamtaer_bag = find("flamtaer_bag")
    val timber = find("timberbeam")
    val plank = find("woodplank")
    val brick = find("limestonebrick")
    val limestone = find("limestone")
    val paste = find("swamppaste")
    /** Remains by shade tier: Loar, Phrin, Riyl, Asyn, Fiyr, Urium. */
    val remains =
        listOf(
            find("shade_bones1"),
            find("shade_bones2"),
            find("shade_bones3"),
            find("shade_bones4"),
            find("shade_bones5"),
            find("shade_bones6"),
        )
    val logs = find("logs")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val teak_logs = find("teak_logs")
    val arctic_logs = find("arctic_pine_log")
    val maple_logs = find("maple_logs")
    val mahogany_logs = find("mahogany_logs")
    val yew_logs = find("yew_logs")
    val magic_logs = find("magic_logs")
    val redwood_logs = find("redwood_logs")
    val pyre_logs = find("logs_pyre")
    val oak_pyre = find("oak_logs_pyre")
    val willow_pyre = find("willow_logs_pyre")
    val teak_pyre = find("teak_logs_pyre")
    val arctic_pyre = find("arctic_pine_logs_pyre")
    val maple_pyre = find("maple_logs_pyre")
    val mahogany_pyre = find("mahogany_logs_pyre")
    val yew_pyre = find("yew_logs_pyre")
    val magic_pyre = find("magic_logs_pyre")
    val redwood_pyre = find("redwood_logs_pyre")

    /** Shade keys: [metal][colour], metals bronze..gold, colours red, brown, crimson, black, purple. */
    val keys: List<List<ObjType>> =
        listOf("bronze", "steel", "black", "silver", "gold").map { metal ->
            listOf("bloodred", "brown", "crimson", "black", "purple").map { find("shadekey_${metal}_$it") }
        }

    /* Shop stock (Razmire, Wiki store tables). */
    val pot = find("pot_empty")
    val jug = find("jug_empty")
    val shears = find("shears")
    val bucket = find("bucket_empty")
    val chisel = find("chisel")
    val pot_flour = find("pot_flour")

    /* Catacomb chest loot (compact tables). */
    val fine_cloth = find("fine_cloth")
    val damned_amulet = find("damned_amulet")
    val chaos_rune = find("chaosrune")
    val death_rune = find("deathrune")
    val blood_rune = find("bloodrune")
    val nature_rune = find("naturerune")
    val law_rune = find("lawrune")
    val cosmic_rune = find("cosmicrune")
    val steel_platebody = find("steel_platebody")
    val steel_platelegs = find("steel_platelegs")
    val steel_full_helm = find("steel_full_helm")
    val steel_kiteshield = find("steel_kiteshield")
    val mithril_platebody = find("mithril_platebody")
    val mithril_platelegs = find("mithril_platelegs")
    val mithril_full_helm = find("mithril_full_helm")
    val mithril_kiteshield = find("mithril_kiteshield")
    val black_platebody = find("black_platebody")
    val black_platelegs = find("black_platelegs")
    val black_full_helm = find("black_full_helm")
    val black_kiteshield = find("black_kiteshield")
    val adamant_platebody = find("adamant_platebody")
    val adamant_platelegs = find("adamant_platelegs")
    val adamant_full_helm = find("adamant_full_helm")
    val adamant_kiteshield = find("adamant_kiteshield")
    val rune_platebody = find("rune_platebody")
    val rune_platelegs = find("rune_platelegs")
    val rune_full_helm = find("rune_full_helm")
    val rune_kiteshield = find("rune_kiteshield")
    val dragon_med_helm = find("dragon_med_helm")
    val dragon_dagger = find("dragon_dagger")
    val dragon_longsword = find("dragon_longsword")
}

internal object SmLocs : LocReferences() {
    val shelf = find("shades_experimentshelf")
    val smashed_table = find("shades_experimenttable")
    /** Temple walls: broken base then repair stages 1-10 (straight and corner pieces). */
    val walls = listOf(find("templewall_base")) + (1..10).map { find("templewall_$it") }
    val corners = listOf(find("templewallcorner_base")) + (1..10).map { find("templewallcorner_$it") }
    val altar_lit = find("templefire_altar")
    val altar_unlit = find("templefire_altar_nofire")
    val altar_broken = find("templefire_altar_nofire_broken")
    val pyre = find("temple_pyre")
    val pyre_stand = find("pyre_stand")
    /** Logs on a funeral pyre / logs with remains, by visual: logs, oak, willow, teak, maple, mahogany, yew, magic. */
    val pyre_logs =
        listOf(
            find("temple_pyre_logs"),
            find("temple_pyre_oak"),
            find("temple_pyre_willow"),
            find("temple_pyre_teak"),
            find("temple_pyre_maple"),
            find("temple_pyre_mahogany"),
            find("temple_pyre_yew"),
            find("temple_pyre_magic"),
        )
    val pyre_bones =
        listOf(
            find("temple_pyre_bones_logs"),
            find("temple_pyre_bones_oak"),
            find("temple_pyre_bones_willow"),
            find("temple_pyre_bones_teak"),
            find("temple_pyre_bones_maple"),
            find("temple_pyre_bones_mahogany"),
            find("temple_pyre_bones_yew"),
            find("temple_pyre_bones_magic"),
        )
    val lair_entrance = listOf(find("shadelairentrancel"), find("shadelairentrancer"))
    /** Catacomb doors by metal tier (bronze..gold). */
    val lair_doors =
        listOf(
            find("shadelair_bronzedoor"),
            find("shadelair_steeldoor"),
            find("shadelair_blackdoor"),
            find("shadelair_silverdoor"),
            find("shadelair_golddoor"),
        )
    /** Catacomb chests: [metal][colour] like [SmObjs.keys]. */
    val chests: List<List<LocType>> =
        listOf("bronze", "steel", "black", "silver", "gold").map { metal ->
            listOf("bloodred", "brown", "crimson", "black", "purple").map { find("shadechest_${metal}_$it") }
        }
}

internal object SmSeqs : SeqReferences() {
    val mix = find("human_herbing_vial")
    val build = find("human_poh_build")
    val light = find("human_createfire")
    val take = find("human_pickuptable")
    val open_chest = find("human_openchest")
    val offer = find("human_bone_sacrifice")
}

internal object SmVarps : VarpReferences() {
    /** Cache quest varp (339); db end state 85. */
    val quest = find("morttonquest")
    /** The temple HUD (`flamtaer_status` prints these three as whole percentages). */
    val repaired = find("temple_repaired_p")
    val resources = find("temple_resources_p")
    val sanctity = find("temple_sanctity_p")
    /** Custom (65950): quest/minigame flags, see [ShadesOfMortton] FLAG_*. */
    val flags = find("mortton_flags")
    /** Custom (65951): Flamtaer bag contents (timber bits 0-5, bricks 6-11, paste 12-20). */
    val bag = find("mortton_bag")
}

internal object SmVarBits : VarBitReferences() {
    /** Bits 14-27 of `morttonmulti`: the player's temple resource pool, in tenths of a percent. */
    val resources = find("temple_resources")
}

internal object SmVarpBuilds : VarpBuilder() {
    init {
        build("mortton_flags")
        build("mortton_bag")
    }
}

internal object SmTimers : TimerReferences() {
    /** Custom (65605): the temple HUD / sanctity decay / wall decay tick while near Flamtaer. */
    val temple = find("mortton_temple")
}

internal object SmInterfaces : InterfaceReferences() {
    val status = find("flamtaer_status")
}

internal object SmInvs : InvReferences() {
    val general = find("razmiregeneralstore")
    val builders = find("razmirebuildingstore")
}
