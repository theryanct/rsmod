package org.rsmod.content.quests.playthrough

import java.io.File
import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.Constants
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.SpiderCaveWebTunnels
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * The Morytania Spider Cave's web tunnels (SpiderCaveWebTunnels), played for real: every live script loaded, the map's
 * own objects and collision. Each tunnel end is clicked from the other end's landing, beside the tunnel: the player
 * walks to it and lands past the pair, so every tunnel goes both ways. The maze tunnel (rancour's maze, not built) and
 * Araxxor's tunnel (his arena, a later item) are clicked from a tile in their reach: each says its line and moves
 * nobody.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpiderCaveTunnelsLiveTest {
    @Test
    fun GameTestState.`each web tunnel takes a real click both ways`() =
        world { bot ->
            val landings = SpiderCaveWebTunnels.LANDINGS
            for (land in landings.values) bot.run("tele ${land.x} ${land.z} 0")
            for ((end, land) in landings) {
                val other = checkNotNull(SpiderCaveWebTunnels.OTHER_END[end]) { "no other end for $end" }
                val from = checkNotNull(landings[other]) { "no landing for $other" }
                bot.run("tele ${from.x} ${from.z} 0")
                check(player.coords == from) { "no tele to $from: at ${player.coords}" }
                bot.press(end)
                var waited = 0
                while (player.coords != land && waited < CROSS_TICKS) {
                    advance()
                    waited++
                }
                check(player.coords == land) { "the web tunnel at $end, clicked from $from: at ${player.coords}, not $land" }
            }
        }

    @Test
    fun GameTestState.`the maze tunnel says its line and lets nobody through`() =
        world { bot ->
            val start = bot.beside(SpiderCaveWebTunnels.MAZE_TUNNEL)
            bot.run("tele ${start.x} ${start.z} 0")
            check(player.coords == start) { "no tele to $start: at ${player.coords}" }
            bot.press(SpiderCaveWebTunnels.MAZE_TUNNEL)
            val shown = ArrayList<String>()
            repeat(WAIT_TICKS) {
                advance()
                shown += client.filterIsInstance<IfSetText>().map { it.text.replace("<br>", " ") }
            }
            check(shown.any { it == SpiderCaveWebTunnels.MAZE_LINE }) { "no maze line from $start; shown: $shown" }
            check(player.coords == start) { "the maze tunnel moved the player to ${player.coords}" }
        }

    @Test
    fun GameTestState.`araxxor's tunnel says nothing interesting happens and moves nobody`() =
        world { bot ->
            val start = bot.beside(BOSS_TUNNEL)
            bot.run("tele ${start.x} ${start.z} 0")
            check(player.coords == start) { "no tele to $start: at ${player.coords}" }
            bot.press(BOSS_TUNNEL)
            var told = false
            repeat(WAIT_TICKS) {
                advance()
                if (!told) told = runCatching { assertMessageSent(Constants.dm_default) }.isSuccess
            }
            check(told) { "no \"${Constants.dm_default}\" from Araxxor's tunnel, clicked from $start" }
            check(player.coords == start) { "Araxxor's tunnel moved the player to ${player.coords}" }
        }

    private class Bot(val scope: GameTestScope, val session: BotSession, val real: LocRegistry, val map: CollisionFlagMap) {
        fun run(line: String): String = session.handle(line).also { scope.advance() }

        /** The tunnel the cache map places at [at] (a multiloc), clicked (op1) from where the player stands. */
        fun press(at: CoordGrid) {
            val loc = placed(at)
            with(scope) { player.opLoc1(loc) }
        }

        fun placed(at: CoordGrid): BoundLocInfo {
            val here = real.findAll(ZoneKey.from(at)).filter { it.coords == at }.toList()
            val loc = here.firstOrNull { scope.cacheTypes.locs[it.id]?.multiLoc?.isNotEmpty() == true }
            checkNotNull(loc) { "SETUP: no tunnel multiloc at $at: ${here.map { it.id }}" }
            return BoundLocInfo(loc, scope.locTypes[loc])
        }

        /** A walkable tile within 3 of the tunnel at [at] that is in its reach (the real map's collision). */
        fun beside(at: CoordGrid): CoordGrid {
            val loc = placed(at)
            for (d in 1..3) for (dx in -d..(loc.width - 1 + d)) for (dz in -d..(loc.length - 1 + d)) {
                val t = at.translate(dx, dz)
                if (!map.isZoneAllocated(t.x, t.z, t.level) || map[t.x, t.z, t.level] and BLOCKING != 0) continue
                val reached =
                    ReachStrategy.reached(
                        flags = map, level = t.level, srcX = t.x, srcZ = t.z, destX = at.x, destZ = at.z,
                        destWidth = loc.width, destLength = loc.length, srcSize = 1, locAngle = loc.angleId,
                        locShape = loc.shapeId, blockAccessFlags = loc.forceApproachFlags,
                    )
                if (reached) return t
            }
            error("SETUP: no walkable tile in the reach of the tunnel at $at")
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val map = checkNotNull(realCollision) { "no real collision" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                body(Bot(this, session, real, map))
            }
        } finally {
            PlaythroughMode.reset()
            PlaythroughMode.strict = strict
        }
    }

    private companion object {
        /** Araxxor's tunnel on the cache map (araxxor_boss_tunnel_multi). */
        val BOSS_TUNNEL = CoordGrid(3655, 9814, 0)
        /** The walk from the other end's landing (a few tiles) plus the squeeze's 2 ticks, with room. */
        const val CROSS_TICKS = 16
        const val WAIT_TICKS = 10
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
