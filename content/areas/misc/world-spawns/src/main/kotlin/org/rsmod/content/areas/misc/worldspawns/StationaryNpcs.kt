@file:Suppress("unused", "SpellCheckingInspection")

package org.rsmod.content.areas.misc.worldspawns

import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences

/**
 * Npcs that sit (a seated/chair/bench ready anim) or never move in OSRS: wander range 0, so a
 * seated pose never slides around the room (Ryan: Iffie in Thessalia's shop, 2026-11-29). The
 * seated list came from a ready-anim sweep; StationaryNpcSweepTest (quests integration) now checks
 * every `find` here reads 0, and the Wiki import ([WikiWanderRanges]) never overrides these.
 */
internal object StationaryNpcs : NpcReferences() {
    val iffie = find("varrock_granny_1")
    /* Ryan (b141): wall beasts roamed the Lumbridge Swamp Caves. OSRS: the hole in the wall and
     * the wall beast it becomes never leave their wall tile (no wander, no chase). */
    val swamp_wallbeast = find("swamp_wallbeast")
    val swamp_wallbeast_combat = find("swamp_wallbeast_combat")
    /* Duke Sucellus (bosses specs/duke_sucellus.toml) sits in his alcove: the cache gives him no walk anim and turnspeed
     * 0. Without this he walked out of it to see a player behind a pillar (DukeSucellusFightTest, CI 51247261555). */
    val duke_sucellus_awake = find("duke_sucellus_awake")
    /* Ryan (2026-11-29): stands at his hut's counter window, Lumber Yard (the Wiki map has r=4). */
    val poh_sawmill_opp = find("poh_sawmill_opp")
    /* Ryan (2026-11-29): Filliman stays in the middle of the Nature Spirit stones; wandering pulled
     * the player off the faith stone when talked to (the puzzle needs you ON that tile). */
    val filliman_tarlock_ns = find("filliman_tarlock_ns")
    val filliman_tarlock_spirit = find("filliman_tarlock_spirit")
    /* The Catalytic Guardian in the Temple of the Eye: the Wiki's map is a single pin (Wiki "Catalytic Guardian");
     * the Wiki import skips it (tools/wiki-spawns npc_spawns_infobox.tsv: "excluded location/version"). */
    val dt2_catalytic_guardian_2ops = find("dt2_catalytic_guardian_2ops")

    /* From StationaryNpcSweepTest (2026-11-29): spawned npcs whose ready anim is a sitting pose. */
    val n_100_dwarf_mountain = find("100_dwarf_mountain")
    val n_100_selim = find("100_selim")
    val aluft_gnome_customer_one = find("aluft_gnome_customer_one")
    val aluft_gnome_customer_two = find("aluft_gnome_customer_two")
    val burgh_vilager_sit1 = find("burgh_vilager_sit1")
    val burgh_vilager_sit2 = find("burgh_vilager_sit2")
    val burgh_vilager_sit3 = find("burgh_vilager_sit3")
    val burgh_vilager_sit4 = find("burgh_vilager_sit4")
    val corsair_captain_throne = find("corsair_captain_throne")
    val corscurs_resource_meditate = find("corscurs_resource_meditate")
    val death_ig_solider_wounded = find("death_ig_solider_wounded")
    val dorgesh_baby2 = find("dorgesh_baby2")
    val dwarf_city_guarding_cat = find("dwarf_city_guarding_cat")
    val elid_waterspirit_sitting = find("elid_waterspirit_sitting")
    val fai_varrock_bench = find("fai_varrock_bench")
    val fh_rakkar = find("fh_rakkar")
    val fossil_dog_tray = find("fossil_dog_tray")
    val fossil_john_camp = find("fossil_john_camp")
    val fossil_mermaid_deepwater = find("fossil_mermaid_deepwater")
    val hosidius_servery_diner_south_1 = find("hosidius_servery_diner_south_1")
    val hosidius_tithe_farmer = find("hosidius_tithe_farmer")
    val kw_dog_floki = find("kw_dog_floki")
    val magic_carpet_seller5 = find("magic_carpet_seller5")
    val porcine_sheepdog_multi = find("porcine_sheepdog_multi")
    val prif_lenny = find("prif_lenny")
    val rd_observer_room_7 = find("rd_observer_room_7")
    val rooftops_grace_dog = find("rooftops_grace_dog")
    val sarim_pub_sitting_patron = find("sarim_pub_sitting_patron")
    val shipyard_sailing_cat = find("shipyard_sailing_cat")
    val snakeboss_gnome_1 = find("snakeboss_gnome_1")
    val snakeboss_highpriest = find("snakeboss_highpriest")
    val sos_guard = find("sos_guard")
    val surok_annajones = find("surok_annajones")
    val tempoross_lobby_pool_watcher = find("tempoross_lobby_pool_watcher")
    val viking_ant_hambling = find("viking_ant_hambling")
    val viking_heckler = find("viking_heckler")
    val viking_heckler_2 = find("viking_heckler_2")
    val viking_heckler_3 = find("viking_heckler_3")
    val viking_heckler_4 = find("viking_heckler_4")
    val wildy_hub_refugee1 = find("wildy_hub_refugee1")
    val wom_gossip = find("wom_gossip")
}

internal object StationaryNpcEditor : NpcEditor() {
    init {
        edit(StationaryNpcs.iffie) { wanderRange = 0 }
        edit(StationaryNpcs.swamp_wallbeast) {
            wanderRange = 0
            moveRestrict = nomove
        }
        edit(StationaryNpcs.swamp_wallbeast_combat) {
            wanderRange = 0
            moveRestrict = nomove
        }
        edit(StationaryNpcs.duke_sucellus_awake) {
            wanderRange = 0
            moveRestrict = nomove
        }
        edit(StationaryNpcs.poh_sawmill_opp) { wanderRange = 0 }
        edit(StationaryNpcs.filliman_tarlock_ns) { wanderRange = 0 }
        edit(StationaryNpcs.filliman_tarlock_spirit) { wanderRange = 0 }
        edit(StationaryNpcs.dt2_catalytic_guardian_2ops) { wanderRange = 0 }
        edit(StationaryNpcs.n_100_dwarf_mountain) { wanderRange = 0 }
        edit(StationaryNpcs.n_100_selim) { wanderRange = 0 }
        edit(StationaryNpcs.aluft_gnome_customer_one) { wanderRange = 0 }
        edit(StationaryNpcs.aluft_gnome_customer_two) { wanderRange = 0 }
        edit(StationaryNpcs.burgh_vilager_sit1) { wanderRange = 0 }
        edit(StationaryNpcs.burgh_vilager_sit2) { wanderRange = 0 }
        edit(StationaryNpcs.burgh_vilager_sit3) { wanderRange = 0 }
        edit(StationaryNpcs.burgh_vilager_sit4) { wanderRange = 0 }
        edit(StationaryNpcs.corsair_captain_throne) { wanderRange = 0 }
        edit(StationaryNpcs.corscurs_resource_meditate) { wanderRange = 0 }
        edit(StationaryNpcs.death_ig_solider_wounded) { wanderRange = 0 }
        edit(StationaryNpcs.dorgesh_baby2) { wanderRange = 0 }
        edit(StationaryNpcs.dwarf_city_guarding_cat) { wanderRange = 0 }
        edit(StationaryNpcs.elid_waterspirit_sitting) { wanderRange = 0 }
        edit(StationaryNpcs.fai_varrock_bench) { wanderRange = 0 }
        edit(StationaryNpcs.fh_rakkar) { wanderRange = 0 }
        edit(StationaryNpcs.fossil_dog_tray) { wanderRange = 0 }
        edit(StationaryNpcs.fossil_john_camp) { wanderRange = 0 }
        edit(StationaryNpcs.fossil_mermaid_deepwater) { wanderRange = 0 }
        edit(StationaryNpcs.hosidius_servery_diner_south_1) { wanderRange = 0 }
        edit(StationaryNpcs.hosidius_tithe_farmer) { wanderRange = 0 }
        edit(StationaryNpcs.kw_dog_floki) { wanderRange = 0 }
        edit(StationaryNpcs.magic_carpet_seller5) { wanderRange = 0 }
        edit(StationaryNpcs.porcine_sheepdog_multi) { wanderRange = 0 }
        edit(StationaryNpcs.prif_lenny) { wanderRange = 0 }
        edit(StationaryNpcs.rd_observer_room_7) { wanderRange = 0 }
        edit(StationaryNpcs.rooftops_grace_dog) { wanderRange = 0 }
        edit(StationaryNpcs.sarim_pub_sitting_patron) { wanderRange = 0 }
        edit(StationaryNpcs.shipyard_sailing_cat) { wanderRange = 0 }
        edit(StationaryNpcs.snakeboss_gnome_1) { wanderRange = 0 }
        edit(StationaryNpcs.snakeboss_highpriest) { wanderRange = 0 }
        edit(StationaryNpcs.sos_guard) { wanderRange = 0 }
        edit(StationaryNpcs.surok_annajones) { wanderRange = 0 }
        edit(StationaryNpcs.tempoross_lobby_pool_watcher) { wanderRange = 0 }
        edit(StationaryNpcs.viking_ant_hambling) { wanderRange = 0 }
        edit(StationaryNpcs.viking_heckler) { wanderRange = 0 }
        edit(StationaryNpcs.viking_heckler_2) { wanderRange = 0 }
        edit(StationaryNpcs.viking_heckler_3) { wanderRange = 0 }
        edit(StationaryNpcs.viking_heckler_4) { wanderRange = 0 }
        edit(StationaryNpcs.wildy_hub_refugee1) { wanderRange = 0 }
        edit(StationaryNpcs.wom_gossip) { wanderRange = 0 }
    }
}
