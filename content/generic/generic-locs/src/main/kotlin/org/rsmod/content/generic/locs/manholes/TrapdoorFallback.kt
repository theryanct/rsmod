package org.rsmod.content.generic.locs.manholes

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Generic "Open" for closed trapdoors, hatches and manholes that no script handles. Ryan (b141):
 * the Draynor sewer trapdoor (`vampire_trap1`, 3118,3244) did nothing on Open.
 *
 * "Open" swaps the closed loc for its open partner for a while, like a door; "Close" on the open
 * one (where the cache gives it a Close op) swaps it back. Climb-down on the open loc stays the
 * ladder fallback's or a loc transport's (Draynor: 3118,9644, as Shortest Path).
 *
 * The open partner comes from the cache: the closed loc's name with `open` for `closed`/`close`
 * (or `_open` appended), else an id within 2 that has the same display name, no Open op and some
 * other op (`vampire_trap1` -> `vampire_trap2` "Climb-down"). Only ops nothing else handles (no op
 * or ap trigger), so bound trapdoors (Manholes, quests) keep priority.
 */
class TrapdoorFallback
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val locInteractions: LocInteractions,
) : PluginScript() {
    private val logger = InlineLogger()

    /** Closed loc id -> open partner id. */
    private val opens = HashMap<Int, Int>()

    /** Open loc id -> closed partner id. */
    private val closes = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        buildPartners()
        OpInterceptors.register(Interceptor())
    }

    private fun buildPartners() {
        // The pairs come from TrapdoorPartners (shared with the strict playthrough walker).
        for ((closed, open) in TrapdoorPartners.opens(locTypes)) {
            opens.putIfAbsent(closed, open)
            closes.putIfAbsent(open, closed)
        }
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            val type = locTypes[loc]
            if (!covers(type, op.slot)) return false
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override val auditName: String = "generic trapdoor"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            covers(type, op)

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val type = locTypes[loc]
            val label = type.op.getOrNull(op.slot - 1)
            logger.info { "GENERIC-LOC ${type.internalName ?: type.id} op${op.slot} '$label' at ${loc.coords}" }
            val name = type.name.lowercase()
            if (isOpen(label)) {
                val into = opens[type.id]?.let { locTypes.types[it] } ?: return
                arriveDelay()
                locRepo.change(loc, into, OPEN_TICKS)
                mes("You open the $name.") // Authored (not Wiki).
            } else {
                val into = closes[type.id]?.let { locTypes.types[it] } ?: return
                arriveDelay()
                locRepo.change(loc, into, OPEN_TICKS)
                mes("You close the $name.") // Authored (not Wiki).
            }
        }
    }

    private fun covers(type: UnpackedLocType, slot: Int): Boolean {
        val label = type.op.getOrNull(slot - 1)
        return when {
            isOpen(label) -> type.id in opens
            isClose(label) -> type.id in closes
            else -> false
        }
    }

    private fun isOpen(label: String?): Boolean = TrapdoorPartners.isOpen(label)

    private fun isClose(label: String?): Boolean {
        val l = label?.trim()?.lowercase()
        return l == "close" || l == "shut"
    }

    private companion object {
        /** How long an opened trapdoor stays open (ticks), like the doors and manholes. */
        const val OPEN_TICKS = 500
    }
}
