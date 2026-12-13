package org.rsmod.content.generic.npcs.townsfolk

import org.rsmod.api.type.refs.npc.NpcReferences

internal typealias townsfolk_npcs = TownsfolkNpcs

/**
 * Unnamed townsfolk that the OSRS Wiki gives a dialogue pool of their own (class b of
 * rsmod-PLAN-townsfolk.md). One list per pool; TownsfolkPools.kt cites each transcript.
 */
internal object TownsfolkNpcs : NpcReferences() {
    val citizensCamTorum =
        listOf(
            find("cam_torum_citizen_m_1"),
            find("cam_torum_citizen_m_2"),
            find("cam_torum_citizen_m_3"),
            find("cam_torum_citizen_m_4"),
            find("cam_torum_citizen_m_east"),
            find("cam_torum_citizen_f_1"),
            find("cam_torum_citizen_f_2"),
            find("cam_torum_citizen_f_3"),
            find("cam_torum_citizen_f_4"),
            find("cam_torum_citizen_f_west"),
            find("cam_torum_citizen_rich_m_1"),
            find("cam_torum_citizen_rich_m_2"),
            find("cam_torum_citizen_rich_m_3"),
            find("cam_torum_citizen_rich_m_4"),
            find("cam_torum_citizen_rich_m_5"),
            find("cam_torum_citizen_rich_f_1"),
            find("cam_torum_citizen_rich_f_2"),
            find("cam_torum_citizen_rich_f_3"),
            find("cam_torum_citizen_rich_f_4"),
            find("cam_torum_citizen_rich_f_5"),
        )

    val citizensAldarin =
        listOf(
            find("aldarin_citizen_poor_m_1"),
            find("aldarin_citizen_poor_m_2"),
            find("aldarin_citizen_poor_m_3"),
            find("aldarin_citizen_poor_f_1"),
            find("aldarin_citizen_poor_f_2"),
            find("aldarin_citizen_poor_f_3"),
            find("aldarin_citizen_normal_m_1"),
            find("aldarin_citizen_normal_m_2"),
            find("aldarin_citizen_normal_m_3"),
            find("aldarin_citizen_normal_m_4"),
            find("aldarin_citizen_normal_f_1"),
            find("aldarin_citizen_normal_f_2"),
            find("aldarin_citizen_normal_f_3"),
            find("aldarin_citizen_normal_f_4"),
            find("aldarin_citizen_normal_f_5"),
            find("aldarin_citizen_rich_m_1"),
            find("aldarin_citizen_rich_m_2"),
            find("aldarin_citizen_rich_f_1"),
            find("aldarin_citizen_rich_f_2"),
        )

    val guardsCamTorumMistrock =
        listOf(
            find("cam_torum_guard_1"),
            find("cam_torum_guard_2"),
            find("cam_torum_guard_3"),
            find("cam_torum_guard_1_north"),
            find("cam_torum_guard_2_north"),
            find("cam_torum_guard_3_north"),
            find("cam_torum_guard_1_south"),
            find("cam_torum_guard_2_south"),
            find("cam_torum_guard_3_south"),
            find("cam_torum_guard_1_east"),
            find("cam_torum_guard_2_east"),
            find("cam_torum_guard_3_east"),
            find("cam_torum_guard_1_west"),
            find("cam_torum_guard_2_west"),
            find("cam_torum_guard_3_west"),
            find("mistrock_guard_1"),
            find("mistrock_guard_2"),
            find("mistrock_guard_3"),
        )

    val citizensVarlamore =
        listOf(
            find("auburn_citizen_normal_m_1"),
            find("auburn_citizen_normal_m_2"),
            find("auburn_citizen_normal_m_3"),
            find("auburn_citizen_normal_f_1"),
            find("auburn_citizen_normal_f_2"),
            find("auburn_citizen_normal_f_3"),
            find("auburn_citizen_rich_m_1"),
            find("auburn_citizen_rich_f_1"),
            find("kastori_citizen_normal_m_1"),
            find("kastori_citizen_normal_m_2"),
            find("kastori_citizen_normal_m_3"),
            find("kastori_citizen_normal_f_1"),
            find("kastori_citizen_normal_f_2"),
            find("kastori_citizen_normal_f_3"),
            find("kastori_citizen_rich_m_1"),
            find("kastori_citizen_rich_f_1"),
            find("tal_teklan_citizen_normal_m_1"),
        )

    val farmersVarlamore =
        listOf(
            find("varlamore_farmer_m_1"),
            find("varlamore_farmer_m_2"),
            find("varlamore_farmer_m_3"),
            find("varlamore_farmer_m_4"),
            find("varlamore_farmer_f_1"),
            find("varlamore_farmer_f_2"),
            find("varlamore_farmer_f_3"),
            find("varlamore_farmer_f_4"),
            find("kastori_farmer_m_1"),
            find("kastori_farmer_m_2"),
            find("kastori_farmer_f_1"),
            find("kastori_farmer_f_2"),
        )

    val gnomes = listOf(find("gnome"), find("browclothedgnome"), find("darkskinned_gnome"))

    val childrenVarlamore =
        listOf(
            find("varlamore_child_poor_m_1"),
            find("varlamore_child_poor_m_2"),
            find("varlamore_child_poor_f_1"),
            find("varlamore_child_poor_f_2"),
            find("varlamore_child_normal_m_1"),
            find("varlamore_child_normal_m_2"),
            find("varlamore_child_normal_f_1"),
            find("varlamore_child_normal_f_2"),
            find("aldarin_child_f_1"),
            find("aldarin_child_m_1"),
            find("kastori_child_m_1"),
            find("kastori_child_f_1"),
            find("tal_teklan_child_m_1"),
            find("tal_teklan_child_f_1"),
        )

    val citizensMistrock =
        listOf(
            find("mistrock_citizen_m_1"),
            find("mistrock_citizen_m_2"),
            find("mistrock_citizen_m_3"),
            find("mistrock_citizen_m_4"),
            find("mistrock_citizen_f_1"),
            find("mistrock_citizen_f_2"),
            find("mistrock_citizen_f_3"),
            find("mistrock_citizen_f_4"),
        )

    val childrenCamTorum =
        listOf(
            find("cam_torum_child_m_1"),
            find("cam_torum_child_m_2"),
            find("cam_torum_child_f_1"),
            find("cam_torum_child_f_2"),
        )

    val childrenMistrock =
        listOf(
            find("mistrock_child_m_1"),
            find("mistrock_child_m_2"),
            find("mistrock_child_f_1"),
            find("mistrock_child_f_2"),
        )

    val warrensCitizens =
        listOf(
            find("warrens_citizen_1"),
            find("warrens_citizen_2"),
            find("warrens_citizen_3"),
            find("warrens_citizen_4"),
        )

    val westArdougneCurseKingMan = listOf(find("dskin_w_ardoungecitizen1"))

    val dorgeshKaanGuards = listOf(find("dorgesh_guard1"))

    val westArdougneChild = listOf(find("w_ardoungechild1"))

    val musaPointMan = listOf(find("man4_for_musa_point"))

    val eastArdougneWoman = listOf(find("ardougnian_female1"))

    val farmerTalTeklan = listOf(find("tal_teklan_farmer"))

    // Specifics (class c of the plan): the dialogue depends on the spawn, or is one message.

    /** Man v10 'Varrock' (Man.wiki id10); TownsfolkScript picks the dialogue per spawn. */
    val varrockMen = listOf(find("varrock_man1"))

    /** Man v7/v8 'Falador' (Man.wiki id7, id8); TownsfolkScript picks the dialogue per spawn. */
    val faladorMen = listOf(find("falador_man2"), find("falador_man3"))

    /** Guard (The Darkfrost), Guard_(The_Darkfrost).wiki id 14000. */
    val guardsDarkfrost = listOf(find("huey_lobby_guard"))

    /** Guard (Burthorpe), Guard_(Burthorpe).wiki id1 4099 (id2 4100 was not approved here). */
    val guardsBurthorpe = listOf(find("death_guard1"))

    /*
     * Left out (they stay in tools/quest-check/op_coverage_baseline.tsv until a source settles
     * them):
     * - 6287 mourner_hideout_gnome: Gnome_(Mourner_Headquarters).wiki lists only ids 5309 and 8848,
     *   and its Talk-to is quest-state content (after Song of the Elves; Mourning's End Part I).
     * - West Ardougne woman: the transcript's 'variant 1 and 3' / 'variant 2 and 4' headings do not
     *   map to the page's three Level-3 ids (1119, 1131, 1141), so variant -> id is unsourced.
     * - 6947 Golden Field farmer: the page does not say which version tells the story, and the wiki
     *   gives the storyteller's Talk-to line to 'Miner:', so the speaker is unsourced.
     */
}
