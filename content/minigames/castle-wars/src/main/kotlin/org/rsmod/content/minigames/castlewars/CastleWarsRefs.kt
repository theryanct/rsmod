package org.rsmod.content.minigames.castlewars

import org.rsmod.api.type.refs.loc.LocReferences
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
}

internal object CwObjs : ObjReferences() {
    val cloak_saradomin = find("castlewars_cloak_saradomin")
    val cloak_zamorak = find("castlewars_cloak_zamorak")
    val ticket = find("castlewars_ticket")
}

internal object CwTimers : TimerReferences() {
    /** Custom (skilling range 65630): the per-player game clock. */
    val tick = find("castlewars_tick")
}
