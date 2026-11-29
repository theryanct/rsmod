package org.rsmod.api.net.rsprot.handlers

import net.rsprot.protocol.message.IncomingGameMessage
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.game.entity.Player

/**
 * For incoming packet types rsprot decodes but no content handles yet: log them as UNHANDLED
 * instead of dropping them silently (rev 243 IF_SUBOP was dropped this way and inventory Rub
 * left no trace; tanning clicks too). Registered for every gameplay-relevant type without a real
 * handler in MessageConsumerProvider; telemetry and input-event packets are left out.
 */
class UnhandledMessageHandler<T : IncomingGameMessage> : MessageHandler<T> {
    override fun handle(player: Player, message: T) {
        GameplayLog.unhandled(player) { "packet=${message::class.simpleName} $message" }
    }
}
