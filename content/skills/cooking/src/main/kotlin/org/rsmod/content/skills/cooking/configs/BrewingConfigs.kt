package org.rsmod.content.skills.cooking.configs

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.obj.ObjType

/**
 * One brew (OSRS Wiki "Brewing", Types of ale): [index] is its block in the vat multiloc
 * (`brewing_vat_N`: hops stage `4 + 6 * index`, then fermenting 1 and 2, normal, mature) and in the
 * barrel multiloc (`brewing_barrel_N`: `8 + 8 * index + pints - 1`, mature from 136).
 */
internal data class Brew(
    val index: Int,
    val name: String,
    val level: Int,
    val xp: Double,
    /** The main ingredient and how many (cider: apple mush, which replaces the water and malt). */
    val ingredient: String,
    val count: Int,
    val glass: String,
    val matureGlass: String,
    val keg: String,
    val matureKeg: String,
    val cider: Boolean = false,
)

internal object BrewingData {
    val brews: List<Brew> =
        listOf(
            Brew(0, "Dwarven Stout", 19, 215.0, "hammerstone_hops", 4, "dwarven_stout", "mature_dwarven_stout", "keg_dwarven_stout_4", "keg_mature_dwarven_stout_4"),
            Brew(1, "Asgarnian Ale", 24, 248.0, "asgarnian_hops", 4, "asgarnian_ale", "mature_asgarnian_ale", "keg_asgarnian_ale_4", "keg_mature_asgarnian_ale_4"),
            Brew(2, "Greenman's Ale", 29, 281.0, "harralander", 4, "greenmans_ale", "mature_greenmans_ale", "keg_greenmans_ale_4", "keg_mature_greenmans_ale_4"),
            Brew(3, "Wizard's Mind Bomb", 34, 314.0, "yanillian_hops", 4, "wizards_mind_bomb", "mature_wizards_mind_bomb", "keg_wizards_mind_bomb_4", "keg_mature_wizards_mind_bomb_4"),
            Brew(4, "Dragon Bitter", 39, 347.0, "krandorian_hops", 4, "dragon_bitter", "mature_dragon_bitter", "keg_dragon_bitter_4", "keg_mature_dragon_bitter_4"),
            Brew(5, "Moonlight Mead", 44, 380.0, "bittercap_mushroom", 4, "moonlight_mead", "mature_moonlight_mead", "keg_moonlight_mead_4", "keg_mature_moonlight_mead_4"),
            Brew(6, "Axeman's Folly", 49, 413.0, "oak_roots", 1, "axemans_folly", "mature_axemans_folly", "keg_axemans_folly_4", "keg_mature_axemans_folly_4"),
            Brew(7, "Chef's Delight", 54, 446.0, "chocolate_dust", 4, "chefs_delight", "mature_chefs_delight", "keg_chefs_delight_4", "keg_mature_chefs_delight_4"),
            Brew(8, "Slayer's Respite", 59, 479.0, "wildblood_hops", 4, "slayers_respite", "mature_slayers_respite", "keg_slayers_respite_4", "keg_mature_slayers_respite_4"),
            Brew(9, "Cider", 14, 182.0, "apple_mush", 4, "cider", "mature_cider", "keg_cider_4", "keg_mature_cider_4", cider = true),
        )

    /* Vat multiloc values (brewing_vat_N children). */
    const val VAT_EMPTY = 0
    const val VAT_WATER = 1
    const val VAT_BARLEY = 2
    const val VAT_BAD_ALE = 64
    const val VAT_BAD_CIDER = 65
    const val VAT_KELDA_HOPS = 68
    const val VAT_KELDA_BREWING_1 = 69
    const val VAT_KELDA_BREWING_2 = 70
    const val VAT_KELDA_STOUT = 71

    fun vatHops(brew: Brew): Int = 4 + 6 * brew.index

    /* Barrel multiloc values (brewing_barrel_N children). */
    const val BARREL_EMPTY = 0
    const val BARREL_BAD_ALE = 1
    const val BARREL_BAD_CIDER = 2
    const val BARREL_KELDA_STOUT = 3
    const val BARREL_UNFINISHED = 4
    const val BARREL_NORMAL = 8
    const val BARREL_MATURE = 136
    const val PINTS = 8

    /** Wiki "Brewing": brews ferment over 3 farming cycles of 640 minutes (GMT-aligned). */
    const val CYCLE_MINUTES = 640
    const val CYCLES = 3

    /** Wiki "Kelda stout": 15-20 minutes. */
    const val KELDA_MINUTES = 15
    const val KELDA_SPREAD = 6
    const val KELDA_XP = 6.0
    const val KELDA_LEVEL = 22

    /** Wiki "Brewing" outcomes, out of 128: bad 16; mature 6 (82 with the stuff). */
    const val BAD_ROLL = 16
    const val MATURE_ROLL = 6
    const val MATURE_ROLL_STUFF = 82

    const val YEAST_PRICE = 25

    val objNames: List<String> =
        brews.flatMap { listOf(it.ingredient, it.glass, it.matureGlass, it.keg, it.matureKeg) }.distinct()
}

internal object BrewingLocs : LocReferences() {
    /** Keldagrim (Laughing Miner), Port Phasmatys, Aldarin, Burgh de Rott: index 0-3. */
    val vats = listOf(find("brewing_vat_1"), find("brewing_vat_2"), find("brewing_vat_3"), find("brewing_vat_4"))
    val barrels =
        listOf(find("brewing_barrel_1"), find("brewing_barrel_2"), find("brewing_barrel_3"), find("brewing_barrel_4"))
    val valves = listOf(find("vat_valve_1"), find("vat_valve_2"), find("vat_valve_3"), find("vat_valve_4"))
}

internal object BrewingObjs : ObjReferences() {
    val bucket_water = find("bucket_water")
    val bucket = find("bucket_empty")
    val barley_malt = find("barley_malt")
    val ale_yeast = find("ale_yeast")
    val pot_empty = find("pot_empty")
    val the_stuff = find("brew_hyper_yeast")
    val beer_glass = find("beer_glass")
    val calquat_keg = find("calquat_fruit_keg_empty")
    val kelda_hops = find("kelda_hops")
    val kelda_stout = find("kelda_stout")
    val coins = find("coins")

    val byName: Map<String, ObjType> = BrewingData.objNames.associateWith { find(it) }
}

internal object BrewingNpcs : NpcReferences() {
    val blandebir = find("blandebir")
}

internal object BrewingVarBits : VarBitReferences() {
    val vats =
        listOf(
            find("brewing_vat_varbit_1"),
            find("brewing_vat_varbit_2"),
            find("brewing_vat_varbit_3"),
            find("brewing_vat_varbit_4"),
        )
    val barrels =
        listOf(
            find("brewing_barrel_varbit_1"),
            find("brewing_barrel_varbit_2"),
            find("brewing_barrel_varbit_3"),
            find("brewing_barrel_varbit_4"),
        )
}

/**
 * Server varps (skilling ids 65993-65996, saved): one per vat. Bits 0-29 hold the ingredient counts
 * while filling (0-2 water, 3-4 malt, 5-7 main ingredient) and the fermentation start minute
 * once the yeast is in; bit 30 is "the stuff".
 */
internal object BrewingVarps : VarpReferences() {
    val vats = listOf(find("brew_vat_1"), find("brew_vat_2"), find("brew_vat_3"), find("brew_vat_4"))
}

internal object BrewingVarpBuilds : VarpBuilder() {
    init {
        build("brew_vat_1")
        build("brew_vat_2")
        build("brew_vat_3")
        build("brew_vat_4")
    }
}
