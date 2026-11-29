package org.rsmod.api.net.rsprot.handlers

import com.github.michaelbull.logging.InlineLogger
import net.rsprot.protocol.message.IncomingGameMessage
import net.rsprot.protocol.message.codec.incoming.MessageConsumer
import org.rsmod.api.player.output.InputLog
import org.rsmod.game.entity.Player

fun interface MessageHandler<in T : IncomingGameMessage> : MessageConsumer<Player, T> {
    fun handle(player: Player, message: T)

    override fun consume(receiver: Player, message: T) {
        val start = System.nanoTime()
        val interactionBefore = receiver.interaction
        // One INPUT line per packet (see InputLog): tagged by what handling hits.
        InputLog.begin(receiver, message::class.simpleName ?: "?", javaClass.simpleName) {
            message.toString()
        }
        try {
            handle(receiver, message)
        } catch (t: Throwable) {
            InputLog.tag(receiver, InputLog.Outcome.SCRIPT_ERROR) {
                "${t::class.simpleName}: ${t.message}"
            }
            throw t
        } finally {
            val interactionNow = receiver.interaction
            InputLog.end(receiver, interactionNow != null && interactionNow !== interactionBefore)
            val ms = (System.nanoTime() - start) / 1_000_000
            if (ms >= SlowInput.WARN_MS) {
                SlowInput.logger.warn {
                    "Slow input ${ms}ms player=${receiver.username} " +
                        "handler=${javaClass.simpleName} message=$message"
                }
            }
        }
    }
}

/** Packet handlers slower than [WARN_MS] log which packet (input-phase spike diagnosis). */
internal object SlowInput {
    const val WARN_MS: Long = 100L
    val logger = InlineLogger()
}
