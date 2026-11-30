package org.rsmod.content.quests.gardenoftranquillity

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid

/**
 * Garden of Tranquillity stages, in the cache quest varbit `garden_quest` (db end state 60). The
 * seeds and statues can be gathered in any order, so they live in the cache sub-varbits of
 * `garden_varp_1` / `garden_varp_2` (see [GotqVarBits]); the main stage only moves at the Wise Old
 * Man, Ellamaria's final check and the end.
 */
internal object GotqStage {
    const val STARTED = 10
    /** The Wise Old Man told the story without the ring there: bring him the Ring of Charos. */
    const val BRING_RING = 20
    /** The diplomacy test was failed (it can be retaken). */
    const val QUIZ_FAILED = 30
    /** Ring of Charos(a): gather the seeds and statues, plant the garden. */
    // Quest Helper (QH sync; unstarted for Ryan): 10-30 the Wise Old Man (ours 10 / 20 bring the
    // ring / 30 quiz failed: QH keys, so QH shows its step), 40 making the garden.
    const val RING_ACTIVE = 40
    /** Everything grown and placed: fetch King Roald. */
    const val FETCH_ROALD = 50
    const val COMPLETE = 60
}

/** Values of the per-gardener sub-varbits (ours; the cache only gives the bit ranges). */
internal object GotqSub {
    /** Elstan / Lyra / Kragen: agreed to grow their crop. */
    const val AGREED = 1
    /** Elstan: marigolds planted in his patch after agreeing. */
    const val PLANTED = 2
    /** Lyra / Kragen: seeds handed over. */
    const val GIVEN = 2
    /** Elstan: delphinium seeds handed over. */
    const val ELSTAN_GIVEN = 3

    /** Dantaera: you may take the shoot / the shoot has been cut. */
    const val DANTAERA_ALLOWED = 1
    const val DANTAERA_CUT = 2

    /** Brother Althric: told to throw the "talisman" away / the seeds may be taken. */
    const val ALTHRIC_TOLD = 1
    const val ALTHRIC_ALLOWED = 2

    /**
     * Bernald (also drives `garden_burthorpe_vines`: 0-3 diseased, 4-5 cured): the deal, the plain
     * cure tried, told about Alain, vines cured, seeds given.
     */
    const val BERNALD_DEAL = 1
    const val BERNALD_TRIED = 2
    const val BERNALD_ALAIN = 3
    const val BERNALD_CURED = 4
    const val BERNALD_GIVEN = 5

    /** Statue varbits (Lumbridge / Falador multiloc 0 = statue there; garden multiloc 2 = placed). */
    const val STATUE_HOME = 0
    const val STATUE_ON_TROLLEY = 1
    const val STATUE_PLACED = 2

    /** `garden_trolley_varbit` (the `garden_trolley` multinpc): empty, Saradomin, king. */
    const val TROLLEY_EMPTY = 0
    const val TROLLEY_SARADOMIN = 1
    const val TROLLEY_KING = 2
}

internal val GARDEN_OF_TRANQUILLITY =
    QuestDef(
        name = "Garden of Tranquillity",
        varbit = { GotqVarBits.quest },
        complete = GotqStage.COMPLETE,
        questPoints = 2,
        rewards =
            listOf(
                "5,000 Farming XP",
                "Ring of Charos (a)",
                "An apple tree seed and an acorn",
                "5 guam seeds",
                "A compost potion",
                "White tree fruit to pick",
            ),
        scrollObj = { GotqObjs.ring_a },
        listRow = "quest_gardenoftranquillity",
    )

internal val Player.gotqStage: Int
    get() = questState(GARDEN_OF_TRANQUILLITY)

internal fun Player.setSub(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(this, varbit, value)
}

internal object GotqCoords {
    val QUEEN = CoordGrid(3229, 3477, 0)
    /** The palace's north backyard, outside the garden's north archway (x 3230, z 3491). */
    // Authored: where a statue arrives once it leaves Lumbridge / Falador (the Wiki: "the scene
    // will immediately change to the north backyard of Varrock Palace").
    val BACKYARD_TROLLEY = CoordGrid(3230, 3494, 0)
    val BACKYARD_PLAYER = CoordGrid(3230, 3495, 0)
    /** Authored: the trolley appears next to the statue, on the walkway side. */
    val LUMBRIDGE_TROLLEY = CoordGrid(3231, 3218, 0)
    val FALADOR_TROLLEY = CoordGrid(2965, 3382, 0)
    /** Garden plinths: the king's (1x1, north-east, against the wall), Saradomin's (2x1, centre). */
    val KING_PLINTH = CoordGrid(3233, 3487, 0)
    val SARADOMIN_PLINTH = CoordGrid(3229, 3479, 0)
    val EDGEVILLE_WELL = CoordGrid(3084, 3502, 0)
    val TRELLIS = CoordGrid(3228, 3471, 0)
    /** The garden (orchid pots, plinths, patches) for the final cutscene. */
    val GARDEN_PLAYER = CoordGrid(3230, 3485, 0)
    val GARDEN_KING = CoordGrid(3230, 3484, 0)
}

internal object GotqNpcs : NpcReferences() {
    val queen = find("queen_ellamaria")
    /** The Wise Old Man spawns as `wom_multi` (op-less base); Talk-to is forwarded. */
    val wom_multi = find("wom_multi")
    val wise_old_man = find("wise_old_man")
    val elstan = find("elstan")
    val lyra = find("lyra")
    val kragen = find("kragen")
    val dantaera = find("dantaera")
    /** Alain, the Taverley tree patch gardener. */
    val alain = find("farming_gardener_tree_1")
    val bernald = find("bernald")
    val althric = find("brother_althric")
    val king = find("king_roald")
    val king_cutscene = find("king_roald_cutscene")
    /** Multinpc on `garden_trolley_varbit`: empty / Saradomin / king (Push, Pull, Big-push, Place). */
    val trolley = find("garden_trolley")
    val billy = find("garden_cutscene_guard_1")
    val bob = find("garden_cutscene_guard_2")
    val pkmaster = find("garden_cutscene_aggressor")
}

internal object GotqObjs : ObjReferences() {
    val ring = find("ring_of_charos")
    val ring_a = find("ring_of_charos_unlocked")
    val list = find("garden_list")
    val trolley = find("garden_trolley_obj")
    val seed_rose_white = find("garden_rosebush_seed_white")
    val seed_rose_red = find("garden_rosebush_seed_red")
    val seed_rose_pink = find("garden_rosebush_seed_pink")
    val seed_vine = find("garden_vine_seed")
    val seed_delphinium = find("garden_delphinium_seed")
    val seed_orchid_pink = find("garden_orchid_pink_seed")
    val seed_orchid_yellow = find("garden_orchid_yellow_seed")
    val seed_snowdrop = find("garden_snowdrop_seed")
    val shoot = find("garden_white_tree_shoot")
    val shoot_pot = find("garden_white_tree_plantpot_shoot")
    val shoot_pot_watered = find("garden_white_tree_plantpot_shoot_watered")
    val sapling = find("garden_white_tree_plantpot_sapling")
    val fruit = find("garden_white_tree_fruit")
    val rune_shards = find("rune_shards")
    val rune_dust = find("rune_dust")
    val plant_cure = find("plant_cure")
    val plant_cure_strong = find("plant_cure_strong")
    val vial = find("vial_empty")
    val rune_essence = find("blankrune")
    val pure_essence = find("blankrune_high")
    val hammer = find("hammer")
    val chisel = find("chisel")
    val pestle = find("pestle_and_mortar")
    val fishing_rod = find("fishing_rod")
    val fly_fishing_rod = find("fly_fishing_rod")
    val oily_fishing_rod = find("oily_fishing_rod")
    val secateurs = find("secateurs")
    val magic_secateurs = find("fairy_enchanted_secateurs")
    val rake = find("rake")
    val dibber = find("dibber")
    val spade = find("spade")
    val trowel = find("gardening_trowel")
    val watering_cans = (0..8).map { find("watering_can_$it") }
    val marigold = find("marigold")
    /** Noted gathering (a player toggle) notes harvested marigolds. */
    val marigold_noted = find("cert_marigold")
    val compost_potion = find("supercompost_potion_4")
    val apple_seed = find("apple_tree_seed")
    val acorn = find("acorn")
    val guam_seed = find("guam_seed")
}

internal object GotqLocs : LocReferences() {
    val delphiniums = find("garden_delphinium_patch")
    val rose_white = find("garden_rosebush_patch_white")
    val rose_red = find("garden_rosebush_patch_red")
    val rose_pink = find("garden_rosebush_patch_pink")
    val orchid_pink = find("garden_orchid_pink_patch")
    val orchid_yellow = find("garden_orchid_yellow_patch")
    val white_tree = find("garden_white_tree_patch")
    val snowdrops = find("garden_snowdrop_patch")
    val vines = find("garden_vine_patch")
    /** Falador square's Saradomin statue (0 = there, 1/2 = bare plinth). */
    val falador_statue = find("falador_statue_saradomin")
    /** The other Saradomin statue, north of Falador ("Nothing interesting happens."). */
    val falador_north_statue = find("fai_falador_saradomin_statue")
    /** Lumbridge's statue of a king (0 = there) and the queen next to it. */
    val lumbridge_statue = find("garden_lumbridge_statue")
    val queen_statue = find("garden_queen_statue")
    /** The garden plinths (multilocs) and their Inspect children. */
    val king_plinth = find("garden_king_statue_multi")
    val saradomin_plinth = find("garden_saradomin_statue_multi")
    val king_plinth_empty = find("garden_king_statue_plinth")
    val saradomin_plinth_empty = find("garden_saradomin_statue_plinth")
    val burthorpe_vines = find("garden_burthorpe_vines")
    val roses_red = find("garden_roses_red")
    val roses_pink = find("garden_roses_pink")
    val roses_white = find("garden_roses_white")
    /** The last White Tree, on Ice Mountain. */
    val dead_white_tree = find("garden_white_tree_dead")
    /** Edgeville's well (the type is shared with Burthorpe's: matched by coords). */
    val well = find("well")
    val trellis = find("garden_trellis_concave_shortcut")
}

internal object GotqVarBits : VarBitReferences() {
    val quest = find("garden_quest")
    val billybob = find("garden_cutscene_billybob")
    val statue_saradomin = find("garden_saradomin_statue_varbit")
    val statue_king = find("garden_king_statue_varbit")
    val trolley = find("garden_trolley_varbit")
    val ring_in_well = find("garden_ring_in_well_varbit")
    val elstan = find("garden_elstan_varbit")
    val lyra = find("garden_lyra_varbit")
    /** Onions planted for Lyra in Morytania's veg patches (farming_veg_patch_7 / 8). */
    val lyra_patch_7 = find("garden_patch_7_varbit")
    val lyra_patch_8 = find("garden_patch_8_varbit")
    val kragen = find("garden_kragen_varbit")
    /** Cabbages planted for Kragen in Ardougne's veg patches (farming_veg_patch_5 / 6). */
    val kragen_patch_5 = find("garden_kragen_patch_5_varbit")
    val kragen_patch_6 = find("garden_kragen_patch_6_varbit")
    val dantaera = find("garden_dantaera_varbit")
    val althric = find("garden_althric_varbit")
    val rose_red = find("garden_rosebush_red_varbit")
    val rose_white = find("garden_rosebush_white_varbit")
    val rose_pink = find("garden_rosebush_pink_varbit")
    val delphiniums = find("garden_delphiniums_varbit")
    val snowdrops = find("garden_snowdrops_varbit")
    val orchid_pink = find("garden_orchids_pink_varbit")
    val white_tree = find("garden_white_tree_varbit")
    val orchid_yellow = find("garden_orchids_yellow_varbit")
    val vines = find("garden_vines_varbit")
    val bernald = find("garden_bernald_varbit")
}

internal object GotqVarps : VarpReferences() {
    /** Server varp (65000, skilling range 65000-65099): the garden's last processed farming growth tick. */
    val growth = find("gotq_growth")
}

internal object GotqVarpBuilds : VarpBuilder() {
    init {
        build("gotq_growth")
    }
}
