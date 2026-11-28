package org.rsmod.content.quests.digsite

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences

// Every cache ref The Dig Site uses (re-check after cache updates).

internal object DigNpcs : NpcReferences() {
    /** The three examiners in the Exam Centre (02 / 03 are quest spawns, Wiki map). */
    val examiner = find("examiner")
    val examiner2 = find("qip_digsite_examiner_02")
    val examiner3 = find("qip_digsite_examiner_03")
    /** Green top, lost an animal skull (world spawn 3363,3397). */
    val student_skull = find("student1")
    /** Purple skirt, lost her teddy (world spawn 3348,3424; the type with Pickpocket). */
    val student_teddy = find("student2")
    /** Orange shirt, lost his special cup (world spawn 3370,3416). */
    val student_cup = find("student3")
    val terry = find("archaeological_expert")
    val panning_guide = find("panning_guide")
    val researcher = find("qip_digsite_researcher")
    val workman1 = find("digworkman1")
    val workman3 = find("qip_digsite_digworkman_03")
    val workman4 = find("qip_digsite_digworkman_04")
    val doug = find("digworkman2")
    val curator = find("curator")
}

internal object DigObjs : ObjReferences() {
    val letter_unstamped = find("digplainletter")
    val letter_sealed = find("recommendedletter")
    val cert1 = find("level1certificate")
    val cert2 = find("level2certificate")
    val cert3 = find("level3certificate")
    val trowel = find("trowel")
    val rockpick = find("rockpick")
    val specimen_jar = find("specimen_jar")
    val specimen_brush = find("specimen_brush")
    val skull = find("rock_sample1")
    val special_cup = find("rock_sample2")
    val teddy = find("rock_sample3")
    val tray_empty = find("tray_empty")
    val tray_gold = find("tray_gold")
    val tray_mud = find("tray_mud")
    val talisman = find("digtalisman")
    val invitation = find("digexpertscroll")
    val tablet = find("zarosstonetablet")
    val powder = find("unidentified_powder")
    val ammonium_nitrate = find("ammonium_nitrate")
    val liquid = find("unidentified_liquid")
    val nitroglycerin = find("nitroglycerin")
    val ground_charcoal = find("ground_charcoal")
    val mixed_chemicals = find("precharcoalmixture")
    val mixed_charcoal = find("postcharcoalmixture")
    val compound = find("digcompound")
    val arcenia_root = find("arcenia_root")
    val chest_key = find("digchestkey")
    val charcoal = find("charcoal")
    val pestle = find("pestle_and_mortar")
    val vial = find("vial_empty")
    val tinderbox = find("tinderbox")
    val rope = find("rope")
    val spade = find("spade")
    val leather_gloves = find("leather_gloves")
    val leather_boots = find("leather_boots")
    val opal = find("opal")
    val uncut_opal = find("uncut_opal")
    val gold_bar = find("gold_bar")
    val nuggets = find("nuggets")
    val gold_ore = find("gold_ore")
    val coins = find("coins")
    val chocolate_cake = find("chocolate_cake")
    val fruit_blast = find("fruit_blast")
    val oyster = find("oystershell")
    val uncut_jade = find("uncut_jade")
    val bones = find("bones")
    val needle = find("needle")
    val rotten_apple = find("rottenapples")
    val broken_glass = find("digsiteglass")
    val broken_arrow = find("digsitearrow")
    val buttons = find("digsitebuttons")
    val cracked_sample = find("cracked_sample")
    val old_tooth = find("old_tooth")
    val rusty_sword = find("digsitesword")
    val broken_staff = find("digsitestaff")
    val broken_armour = find("digsitearmour2")
    val damaged_armour = find("digsitearmour1")
    val ceramic_remains = find("digsitepottery")
    val belt_buckle = find("digsitebuckle")
    val old_boot = find("old_boot")
    val vase = find("digsitevase")
    val copper_ore = find("copper_ore")
    val bowl = find("bowl_empty")
    val jug = find("jug_empty")
    val pot = find("pot_empty")
    val clay = find("clay")
    val black_med_helm = find("black_med_helm")
    val iron_knife = find("iron_knife")
    val pie_dish = find("piedish")
    val bronze_spear = find("bronze_spear")
    val iron_dagger = find("iron_dagger")
    /** Cups of tea the panning guide takes (Wiki: cup of tea; nettle tea grumbled at). */
    val teas = listOf(find("cup_of_tea"), find("poh_claycup_tea"), find("poh_chinacup_tea"), find("poh_giltchinacup_tea"))
    val nettle_teas = listOf(find("cup_of_nettletea"), find("cup_of_nettletea_milky"))
    val pickaxes =
        listOf(
            find("bronze_pickaxe"),
            find("iron_pickaxe"),
            find("steel_pickaxe"),
            find("black_pickaxe"),
            find("mithril_pickaxe"),
            find("adamant_pickaxe"),
            find("rune_pickaxe"),
            find("dragon_pickaxe"),
        )
}

internal object DigLocs : LocReferences() {
    /** The two Exam Centre cupboards: north wall (z 3337) rock pick, south wall (z 3332) jar. */
    val cupboards_shut = listOf(find("qip_digsite_samplecupboardshut"), find("qip_digsite_cupboardshut"))
    val cupboards_open = listOf(find("qip_digsite_samplecupboardopen"), find("qip_digsite_cupboardopen"))
    val bookcase = find("qip_digsite_bookcase_low_digbookcase")
    val sacks = find("digsitesacks")
    /** The bush hiding the teddy (3357,3372); the rest are plain `digsitebush`. */
    val teddy_bush = find("digsitebushsample")
    val bush = find("digsitebush")
    val panning_point = find("panning_point")
    val specimen_tray = find("specimen_tray")
    val soils = listOf(find("digdugupsoil1"), find("digdugupsoil2"), find("digdugupsoil3"))
    /** Children of the `digbarrelclosed` multiloc on `itdigsitebarrel` (0 shut, 1 open). */
    val barrel = find("qip_digsite_barrel")
    val barrel_open = find("qip_digsite_barrel_open")
    val chest_closed = find("digchestclosed")
    val chest_open = find("digchestopen")
    /** The west winch (3352,3417) and the north-east one (3370,3428). */
    val winch_west = find("digwinch1")
    val winch_north = find("digwinch2")
    /** Doug's chamber rope (north-east winch) and the west chamber rope. */
    val rope_north = find("winchladder1")
    val rope_west = find("winchladder2")
    val bricks = find("digblastbrick")
    /** Child of the tablet multiloc on `itdigsitetablet` (0 shows it). */
    val tablet = find("qip_digsite_zaros_stone_tablet_01")
}

internal object DigVarps : VarpReferences() {
    /** Cache quest varp (131); db end state 9. */
    val quest = find("itexamlevel")
    /** Server varp (65945), bits in [DigSite] companion (students, answers, shafts, compound). */
    val progress = find("dig_progress")
}

internal object DigVarpBuilds : VarpBuilder() {
    init {
        build("dig_progress")
    }
}

internal object DigVarBits : VarBitReferences() {
    /** Bits of the cache varp `itdigsitemulti`. */
    val tea = find("itdigsitetea")
    val winch_west = find("itdigsitewinch1")
    val winch_north = find("itdigsitewinch2")
    /** Drives the barrel multiloc (1 = lid off). */
    val barrel = find("itdigsitebarrel")
    /** Drives the tablet multiloc (1 = taken). */
    val tablet = find("itdigsitetablet")
    /** Doug told you about the explosive mixture. */
    val hint = find("itdigsitehint")
    /** Terry wrote the invitation. */
    val expert_letter = find("itexpertletter")
    val examiner_letter = find("itexaminerletter")
    val curator_letter = find("itcuratorletter")
    /** The purple-skirt student: 0, 1 asked about the teddy, 2 teddy returned. */
    val teddy = find("itdigsiteteddy")
}

internal object DigSeqs : SeqReferences() {
    val trowel = find("farming_trowel_dig")
    val rockpick = find("vm_player_use_rockpick")
    val brush = find("vm_player_use_specimen_brush")
    val panning = find("qip_digsite_panning_01")
    val winch = find("human_turn_iron_winch")
}
