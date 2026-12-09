package org.rsmod.content.quests.playthrough

import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo

/**
 * Always-on playthrough trace (Ryan 2026-12-09, test harness only): a failed step prints its own
 * diagnosis instead of needing a separate logging round. The runner snapshots each step's start
 * (tile, quest state, inventory) and records the op it sent; [PlaythroughRunner.fail] appends a
 * `TRACE` block built from these helpers. Nothing here runs in the live server.
 */
internal object PlaythroughTrace {
    /**
     * Who claims [op] on [loc]: a claiming [OpInterceptors] interceptor (it runs instead of the
     * handler), then the event the engine would dispatch and the script lambda bound to it.
     */
    fun locClaim(bus: EventBus, event: SuspendEvent<*>?, player: Player, loc: BoundLocInfo, op: InteractionOp): String {
        val interceptor = runCatching { OpInterceptors.loc(player, loc, op) }.getOrNull()
        return claim(bus, event, interceptor?.let { "${it.auditName} (${it.javaClass.name.short()}, tier ${it.tier})" })
    }

    /** As [locClaim], for an npc op. */
    fun npcClaim(bus: EventBus, event: SuspendEvent<*>?, player: Player, npc: Npc, op: InteractionOp): String {
        val interceptor = runCatching { OpInterceptors.npc(player, npc, op) }.getOrNull()
        return claim(bus, event, interceptor?.let { "${it.auditName} (${it.javaClass.name.short()}, tier ${it.tier})" })
    }

    fun claim(bus: EventBus, event: SuspendEvent<*>?, interceptor: String?): String {
        val parts = ArrayList<String>()
        if (interceptor != null) parts += "interceptor $interceptor claims it (runs instead of any handler)"
        if (event == null) {
            parts += "no op handler bound (the engine falls back to the default/unimplemented op)"
        } else {
            @Suppress("UNCHECKED_CAST")
            val handler = bus.suspend[event.javaClass as Class<SuspendEvent<Any?>>, event.id]
            val owner = registrationOwner(bus, event)
            parts += "${event.javaClass.name.short()}[${event.id}] -> ${handler?.javaClass?.name?.short() ?: "?"}" +
                (owner?.let { " ($it)" } ?: "")
        }
        return parts.joinToString("; ")
    }

    /** The registering script's (tier, owner) the event bus recorded, read reflectively (test only). */
    private fun registrationOwner(bus: EventBus, event: SuspendEvent<*>): String? =
        runCatching {
            val f = EventBus::class.java.getDeclaredField("registrations")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val byType = f.get(bus) as Map<Class<*>, Map<Long, Any>>
            byType[event.javaClass]?.get(event.id)?.toString()
        }.getOrNull()

    /** Inventory delta "+2 x bones, -1 x coins" between two name->count snapshots. */
    fun invDelta(before: Map<String, Int>, after: Map<String, Int>): String {
        val names = (before.keys + after.keys).toSortedSet()
        val changes =
            names.mapNotNull { n ->
                val d = (after[n] ?: 0) - (before[n] ?: 0)
                if (d == 0) null else (if (d > 0) "+$d" else "$d") + " x $n"
            }
        return if (changes.isEmpty()) "no change" else changes.joinToString(", ")
    }

    private fun String.short(): String = removePrefix("org.rsmod.content.").removePrefix("org.rsmod.api.")
}
