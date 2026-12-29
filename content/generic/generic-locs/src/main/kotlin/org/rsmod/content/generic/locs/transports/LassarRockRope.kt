package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApLoc1
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.movement.RouteRequestCoord
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The sinkhole's rope down to the Lassar Undercity (rsmod-backlog#402, the Whisperer; a DT2 stand-in, #1466): the entry
 * rock's Climb-rope child ([NAME], placed by bosses specs/whisperer.toml's stand_ins at 2922,5827).
 *
 * It is grabbed from the sinkhole's edge, one tile south. The rock is a wall on the north side of its tile, and that
 * tile and the one north of it are blocked floor. So the engine's wall reach (its own tile or the one across the wall)
 * finds no tile: on the real map the route from the edge fails ("CANT-REACH", CI 52444320564 / 52446390849), and
 * TransportFallback's op never fired. This approach handler climbs from the edge instead, and only from the edge (the
 * row's origin, loc_transports_hand.tsv). Clicked from further away, the player walks there and the ap-op comes again
 * within a tile of the rock. There is no climbing from the far side: its tiles are blocked, and the handler fires only on
 * the origin.
 *
 * The climb is the row's, the same as TransportFallback's run: its gates and fare by [TransportRules], then a tick, then
 * the telejump to 2587,6435 beside the undercity's rope. Desert Treasure II removes the row and this script.
 *
 * The rock's other form ([UNTIED], "Attach-rope"): in the original a player ties a rope to the rock in DT2 (Quest Helper's
 * steps: attachRope, then descendDownRope) and the rope stays after. The stand-in shows the rope form to every player
 * from startup and on each login, so this form isn't seen; should a player see it, Attach-rope does what the screen
 * after it does, the climb (the rope is taken as tied: no rope item, as no quest is built to ask for one). Op coverage
 * (C1, Batch boot 52449604809) found it unbound.
 */
public class LassarRockRope
@Inject
internal constructor(private val locTypes: LocTypeList, private val rules: TransportRules) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val rope = locTypes.values.singleOrNull { it.internalName == NAME }
        checkNotNull(rope) { "LassarRockRope: no loc type named $NAME" }
        check(rope.op.getOrNull(0).equals(CLIMB, ignoreCase = true)) { "LassarRockRope: $NAME op1 is not $CLIMB" }
        val untied = locTypes.values.singleOrNull { it.internalName == UNTIED }
        checkNotNull(untied) { "LassarRockRope: no loc type named $UNTIED" }
        check(untied.op.getOrNull(0).equals(ATTACH, ignoreCase = true)) { "LassarRockRope: $UNTIED op1 is not $ATTACH" }
        onApLoc1(rope) { climb(rope.id, it.loc) }
        onApLoc1(untied) { climb(rope.id, it.loc) }
    }

    /** The climb by the rope form's row ([ropeId]), whichever form was clicked. */
    private suspend fun ProtectedAccess.climb(ropeId: Int, loc: BoundLocInfo) {
        val row = LocTransports.around(ropeId, CLIMB, loc.coords).singleOrNull()
        if (row == null) {
            logger.warn { "LASSAR ROPE no single $CLIMB row at ${loc.coords}" }
            return
        }
        if (player.coords != row.origin) {
            if (player.coords.level != row.origin.level) return mes(Constants.dm_reach)
            // Not at the edge yet: walk there; the ap-op comes again within the edge's distance of the rock.
            player.routeRequest = RouteRequestCoord(row.origin)
            apRange(row.origin.chebyshevDistance(loc.coords))
            return
        }
        if (!rules.passes(player, row)) {
            logger.info { "LASSAR ROPE refused ${loc.coords}: gates unmet" }
            return
        }
        with(rules) {
            val short = skillRefusal(row)
            if (short != null) {
                mes(short)
                return
            }
            if (!takeFare(row)) return
        }
        GameplayLog.transport(player) { "lassar rope loc=${loc.id} at=${loc.coords} ${player.coords} -> ${row.dest}" }
        delay(1)
        telejump(row.dest)
    }

    public companion object {
        public const val NAME: String = "dt2_lassar_entry_rock_rope"
        /** The rock before DT2's rope is tied (its multiloc's other child). */
        public const val UNTIED: String = "dt2_lassar_entry_rock_op"
        private const val CLIMB = "Climb-rope"
        private const val ATTACH = "Attach-rope"
    }
}
