package org.rsmod.content.interfaces.toolbelt

import org.rsmod.api.type.editors.obj.ObjEditor
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjType

/**
 * The belt reuses rev 243's tackle box window (its onload draws a grid from inv `tackle_box` and
 * binds Fill/Empty), retitled with steelborder, plus an otherwise unused plain inventory side
 * panel (`tournament_supplies_side`, the same shape as `shopside`) drawn by interface_inv_init.
 */
internal object ToolBeltInterfaces : InterfaceReferences() {
    val main = find("tackle_box_main")
    val side = find("tournament_supplies_side")
}

internal object ToolBeltComponents : ComponentReferences() {
    val frame = find("tackle_box_main:frame")
    val items = find("tackle_box_main:items")
    val fill = find("tackle_box_main:fill")
    val empty = find("tackle_box_main:empty")
    val side_items = find("tournament_supplies_side:items")
    /** The side tab (in place of Friends): a plain item grid drawn by interface_inv_init. */
    val tab_items = find("tackle_box_side:items")

    /** Withdraw-quantity buttons: tools are single, so these do nothing. */
    val quantity_buttons =
        listOf(
            find("tackle_box_main:1"),
            find("tackle_box_main:5"),
            find("tackle_box_main:x"),
            find("tackle_box_main:all"),
        )
}

internal object ToolBeltInvs : InvReferences() {
    /** The client inv the tackle box window draws; the belt is sent under this id. */
    val display = find("tackle_box")

    /** The client inv the side tab draws (33 slots; the Huntsman's kit isn't built). */
    val tab_display = find("huntsmans_kit")
}

/** Materials that get a tool op so a belted tool can be used on them (no click on the tool). */
internal object ToolMaterialObjs : ObjReferences() {
    val logs =
        listOf(
            find("logs"),
            find("achey_tree_logs"),
            find("oak_logs"),
            find("willow_logs"),
            find("teak_logs"),
            find("maple_logs"),
            find("mahogany_logs"),
            find("yew_logs"),
            find("magic_logs"),
            find("redwood_logs"),
        )
    val arctic_pine_log = find("arctic_pine_log")
    val uncut_gems =
        listOf(
            find("uncut_opal"),
            find("uncut_jade"),
            find("uncut_red_topaz"),
            find("uncut_sapphire"),
            find("uncut_emerald"),
            find("uncut_ruby"),
            find("uncut_diamond"),
            find("uncut_dragonstone"),
            find("uncut_onyx"),
            find("uncut_zenyte"),
        )
    val leathers =
        listOf(
            find("leather"),
            find("hard_leather"),
            find("dragon_leather"),
            find("dragon_leather_blue"),
            find("dragon_leather_red"),
            find("dragon_leather_black"),
            find("village_snake_skin"),
        )
    val molten_glass = find("molten_glass")
    val grind_sources =
        listOf(find("unicorn_horn"), find("blue_dragon_scale"), find("desert_goat_horn"))
}

/**
 * Tool ops on materials (Ryan, 2026-11-28): the skills bind them by label (`onOpHeldLabel`), so a
 * tool carried OR on the belt works. Every edited obj had no inventory ops in the 243 cache: an
 * iop edit replaces the whole iop array, so only edit objs whose ops are all listed here, and keep
 * every edit to one obj in this one editor. Edited objs must not have hashed `find` refs.
 */
internal object ToolMaterialEdits : ObjEditor() {
    init {
        for (log in ToolMaterialObjs.logs) {
            edit(log) {
                iop2 = "Fletch"
                iop3 = "Light"
            }
        }
        edit(ToolMaterialObjs.arctic_pine_log) { iop3 = "Light" }
        for (gem in ToolMaterialObjs.uncut_gems) {
            edit(gem) { iop2 = "Cut" }
        }
        for (leather in ToolMaterialObjs.leathers) {
            edit(leather) { iop2 = "Craft" }
        }
        edit(ToolMaterialObjs.molten_glass) { iop2 = "Blow" }
        for (source in ToolMaterialObjs.grind_sources) {
            edit(source) { iop2 = "Grind" }
        }
    }
}

/**
 * Tools that get an inventory "Belt" op (Ryan: belting from the side tab was impossible). Each
 * array is the tool's full iop list from the rev 243 cache plus "Belt" in its first free slot of
 * iop3-5: an iop edit replaces the whole array, so the existing ops are copied. Axes and pickaxes
 * are left out (the Woodcutting / Mining editors own those objs); belt them with the tab's Fill.
 */
internal object ToolBeltOpObjs : ObjReferences() {
    val ops: List<Pair<ObjType, Array<String?>>> =
        listOf(
            find("harpoon") to arrayOf(null, null, "Belt", null, null),
            find("hunting_barbed_harpoon") to arrayOf(null, "Wield", "Belt", null, null),
            find("dragon_harpoon") to arrayOf(null, "Wield", "Belt", null, null),
            find("infernal_harpoon") to arrayOf(null, "Wield", "Check", "Toggle", "Belt"),
            find("crystal_harpoon") to arrayOf(null, "Wield", "Check", "Revert", "Belt"),
            find("net") to arrayOf(null, null, "Belt", null, null),
            find("big_net") to arrayOf(null, null, "Belt", null, null),
            find("fishing_rod") to arrayOf(null, null, "Belt", null, null),
            find("fly_fishing_rod") to arrayOf(null, null, "Belt", null, null),
            find("oily_fishing_rod") to arrayOf(null, null, "Belt", null, null),
            find("brut_fishing_rod") to arrayOf(null, null, "Belt", null, "Destroy"),
            find("lobster_pot") to arrayOf(null, null, "Belt", null, null),
            find("tbwt_karambwan_vessel") to arrayOf(null, null, "Belt", null, null),
            find("hammer") to arrayOf(null, null, "Belt", null, null),
            find("imcando_hammer") to arrayOf(null, "Wield", "Swap", "Belt", null),
            find("chisel") to arrayOf(null, null, "Belt", null, null),
            find("knife") to arrayOf(null, null, "Belt", null, null),
            find("tinderbox") to arrayOf(null, null, "Belt", null, null),
            find("needle") to arrayOf(null, null, "Belt", null, null),
            find("poh_saw") to arrayOf(null, null, "Belt", null, null),
            find("eyeglo_crystal_saw") to arrayOf(null, null, "Belt", "Check", "Destroy"),
            find("shears") to arrayOf(null, null, "Belt", null, null),
            find("glassblowingpipe") to arrayOf(null, null, "Belt", null, null),
            find("pestle_and_mortar") to arrayOf(null, null, "Belt", null, null),
            find("spade") to arrayOf("Dig", null, "Belt", null, null),
            find("rake") to arrayOf(null, null, "Belt", null, null),
            find("dibber") to arrayOf(null, null, "Belt", null, null),
            find("secateurs") to arrayOf(null, null, "Belt", null, null),
            find("fairy_enchanted_secateurs") to arrayOf(null, "Wield", "Belt", null, null),
            find("gardening_trowel") to arrayOf(null, null, "Belt", null, null),
            find("machette") to arrayOf(null, "Wield", "Belt", null, null),
            find("machette_opal") to arrayOf(null, "Wield", "Belt", null, null),
            find("machette_jade") to arrayOf(null, "Wield", "Belt", null, null),
            find("machette_redtopaz") to arrayOf(null, "Wield", "Belt", null, null),
            find("ring_mould") to arrayOf(null, null, "Belt", null, null),
            find("necklace_mould") to arrayOf(null, null, "Belt", null, null),
            find("amulet_mould") to arrayOf(null, null, "Belt", null, null),
            find("jewl_bracelet_mould") to arrayOf(null, null, "Belt", null, null),
            find("tiara_mould") to arrayOf(null, null, "Belt", null, null),
            find("holy_symbol_mould") to arrayOf(null, null, "Belt", null, null),
            find("unholy_symbol_mould") to arrayOf(null, null, "Belt", null, null),
            find("sickle_mould") to arrayOf(null, null, "Belt", null, null),
            find("xbows_silver_bolt_mould") to arrayOf(null, null, "Belt", null, null),
            find("ammo_mould") to arrayOf(null, null, "Belt", null, null),
            find("noose_wand") to arrayOf(null, "Wield", "Belt", null, null),
        )
}

internal object ToolBeltOpEdits : ObjEditor() {
    init {
        for ((obj, ops) in ToolBeltOpObjs.ops) {
            edit(obj) {
                ops[0]?.let { iop1 = it }
                ops[1]?.let { iop2 = it }
                ops[2]?.let { iop3 = it }
                ops[3]?.let { iop4 = it }
                ops[4]?.let { iop5 = it }
            }
        }
    }
}

internal object ToolBeltObjs : ObjReferences() {
    /** The side tab's control slot icon (Fill / Empty). */
    val controls = find("castlewars_toolkit")
}
