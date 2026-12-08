package org.rsmod.content.minigames.castlewars

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences

internal object CwLocs : LocReferences() {
    val saradomin_portal = find("castlewars_saradomin_tele")
    val zamorak_portal = find("castlewars_zamorak_tele")
    val guthix_portal = find("castlewars_random_tele")
    val saradomin_exit = find("castlewars_saradomin_exit")
    val zamorak_exit = find("castlewars_zamorak_exit")
    val saradomin_quit = find("castlewars_saradomin_quit")
    val zamorak_quit = find("castlewars_zamorak_quit")
    val saradomin_standard = find("castlewars_saradomin_banner+stand")
    val zamorak_standard = find("castlewars_zamorak_banner+stand")
    val table_bandages_saradomin = find("castlewars_table_bandages_saradomin")
    val table_bandages_zamorak = find("castlewars_table_bandages_zamorak")
    val table_barricades = find("castlewars_table_barricades")
    val table_rocks = find("castlewars_table_rocks")
    val table_rope = find("castlewars_table_rope")
    val table_potion = find("castlewars_table_potion")
    val table_pickaxes = find("castlewars_table_pickaxes")
    val table_buckets = find("castlewars_table_buckets")
    val tunnel_rocks = find("castlewars_blocked_tunnel_1")
    val cave_wall = find("castlewars_cavewall_rockslide")
    val catapult_saradomin = find("castlewars_catapult_saradomin")
    val catapult_zamorak = find("castlewars_catapult_zamorak")
}

internal object CwObjs : ObjReferences() {
    val cloak_saradomin = find("castlewars_cloak_saradomin")
    val cloak_zamorak = find("castlewars_cloak_zamorak")
    val ticket = find("castlewars_ticket")
    val banner_saradomin = find("castlewars_saradomin_banner")
    val banner_zamorak = find("castlewars_zamorak_banner")
    val bandages = find("castlewars_bandages")
    val barricade = find("castlewars_barricade")
    val rock = find("castlewars_catapult_rock")
    val rope = find("castlewars_climbing_rope")
    val explosive_potion = find("castlewars_explosives_potion")
    val pickaxe = find("bronze_pickaxe")
    val bucket = find("bucket_empty")
    val tinderbox = find("tinderbox")
}

internal object CwSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val mine = find("human_mining_bronze_pickaxe")
}

internal object CwTimers : TimerReferences() {
    /** Custom (skilling range 65630): the per-player game clock. */
    val tick = find("castlewars_tick")
}

internal object CwNpcs : NpcReferences() {
    /** Battle mages (Mage Arena): the solo game's opponents. */
    val saradomin_mage = find("saradomin_mage")
    val zamorak_mage = find("zamorak_mage")
    val barricade_saradomin = find("castlewars_barricade_saradomin")
    val barricade_zamorak = find("castlewars_barricade_zamorak")
    val barricade_burning_saradomin = find("castlewars_barricade_burning_saradomin")
    val barricade_burning_zamorak = find("castlewars_barricade_burning_zamorak")
}
