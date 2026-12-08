package org.rsmod.content.quests.contact

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.obj.ObjType

internal object ContactNpcs : NpcReferences() {
    val high_priest_vis = find("ics_little_hipriest_vis")
    /** The spawned base (multinpc on ics_little_var); Icthlarin's Little Helper forwards it too. */
    val high_priest_town = find("ics_little_hipriest_town")
    val jex = find("contact_jex_nospots")
    val maisa_base = find("contact_maisa_multi")
    val maisa = find("contact_maisa")
    val osman = find("osman")
    val osman_desert = find("contact_osman_desert_multi")
    val osman_cave = find("contact_osman_cave_instance")
    val guard_male = find("contact_guard_male_01_multi")
    val guard_female = find("contact_guard_female_01_multi")
    val guard_male_vis = find("contact_sophanem_guard_male_01")
    val guard_female_vis = find("contact_sophanem_guard_female_01")
    val coenus = find("contact_menaphos_guard_head")
    val scarab_boss = find("contact_scarab_boss")
    val scarab_swarm = find("contact_scarab_swarm")
    /** The Giant Scarab's summons (Wiki "Giant scarab": locust riders and scarab mages). */
    val lance_summon = find("contact_locust_lance_b")
    val bow_summon = find("contact_locust_bow_b")
    val mage_summon = find("contact_insectoid_mage_b")
}

internal object ContactLocs : LocReferences() {
    /** Jex's temple: down to the old bank (the cellar). */
    val temple_trapdoor = find("contact_temple_trapdoor_open")
    val temple_trapdoor_multi = find("contact_temple_trapdoor_multi")
    /** The cellar's ladder back up to the temple. */
    val cellar_ladder_up = find("contact_bank_broke_ladder")
    /** The cellar's barricaded trapdoor: down into the Sophanem Dungeon. */
    val cellar_trapdoor = find("contact_ladder_barricaded")
    /** The dungeon's ladder back up to the cellar. */
    val dungeon_ladder_up = find("contact_ug_entrance_ladder")
    /** The right ladder (QH 2116,4365,2): down to Kaleef's chasm. */
    val chasm_ladder_down = find("contact_ug_boss_ladder")
    val chasm_ladder_up = find("contact_boss_ug_ladder")
    /** The wrong ladders: down to (and up from) the dungeon's lower level. */
    val lower_ladder_down = find("contact_ug_ladder_top_twofloors")
    val lower_ladder_up = find("contact_ug_ladder_twofloors")
    val kaleef = find("contact_dead_body_kaleef")
    val kaleef_vis = find("contact_dead_body_kaleef_vis")
    /* Traps (Wiki "Contact!" Traps table). */
    val floor_trap = find("contact_spiketrap_floor")
    val wall_trap = find("contact_speartrap")
    val sand_pit = find("contact_floor_trap")
    val scarab_trap = find("quest_contact_scarab")
    val wall_crusher = find("deserttreasure_wall_crusher")
}

internal object ContactObjs : ObjReferences() {
    val parchment = find("contact_kaleef_scroll")
    val keris = find("contact_keris")
    val lamp = find("contact_lantern")
    val tinderbox = find("tinderbox")
    val torch_unlit = find("torch_unlit")
    val torch_lit = find("torch_lit")
    val coins = find("coins")
    private val kerisPoisoned = listOf(find("contact_keris_p"), find("contact_keris_p+"), find("contact_keris_p++"))

    /** Any keris (Osman hands out a replacement only when none is owned). */
    val kerises: List<ObjType> by lazy { listOf(keris) + kerisPoisoned }

    /** Lights the scarab traps and the Giant Scarab can put out (Wiki: even bullseye lanterns). */
    private val dousedPairs =
        listOf(
            find("lit_candle") to find("unlit_candle"),
            find("lit_black_candle") to find("unlit_black_candle"),
            torch_lit to torch_unlit,
            find("oil_lamp_lit") to find("oil_lamp_unlit"),
            find("candle_lantern_lit") to find("candle_lantern_unlit"),
            find("candle_lantern_black_lit") to find("candle_lantern_black_unlit"),
            find("oil_lantern_lit") to find("oil_lantern_unlit"),
            find("bullseye_lantern_lit") to find("bullseye_lantern_unlit"),
            find("tog_sapphire_lantern_lit") to find("tog_sapphire_lantern_unlit"),
            find("cave_goblin_mining_helmet_lit") to find("cave_goblin_mining_helmet_unlit"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val doused: Map<ObjType, ObjType> by lazy { dousedPairs.toMap() }

    /** Lights that never go out (Wiki "Contact!": Kandarin headgear, a bruma torch, the cape). */
    val permanent: List<ObjType> =
        listOf(
            find("seers_headband_easy"),
            find("seers_headband_medium"),
            find("seers_headband_hard"),
            find("seers_headband_elite"),
            find("wint_torch"),
            find("wint_torch_offhand"),
            find("skillcape_firemaking"),
            find("skillcape_firemaking_trimmed"),
        )
}

internal object ContactVarBits : VarBitReferences() {
    /** The quest state (bits 0-7 of contact_master; db end state 130). */
    val quest = find("contact")
    /** 1 from Jex's go-ahead: the temple trapdoor opens and the cellar guards show. */
    val people_vis = find("contact_people_vis")
    val been_downstairs = find("contact_been_downstairs")
    val found_kaleef = find("contact_found_kaleef")
    val met_maisa = find("contact_met_maisa")
    val maisa_invis = find("contact_maisa_invis")
    val osman_told = find("contact_osman_told")
    val never_had_keris = find("contact_never_had_keris")
    val used_reward_lamp = find("contact_used_reward_lamp")
}
