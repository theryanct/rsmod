package org.rsmod.content.quests.legends

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences

internal object LegendsVarps : VarpReferences() {
    /** The quest varp (Quest Helper LegendsQuest: 0..75). */
    val quest = find("legendsquest")

    /** Server varp (world 65830): [LegendsQuest] progress bits (map sections, ...). */
    val progress = find("legends_progress")
}

internal object LegendsVarpBuilds : VarpBuilder() {
    init {
        build("legends_progress")
    }
}

internal object LegendsNpcs : NpcReferences() {
    val guard1 = find("legends_guild_guard1")
    val guard2 = find("legends_guild_guard2")
    val radimus = find("radimus_erkle")
    val forester_m = find("jungleforester_m")
    val forester_f = find("jungleforester_f")
    val gujuo = find("gujuo")
    val ungadulu_bad = find("ungadulu_bad")
    val ungadulu_good = find("ungadulu_good")
    val nezikchened = find("nezikchened")
    val ranalph = find("ranalph_devere")
    val irvig = find("irvig_senay")
    val san = find("san_tojalon")
    val boulder = find("boulder_legends")
    val echned = find("echned_zekin")
    val viyeldi = find("viyeldi")

    val guards = listOf(guard1, guard2)
    val foresters = listOf(forester_m, forester_f)
}

internal object LegendsObjs : ObjReferences() {
    val notes = find("thkaramjamap")
    val notes_complete = find("thkaramjamapcomp")
    val machete = find("machette")
    val papyrus = find("papyrus")
    val charcoal = find("charcoal")
    val bullroarer = find("bullroarer")
    val coins = find("coins")
    val scrawled_note = find("scrawled_note1")
    val scribbled_note = find("scrawled_note2")
    val scrumpled_note = find("scrawled_note3")
    val sketch = find("goldbowlpic")
    val gold_bar = find("gold_bar")
    val hammer = find("hammer")
    val bowl = find("goldbowl_empty")
    val bowl_water = find("goldbowl_water")
    val bowl_blessed = find("goldbowlbless_empty")
    val bowl_blessed_water = find("goldbowlbless_water")
    val bowl_pure = find("goldbowlbless_pure")
    val reed = find("reed_hollow")
    val bucket_water = find("bucket_water")
    val lockpick = find("lockpick")
    val soul_rune = find("soulrune")
    val mind_rune = find("mindrune")
    val earth_rune = find("earthrune")
    val law_rune = find("lawrune")
    val opal = find("opal")
    val jade = find("jade")
    val red_topaz = find("red_topaz")
    val sapphire = find("sapphire")
    val emerald = find("emerald")
    val ruby = find("ruby")
    val diamond = find("diamond")
    val binding_book = find("book_of_binding")
    val yommi_seeds = find("yommiseeds")
    val yommi_seeds_germ = find("yommiseeds_germ")
    val vial_water = find("vial_water")
    val vial_empty = find("vial_empty")
    val ardrigal = find("ardrigal")
    val snake_weed = find("snake_weed")
    val ardrigal_mix = find("ardrigal_sol")
    val snake_weed_mix = find("snakeweed_sol")
    val bravery_potion = find("bravery_pot")
    val chunk = find("heartcrystal_sectiona")
    val hunk = find("heartcrystal_sectionb")
    val lump = find("heartcrystal_sectionc")
    val heart = find("heartcrystal")
    val heart_glow = find("heartcrystal_glow")
    val dark_dagger = find("deathdagger")
    val glowing_dagger = find("deathdaggerdone")
    val holy_force = find("holyforce")

    /** What Echned can be dealt with: without any of them he gives a dagger. */
    val echned_means = listOf(dark_dagger, glowing_dagger, holy_force)
    val blue_hat = find("viyeldihat")
    val yommi_totem = find("thtotempole")
    val gilded_totem = find("thtotempolegift")
    /** "Rune or higher" (the Wiki) cuts the Yommi tree. */
    val axes = listOf(find("rune_axe"), find("dragon_axe"), find("infernal_axe"), find("3a_axe"), find("crystal_axe"))
    val rope = find("rope")
    val unpowered_orb = find("stafforb")
    val spell_water = find("56_charge_water_orb")
    val spell_earth = find("60_charge_earth_orb")
    val spell_fire = find("63_charge_fire_orb")
    val spell_air = find("66_charge_air_orb")

    /** "Ordered in stature": the cut gems by their Crafting level. */
    val gems = listOf(opal, jade, red_topaz, sapphire, emerald, ruby, diamond)
}

internal object LegendsLocs : LocReferences() {
    val gate_left = find("legendsguildgatel")
    val gate_right = find("legendsguildgater")
    val doors = listOf(find("legendsguilddoorl"), find("legendsguilddoorr"))
    val cupboard = find("legends_cupboard")
    val cupboard_open = find("legends_cupboardopen")
    val mossy_rocks = listOf(find("lgshamancaverock1"), find("lgshamancaverock2"), find("lgshamancaverock3"))
    val cave_exits = listOf(find("shaman_entrance_cavel"), find("shaman_entrance_caver"))
    val fire_walls = listOf(find("lqfirewall_straight"), find("lqfirewall_diagonal"))
    val table = find("shaman_small_table")
    val bed = find("shaman_poor_bed")
    val crate = find("shaman_crate")
    val reeds = find("tall_reeds")
    val pool = find("sacred_water")
    val bookcase = find("shaman_bookcase")
    val crevice = find("shaman_cave_crevice")
    val lockpick_gates = listOf(find("lglockpickgatebottoml"), find("lglockpickgatebottomr"))
    val boulders = listOf(find("mine_test_boulder1"), find("mine_test_boulder2"), find("mine_test_boulder3"))
    val strength_gates = listOf(find("lgstrengthtrialgatel"), find("lgstrengthtrialgater"))
    val jagged_wall = find("crumbled_wall")
    val marked_wall = find("lgancientwalldoor")
    val gem_rock = find("lg_gemplacerock")
    val skeleton = find("lg_dwarfremains")
    val magic_gate = find("lgmagictrialgateclosed")
    val winch = find("lg_winchdown_norope")
    val winch_rope = find("lg_winchdown_rope")
    val climbing_rope = find("lgclimbrope_viyeldicaves")
    val furnace = find("furnace_legendsquest")
    val eye_rock = find("dragons_eye_rock")
    val recess = find("heart_recess_empty")
    val recess_full = find("heart_recess_full")
    val barrier = find("legendsquest_force_barrier")
    val source_pool = find("lgwaterpool")
    val soil = find("fertilesoil")
    val tree_sapling = find("yommitree_sapling")
    val tree_adult = find("yommitree_adult")
    val tree_felled = find("yommitree_felled")
    val tree_trimmed = find("yommitree_trimmed")
    val tree_totem = find("yommitree_totem")
    val totem_old = find("lg_ord_totem_pole")
    val totem_evil = find("lg_totem_pole_evil")
    val totem_good = find("lg_totem_pole_good")
    val ledges = listOf(find("rocky_ledge"), find("rocky_ledge1"), find("rocky_ledge2"))
    val rocks = listOf(find("viycaves_climbrock1"), find("viycaves_climbrock2"), find("viycaves_climbrock3"))
}

internal object LegendsComponents : ComponentReferences() {
    val charge_water = find("magic_spellbook:charge_water_orb")
    val charge_earth = find("magic_spellbook:charge_earth_orb")
    val charge_fire = find("magic_spellbook:charge_fire_orb")
    val charge_air = find("magic_spellbook:charge_air_orb")
}

internal object LegendsSeqs : SeqReferences() {
    val swing = find("human_bullroarer")
    val smith = find("human_smithing")
}
