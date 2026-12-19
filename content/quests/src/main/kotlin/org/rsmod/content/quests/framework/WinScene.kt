package org.rsmod.content.quests.framework

import org.rsmod.annotations.InternalApi
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.game.entity.Player

/**
 * Starts what follows a boss kill (a chat, the way out), replacing whatever [player] was doing. Grant
 * the win itself before this, on the player.
 *
 * A player who is dying (0 hitpoints) gets no [scene], and the result is false: it would replace their
 * death and leave them standing there at 0 hitpoints. They die as usual and wake where the dead do.
 */
@OptIn(InternalApi::class)
public fun ProtectedAccessLauncher.launchWinScene(
    player: Player,
    scene: suspend ProtectedAccess.() -> Unit,
): Boolean {
    if (player.hitpoints <= 0) return false
    launchLenient(player, scene)
    return true
}
