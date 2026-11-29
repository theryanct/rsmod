package org.rsmod.api.player.output

import com.github.michaelbull.logging.InlineLogger
import java.util.WeakHashMap
import org.rsmod.game.entity.Player

/**
 * One structured line per player input packet (Ryan 2026-11-29: "any nothing-happened must be
 * findable from the log alone"), written by the `input` logger to `.data/logs/input.log`:
 *
 * `INPUT tag=<OUTCOME> player=<name> at=<coords> packet=<type> handler=<class> detail=<..>
 * fields=<decoded packet>`
 *
 * Outcomes: OK | NOTHING | NOOP | UNHANDLED | REFUSED | REACH_REFUSED | SCRIPT_ERROR. The first
 * non-OK tag set while the packet is handled wins; the existing GameplayLog calls set them
 * (unhandled/refused/nothingInteresting), as do the reach and script-error paths.
 *
 * Packets that start an interaction (op on a loc/npc/obj/player, use-item-on) stay open until
 * the interaction resolves ([resolve]: script ran, engine default, can't reach), so each click
 * still gives exactly one line. A new input or a logout closes an open one. Non-OK lines go out
 * at WARN, so they also land in gameplay-problems.log.
 */
public object InputLog {
    private val logger = InlineLogger("input")

    public enum class Outcome {
        OK,
        NOTHING,
        NOOP,
        UNHANDLED,
        REFUSED,
        REACH_REFUSED,
        SCRIPT_ERROR,
    }

    private class Record(
        val packet: String,
        val handler: String,
        val fields: String,
        var outcome: Outcome = Outcome.OK,
        var detail: String? = null,
        var deferred: Boolean = false,
    )

    private val open = WeakHashMap<Player, Record>()

    /** Tests: receives every finished line. */
    @Volatile public var sink: ((String) -> Unit)? = null

    /** Packet types that are input noise, not actions (never logged). */
    private val NOISE =
        setOf("WindowStatus", "MapBuildComplete", "NoTimeout", "Idle", "EventAppletFocus")

    public fun begin(player: Player, packet: String, handler: String, fields: () -> String) {
        if (packet in NOISE) return
        open.remove(player)?.let { finish(player, it, superseded = true) }
        if (!enabled()) return
        open[player] = Record(packet, handler, fields())
    }

    /** Called after the handler returns: emit now, or keep open if it started an interaction. */
    public fun end(player: Player, startedInteraction: Boolean) {
        val record = open[player] ?: return
        if (startedInteraction && record.outcome == Outcome.OK) {
            record.deferred = true
            return
        }
        open.remove(player)
        finish(player, record, superseded = false)
    }

    /** Sets the outcome of the player's open input (first non-OK wins). */
    public fun tag(player: Player, outcome: Outcome, detail: () -> String = { "" }) {
        val record = open[player] ?: return
        if (record.outcome != Outcome.OK || outcome == Outcome.OK) return
        record.outcome = outcome
        record.detail = detail().ifEmpty { null }
    }

    /** An open interaction resolved: tag it (OK if nothing worse was seen) and emit. */
    public fun resolve(player: Player, outcome: Outcome = Outcome.OK, detail: () -> String = { "" }) {
        val record = open[player] ?: return
        if (!record.deferred) return
        tag(player, outcome, detail)
        open.remove(player)
        finish(player, record, superseded = false)
    }

    /** Logout: close whatever is still open. */
    public fun flush(player: Player) {
        open.remove(player)?.let { finish(player, it, superseded = true) }
    }

    private fun enabled(): Boolean = logger.isInfoEnabled || sink != null

    private fun finish(player: Player, record: Record, superseded: Boolean) {
        val line = buildString {
            append("INPUT tag=").append(record.outcome)
            append(" player=").append(player.username)
            append(" at=").append(player.coords)
            append(" packet=").append(record.packet)
            append(" handler=").append(record.handler)
            if (superseded) append(" superseded=true")
            record.detail?.let { append(" detail=").append(it.replace('\n', ' ')) }
            append(" fields=").append(record.fields.replace('\n', ' '))
        }
        sink?.invoke(line)
        if (record.outcome == Outcome.OK) logger.info { line } else logger.warn { line }
    }
}
