package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.Constants
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.route.RouteFactory
import org.rsmod.api.script.onApLoc1
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.movement.RouteRequestCoord
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Stepping stones crossed bank to bank in one click, by their `loc_transports` rows and the rules
 * [TransportFallback] uses (gates, skill levels: [TransportRules]). Each bank is a row's origin, and
 * the row from the bank the player stands on is the one used. Agility's generic stepping stones
 * (GenericObstacles: a hop onto the stone) leave [NAMES] alone: every tile round these stones is
 * blocked or water, so a hop left the player stranded on the stone.
 *
 * - The Scar (dt2_scar_entry_stepping_stone, 2031 and 2033,6430): 2029,6430 <-> 2035,6430, free
 *   (Shortest Path; the Wiki gives no level, xp or failure). Its second stone past the Leviathan
 *   (dt2_scar_stepping_stone at 2096,6382, Cross on its child dt2_scar_stepping_stone_op): 2094,6382 <->
 *   2098,6382, gated on DT2 (Shortest Path: dt2_scar > 41). DT2 isn't built, so it is shut.
 * - Eastern Brimhaven Dungeon (karamja_dungeon_stepping_stone_end; Wiki "Stepping stones (Eastern
 *   Brimhaven Dungeon)"): 56 Agility toward the island from either side, level 1 away, 0 xp.
 * - The hespori island's stone in Mort Myre Swamp (tobquest_stepping_stone, 3499,3355): the way back
 *   west is free; the way east is A Night at the Theatre's (its progress var tobquest > 39, Shortest
 *   Path; Wiki "Stepping stone (A Night at the Theatre)"). That quest isn't built and registers no state, so the way
 *   east is shut, except for a player who turns quest gates off (Feature.QuestGates), as every
 *   quest-gated transport is.
 *
 * The bank the player stands on decides the row: the row whose origin they can walk to by the shortest
 * route (a full route on the real map, nothing walked yet). That row's rules come first: refused, the
 * player stays exactly where they are and is told why (the skill line [TransportRules] gives, or
 * [SHUT] for a gate; neither line is from the Wiki, none found). Allowed, they cross only from its
 * origin: until they stand on it, the click's own interaction walks them there (a route request to the
 * origin, followed by the engine's route finder) and the ap-op comes again as they get near, so a click
 * elsewhere cancels it as any walk-then-act does. With no bank they can walk to, they get the engine's
 * "I can't reach that!". A player standing on a stone (a save from before this) gets off by the nearest
 * row they may use.
 */
public class BankStones
@Inject
internal constructor(
    private val locTypes: LocTypeList,
    private val rules: TransportRules,
    private val routeFactory: RouteFactory,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val types = locTypes.values.filter { it.internalName in NAMES }
        val missing = NAMES - types.mapNotNull { it.internalName }.toSet()
        check(missing.isEmpty()) { "BankStones: no loc type named $missing" }
        for (type in types) {
            check(type.op.getOrNull(0).equals(CROSS, ignoreCase = true)) { "BankStones: ${type.internalName} op1 is not $CROSS" }
            onApLoc1(type) { cross(it.loc, type.id) }
        }
    }

    /** [shown]: the type bound, keyed by the rows (a multiloc's child, as dt2_scar_stepping_stone_op), else the placed loc's. */
    private suspend fun ProtectedAccess.cross(loc: BoundLocInfo, shown: Int) {
        val at = player.coords
        val rows =
            LocTransports.around(shown, CROSS, loc.coords)
                .ifEmpty { LocTransports.around(loc.id, CROSS, loc.coords) }
                .sortedWith(compareBy({ it.origin.chebyshevDistance(at) }, { manhattan(it.origin, at) }))
        if (rows.isEmpty()) return
        val row =
            if (at == loc.coords) {
                // Standing on the stone clicked (a save from before): off by the nearest row the player may use.
                rows.firstOrNull { refusal(it) == null } ?: rows.first()
            } else {
                // The bank the player stands on: the origin with the shortest full route from here.
                rows.mapNotNull { r -> routeLength(r.origin)?.let { r to it } }.minByOrNull { it.second }?.first
                    ?: return mes(Constants.dm_reach)
            }
        // The rules first: a refused player stays where they are, told why.
        val refused = refusal(row)
        if (refused != null) {
            logger.info { "BANK STONES refused ${loc.coords} $at -> ${row.dest}: $refused" }
            mes(refused)
            return
        }
        if (at != loc.coords && player.coords != row.origin) {
            // Not there yet: the interaction goes on, walking the found route to the origin (the request replaces the
            // route to the stone), and the ap-op comes again once within the origin's distance of the stone.
            player.routeRequest = RouteRequestCoord(row.origin)
            apRange(row.origin.chebyshevDistance(loc.coords))
            return
        }
        if (!with(rules) { takeFare(row) }) return
        GameplayLog.transport(player) { "stones loc=${loc.id} at=${loc.coords} ${player.coords} -> ${row.dest}" }
        delay(1)
        telejump(row.dest)
    }

    /** Why [row] is refused ([SHUT] for a gate, the skill line for a level), or null when the player may use it. */
    private fun ProtectedAccess.refusal(row: LocTransport): String? =
        if (!rules.passes(player, row)) SHUT else with(rules) { skillRefusal(row) }

    private fun manhattan(a: CoordGrid, b: CoordGrid): Int = abs(a.x - b.x) + abs(a.z - b.z)

    /** Tiles of the full route from the player to [to] (0 when there), or null when there is none (no partial route). */
    private fun ProtectedAccess.routeLength(to: CoordGrid): Int? {
        if (player.coords == to) return 0
        if (player.coords.level != to.level) return null
        val route = routeFactory.create(player.avatar, to)
        if (!route.success || route.alternative) return null
        var from = player.coords
        var length = 0
        for (point in route.waypoints) {
            val next = CoordGrid(point.x, point.z, point.level)
            length += from.chebyshevDistance(next)
            from = next
        }
        return length
    }

    public companion object {
        /**
         * The stepping stones this script crosses. GenericObstacles' QUEST_OWNED (agility) names them too, so it leaves
         * them alone; BankStonesLiveTest fails when one is missing there.
         */
        public val NAMES: Set<String> =
            setOf(
                "dt2_scar_entry_stepping_stone",
                "dt2_scar_stepping_stone_op",
                "karamja_dungeon_stepping_stone_end",
                "tobquest_stepping_stone",
            )

        /** A gate shut (Authored: no Wiki line). */
        public const val SHUT: String = "You can't cross these stepping stones yet."

        private const val CROSS = "Cross"
    }
}
