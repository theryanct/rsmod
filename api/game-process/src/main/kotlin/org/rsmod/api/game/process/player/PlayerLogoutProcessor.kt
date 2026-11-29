package org.rsmod.api.game.process.player

import jakarta.inject.Inject
import org.rsmod.api.registry.account.AccountRegistry
import org.rsmod.api.utils.logging.GameExceptionHandler
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.SessionStateEvent

/*
 * This class is not strictly required, as it is not expected to grow and could have been inlined
 * into `PlayerLogoutProcess`. However, the split promotes a clear logical boundary between the
 * pending logout step and the actual logout logic.
 */
public class PlayerLogoutProcessor
@Inject
constructor(
    private val eventBus: EventBus,
    private val accountRegistry: AccountRegistry,
    private val exceptionHandler: GameExceptionHandler,
) {
    public fun process(player: Player) {
        player.completeLogout()
    }

    // Finalizes the logout process. The player remains in the player list until their account
    // save callback completes, which is guaranteed to occur.
    // A throwing logout handler (content script) must never block the save: each handler is
    // isolated and the logout is always queued (2026-11-28: ChildrenOfTheSun.endTail threw, the
    // save never ran and the client froze at the update countdown).
    private fun Player.completeLogout() {
        try {
            eventBus.publishIsolated(SessionStateEvent.Logout(this)) { handler, t ->
                exceptionHandler.handle(t) { "SCRIPT_ERROR logout handler $handler for $this" }
            }
        } finally {
            accountRegistry.queueLogout(this)
        }
    }
}
