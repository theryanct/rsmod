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
}

internal object CwObjs : ObjReferences() {
    val cloak_saradomin = find("castlewars_cloak_saradomin")
    val cloak_zamorak = find("castlewars_cloak_zamorak")
    val ticket = find("castlewars_ticket")
    val banner_saradomin = find("castlewars_saradomin_banner")
    val banner_zamorak = find("castlewars_zamorak_banner")
}

internal object CwTimers : TimerReferences() {
    /** Custom (skilling range 65630): the per-player game clock. */
    val tick = find("castlewars_tick")
}

internal object CwNpcs : NpcReferences() {
    /** Battle mages (Mage Arena): the solo game's opponents. */
    val saradomin_mage = find("saradomin_mage")
    val zamorak_mage = find("zamorak_mage")
}
