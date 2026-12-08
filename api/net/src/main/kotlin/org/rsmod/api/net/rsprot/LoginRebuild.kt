package org.rsmod.api.net.rsprot

import org.rsmod.map.CoordGrid

/**
 * The client derives its build area from `RebuildLogin`'s zone (6 zones before it, as
 * BuildAreaUtils.calculateBuildArea). If a login handler moves the player after that packet is
 * queued (a boss arena's safe-logout spot), the server's build area differs and every zone update
 * (ground objs, loc changes) draws displaced until a rebuild for the real area is sent.
 *
 * Ryan 2026-12-07: logged out in the Chaos Fanatic arena at 2983,3840, moved to 2979,3830 on login;
 * his loot at 2981,3846 drew 16 tiles north at 3862, so Take found nothing there.
 */
object LoginRebuild {
    const val BASE_ZONES: Int = 6

    fun clientBuildArea(zoneX: Int, zoneZ: Int): CoordGrid =
        CoordGrid((zoneX - BASE_ZONES) shl 3, (zoneZ - BASE_ZONES) shl 3)

    /** Whether the client's login build area [login] is not the server's [buildArea]. */
    fun needsRebuild(login: CoordGrid?, buildArea: CoordGrid): Boolean =
        login != null && (login.x != buildArea.x || login.z != buildArea.z)
}
