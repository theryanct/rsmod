package org.rsmod.content.generic.shops

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Item pack": shop packs Open into 100 of their item, noted unless it stacks. (The Wiki's
 * auto-opening of further packs is left out: each pack is opened by hand.)
 */
class ItemPacks : PluginScript() {
    override fun ScriptContext.startup() {
        for ((pack, item) in PackObjs.contents) onOpHeld1(pack) { open(it.slot, pack, item) }
    }

    private fun ProtectedAccess.open(slot: Int, pack: ObjType, item: ObjType) {
        if (invDel(inv, pack, 1, slot = slot).failure) return
        if (invAdd(inv, item, PACK_SIZE, cert = true).failure) {
            invAdd(inv, pack, 1, slot = slot)
            mes("You don't have enough inventory space to open the pack.") // Authored (not Wiki).
            return
        }
    }

    private companion object {
        /** Wiki "Item pack": every shop pack holds 100. */
        const val PACK_SIZE = 100
    }
}

internal object PackObjs : ObjReferences() {
    /** Pack -> its item (Wiki "Item pack" table; the TzHaar rune packs hold the same runes). */
    val contents: List<Pair<ObjType, ObjType>> =
        listOf(
                "pack_vial_empty" to "vial_empty",
                "pack_vial_water" to "vial_water",
                "pack_feather" to "feather",
                "pack_fishing_bait" to "fishing_bait",
                "pack_slayer_broad_arrowhead" to "slayer_broad_arrowhead",
                "pack_slayer_broad_bolt_unfinished" to "slayer_broad_bolt_unfinished",
                "pack_softclay" to "softclay",
                "pack_softclay_guild" to "softclay",
                "pack_amylase" to "amylase",
                "pack_airrune" to "airrune",
                "pack_waterrune" to "waterrune",
                "pack_earthrune" to "earthrune",
                "pack_firerune" to "firerune",
                "pack_airrune_tzhaar" to "airrune",
                "pack_waterrune_tzhaar" to "waterrune",
                "pack_earthrune_tzhaar" to "earthrune",
                "pack_firerune_tzhaar" to "firerune",
                "pack_mindrune" to "mindrune",
                "pack_chaosrune" to "chaosrune",
                "pack_ojibway_bird_snare" to "hunting_ojibway_bird_snare",
                "pack_box_trap" to "hunting_box_trap",
                "pack_magic_imp_box" to "magic_imp_box",
                "pack_olive_oil" to "oliveoil4",
                "pack_eye_newt" to "eye_of_newt",
                "pack_bone_bolt" to "dttd_bone_crossbow_bolt",
                "pack_plant_pot_compost" to "plantpot_compost",
                "pack_sack" to "sack_empty",
                "pack_basket" to "basket_empty",
                "pack_compost" to "bucket_compost",
                "pack_jug_empty" to "jug_empty",
                "pack_bucket" to "bucket_empty",
                "pack_essencerune" to "blankrune_high",
                // Wiki "Dusuri's Star Shop": the stardust packs hold the same 100.
                "star_pack_softclay" to "softclay",
                "star_pack_essence" to "blankrune_high",
                // Cache desc: "A pack containing 100 sets of sandworms."
                "piscarilius_pack_sandworms" to "piscarilius_sandworms",
                // Cache: iop1=Open, desc "A pack containing 100 shark lures." (sold in currency_shops.tsv).
                "shark_lure_pack" to "shark_lure",
            )
            .map { (pack, item) -> find(pack) to find(item) }
}
