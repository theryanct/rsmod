package org.rsmod.api.game.process.player

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.game.WorldMutations
import org.rsmod.game.entity.Player

/**
 * "Handled but nothing happened" detector (Ryan 2026-11-29: no silent failures). Around every op
 * trigger it snapshots cheap state; if the script finished without suspending (no delay, no
 * dialogue) and nothing changed - no packet to the player (message, varp, interface, sound...),
 * no inv/worn change, no move/anim, no loc/obj/npc change, no new interaction queued (a skilling
 * loop's wait tick re-ops its target: `opLoc1` / `opNpc1`) - it logs one WARN line
 * `NOOP <op> handler=<event>` (gameplay-problems.log), once per op key per server run.
 *
 * Off with -Drsmod.noop.detect=false.
 */
public object NoopDetector {
    private val logger = InlineLogger()

    public val enabled: Boolean = System.getProperty("rsmod.noop.detect")?.toBooleanStrictOrNull() ?: true

    private const val MAX_KEYS = 10_000
    private val reported: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Op keys reported so far (tests). */
    public val reportedKeys: Set<String>
        get() = reported

    public class Snapshot(
        public val writes: Long,
        public val world: Long,
        public val coords: Int,
        public val seq: Any?,
        public val modals: Int,
        public val vars: Int,
        public val invs: Int,
        public val interaction: Any?,
    )

    public fun snapshot(player: Player): Snapshot =
        Snapshot(
            writes = player.client.writeCount,
            world = WorldMutations.count,
            coords = player.coords.packed,
            seq = player.pendingSequence,
            modals = player.ui.modals.backing.hashCode() * 31 + player.ui.overlays.backing.hashCode(),
            vars = player.vars.backing.hashCode(),
            invs = invHash(player),
            interaction = player.interaction,
        )

    private fun invHash(player: Player): Int {
        var h = 1
        for (inv in player.invMap.values) {
            h = 31 * h + inv.objs.contentHashCode()
        }
        return h
    }

    public fun check(player: Player, before: Snapshot, launched: Boolean, op: String, handler: String) {
        if (!launched) return
        // Suspended (delay, dialogue, countdown): the script is doing something over time.
        if (player.activeCoroutine != null) return
        val after = snapshot(player)
        val changed =
            after.writes != before.writes ||
                after.world != before.world ||
                after.coords != before.coords ||
                after.seq != before.seq ||
                after.modals != before.modals ||
                after.vars != before.vars ||
                after.invs != before.invs ||
                after.interaction !== before.interaction
        if (changed) return
        val key = "$handler|$op".substringBefore(" at=")
        if (reported.size >= MAX_KEYS || !reported.add(key)) return
        logger.warn { "NOOP player=${player.username} $op handler=$handler: handler ran, nothing changed" }
    }
}
