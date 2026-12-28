package org.rsmod.content.skills.farming

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

internal object FarmingObjs : ObjReferences() {
    val rake = find("rake")
    val dibber = find("dibber")
    val spade = find("spade")
    val weeds = find("weeds")
    val compost = find("bucket_compost")
    val supercompost = find("bucket_supercompost")
    val ultracompost = find("bucket_ultracompost")
    val volcanic_ash = find("fossil_volcanic_ash")
    /** A plant pot filled with soil (Seedlings' `filled_pot`). */
    val soil_pot = find("plantpot_compost")
    val bucket = find("bucket_empty")
    val secateurs = find("secateurs")
    val trowel = find("gardening_trowel")
    val plantpot = find("plantpot_empty")
    val magic_secateurs = find("fairy_enchanted_secateurs")

    /** Compost potion(1)-(4) by doses - 1 (Wiki "Compost potion"), and the vial the last leaves. */
    val compost_potions: List<ObjType> = (1..4).map { find("supercompost_potion_$it") }
    val vial = find("vial_empty")

    /** Enlightened Journey: Auguste's willow sapling and the branches a farmed willow grows. */
    val auguste_sapling = find("zep_plantpot_willow_sapling")
    val willow_branch = find("willow_branch")

    /** Watering cans by charges remaining (index 0 = empty). */
    val watering_cans: List<ObjType> = (0..8).map { find("watering_can_$it") }

    /** Tree roots by tree crop key (Wiki "Tree roots (Farming)"). */
    val roots: Map<String, ObjType> = listOf("oak", "willow", "maple", "yew", "magic").associateWith { find("${it}_roots") }

    val byName: Map<String, ObjType> =
        (FarmingData.crops.flatMap { listOfNotNull(it.seed, it.produce, it.payment, it.logs.ifEmpty { null }) } +
                FarmingData.compostables + FarmingData.supercompostables)
            .distinct()
            .associateWith { find(it) }
}

internal object FarmingLocs : LocReferences() {
    val byName: Map<String, LocType> =
        (FarmingData.patches.flatMap { it.locs } + FarmingData.bins.map { it.loc })
            .distinct()
            .associateWith { find(it) }

    /**
     * The Woodcutting Guild's redwood: its woodcutting params (level 90, 380 xp, redwood logs and the
     * redwood axe success rates, set by the woodcutting module) are reused for the farmed redwood.
     */
    val guild_redwood = find("redwoodtree_l")
}

/** Alexandra (Wiki): protects the redwood for 6 dragonfruit, removes it for 2,000 coins. */
internal object RedwoodNpcs : NpcReferences() {
    val alexandra = find("farming_gardener_farmguild_redwood")
}

internal object RedwoodObjs : ObjReferences() {
    val coins = find("coins")
}

internal object FarmingNpcs : NpcReferences() {
    val leprechaun = find("farming_tools_leprechaun")

    /** Gardeners with a Pay op (patch protection). */
    val gardeners =
        listOf(
            "farming_gardener_cactus",
            "elstan",
            "dantaera",
            "kragen",
            "lyra",
            "francis",
            "garth",
            "farming_gardener_fruit_1",
            "farming_gardener_fruit_2",
            "farming_gardener_fruit_4",
            "farming_gardener_fruit_tree_5",
            "farming_gardener_hops_1",
            "farming_gardener_hops_3",
            "farming_gardener_hops_4",
            "farming_gardener_bush_1",
            "farming_gardener_bush_2",
            "farming_gardener_bush_3",
            "farming_gardener_bush_4",
            "farming_gardener_tree_1",
            "farming_gardener_tree_2",
            "farming_gardener_tree_3_02",
            "farming_gardener_tree_4",
            "farming_gardener_tree_gnome",
            // Wiki "Taylor": the Farming Guild gardener by the celastrus patch; protects a
            // celastrus tree for 8 potato cactus (the celastrus crop row's payment).
            "farming_gardener_farmguild_celastrus",
            "fossil_squirrel_gardener1",
            "fossil_squirrel_gardener2",
            "fossil_squirrel_gardener3",
            // Locus Oasis hardwood patch: Marcellus after The Ribbiting Tale (his farmer form).
            "frog_quest_marcellus_farmer",
        )
            .map { find(it) }
}

internal object FarmingSeqs : SeqReferences() {
    val rake = find("farming_raking")
    val dibbing = find("farming_seed_dibbing")
    val watering = find("farming_watering")
    val dig = find("human_dig")
    val pick = find("picking_low")
    val check = find("human_pickupfloor")
    val bin = find("human_pickuptable")
    val compost = find("farming_pour_water")
}

internal object FarmingVarBits : VarBitReferences() {
    val byName: Map<String, VarBitType> =
        (FarmingData.patches.map { it.transmit } + FarmingData.bins.map { it.transmit })
            .distinct()
            .associateWith { find(it) }
}

/** Enlightened Journey's "Auguste's sapling planted" flag (he won't sell another after this). */
internal object FarmingQuestVarBits : VarBitReferences() {
    val zep_sapling_check = find("zep_sapling_check")
}

/** Barbarian Training's Farming lessons (0 untaught, 1 taught, 2 done, 3 reported to Otto). */
internal object FarmingBarbarianVarBits : VarBitReferences() {
    val planting = find("brut_farming_planting")
    val smashing = find("brut_farming_smashing")
    val smash_automatically = find("brut_smash_pots_automatically")
    val dibber_failed = find("brut_dibber_failed_attempts")
}

internal object FarmingTimers : TimerReferences() {
    val refresh = find("farming_refresh")
}

/** Saved per character (world symbol range 65700-65899: varps 65710-65768). */
internal object FarmingVarpBuilds : VarpBuilder() {
    init {
        for (name in FarmingData.varpNames) {
            build(name)
        }
    }
}

internal object FarmingVarps : VarpReferences() {
    val byName: Map<String, VarpType> = FarmingData.varpNames.associateWith { find(it) }
}

internal object FarmingNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<FarmingNpcSpawns>("npcs.toml")
    }
}

/** Wiki "Scarecrow" / "Hay sack": the build's items. */
internal object ScarecrowObjs : ObjReferences() {
    val sack = find("sack_empty")
    /** "Hay sack" (an empty sack filled at a haystack). */
    val hay_sack = find("scarecrow_torso")
    /** "Hay sack" with the bronze spear through it. */
    val torso_spear = find("scarecrow_torso_spear")
    val scarecrow = find("scarecrow_complete")
    val bronze_spear = find("bronze_spear")
    val watermelon = find("watermelon")
    /** Wiki trivia: any other spear gets "Waste this spear on a scarecrow? ...". */
    val other_spears =
        listOf(
            find("iron_spear"), find("steel_spear"), find("black_spear"), find("mithril_spear"),
            find("adamant_spear"), find("rune_spear"), find("dragon_spear"),
        )
}

/** Wiki "Hay sack": an empty sack used on a haystack or hay bale. */
internal object ScarecrowLocs : LocReferences() {
    val hay =
        listOf(
            find("haystack"), find("haystack2"), find("haystack3"), find("haybail"),
            find("hay_bale"), find("hay_bale_stack"),
        )
}

/**
 * Disease cures (Wiki "Plant cure", "Secateurs", "Disease (Farming)"): the plant cure leaves its
 * vial (Wiki: "Plant cure vials are now smashed upon use if auto-smashing vials is enabled"); a
 * pruned maple or magic tree drops its own leaves (Wiki "Maple tree (Farming)" / "Magic tree
 * (Farming)" drop tables: 1, Always, "Diseased"), any other tree or bush plain leaves (Wiki
 * "Leaves": from "using any secateurs to cure any bush or tree of disease", 1, Always).
 */
internal object DiseaseObjs : ObjReferences() {
    val plant_cure = find("plant_cure")
    val vial = find("vial_empty")
    val leaves: Map<String, ObjType> = mapOf("maple" to find("leaves_maple"), "magic" to find("leaves_magic"))
    val plain_leaves = find("leaves")
}

/**
 * Cache seq names: the plant cure pour, and the pruning swings with plain / magic secateurs. Which
 * of the cache's six pruning heights a patch uses is not on the Wiki: the mid swing is a reading.
 */
internal object DiseaseSeqs : SeqReferences() {
    val plant_cure = find("farming_plant_cure")
    val prune = find("pruning_mid")
    val prune_magic = find("pruning_mid_fairy")
}

/** Lunar Cure Plant cast on a patch (Farming.curePlantSpell). */
internal object CurePlantComps : ComponentReferences() {
    val spell = find("magic_spellbook:cure_plant")
}

internal object CurePlantObjs : ObjReferences() {
    val spell = find("66_cure_plant")
}

internal object CurePlantSeqs : SeqReferences() {
    val cast = find("quest_lunar_cure_plant")
}

internal object CurePlantSpots : SpotanimReferences() {
    val spot = find("quest_lunar_cure_plant_spot")
}

/** Lunar Fertile Soil cast on a patch (Farming.fertileSoil). */
internal object FertileSoilComps : ComponentReferences() {
    val spell = find("magic_spellbook:fertile_soil")
}

internal object FertileSoilObjs : ObjReferences() {
    val spell = find("83_treat_soil")
}

internal object FertileSoilSeqs : SeqReferences() {
    val cast = find("quest_lunar_spell_raining_fertile_soil")
}

internal object FertileSoilSpots : SpotanimReferences() {
    val spot = find("quest_lunar_spellbook_fertile_soil_spot_anim")
}
