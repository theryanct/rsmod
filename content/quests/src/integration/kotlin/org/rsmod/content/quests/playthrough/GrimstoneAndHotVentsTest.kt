package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * rsmod-backlog#1388, clicked for real on the booted map with every live script loaded:
 * - Grimstone cave (`loc_transports_hand.tsv`, Shortest Path's rows): the entrance (60117 Enter, 2911,4067) leads into the
 *   Grimstone Dungeon (2887,10481) and the exit (60118 Exit) back out. Wiki "Cave entrance (Grimstone)": option Enter, no
 *   requirement listed (reaching the island takes 87 Sailing, which this server doesn't gate).
 * - Mor Ul Rek's hot vent doors (`loc_transports_gated.tsv`, 30266 Pass): in only with a fire cape held or worn (Wiki "Hot
 *   vent door": "Passing to the inner area requires a fire cape or fire max cape"; Shortest Path adds both capes' (l)
 *   copies, 24223 and 24134). The infernal cape is not on that list (Wiki "Hot vent door" and "Mor Ul Rek" name only the
 *   fire capes), so it doesn't open them; the way out (`loc_transports.tsv`) is free.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrimstoneAndHotVentsTest {
    @Test
    fun GameTestState.`the grimstone cave leads in and back out`() = world { bot ->
        bot.run("tele ${CAVE_OUTSIDE.x} ${CAVE_OUTSIDE.z} ${CAVE_OUTSIDE.level}")
        bot.run("loc grimstone_cave_entrance Enter")
        check(player.coords == CAVE_INSIDE) { "the entrance left the player at ${player.coords}, not $CAVE_INSIDE" }
        bot.run("loc grimstone_cave_exit Exit")
        check(player.coords == CAVE_OUTSIDE) { "the exit left the player at ${player.coords}, not $CAVE_OUTSIDE" }
    }

    @Test
    fun GameTestState.`every hot vent door refuses a player without a fire cape`() = world { bot ->
        val wrong = VENTS.mapNotNull { (outer, inner) -> bot.pass(outer).takeIf { it != outer }?.let { "$outer -> $it ($inner)" } }
        check(wrong.isEmpty()) { "${wrong.size} let a player in without a cape:\n" + wrong.joinToString("\n") }
    }

    @Test
    fun GameTestState.`an infernal cape alone does not open the hot vent doors`() = world { bot ->
        bot.run("give infernal_cape")
        val (outer, _) = VENTS.first()
        val at = bot.pass(outer)
        check(at == outer) { "the infernal cape let the player through: $outer -> $at" }
    }

    @Test
    fun GameTestState.`a carried fire cape opens every hot vent door, and each lets the player back out`() = world { bot ->
        bot.run("give tzhaar_cape_fire")
        val wrong = ArrayList<String>()
        for ((outer, inner) in VENTS) {
            val inAt = bot.pass(outer)
            if (inAt != inner) wrong += "in: $outer -> $inAt, not $inner"
            val outAt = bot.pass(inner)
            if (outAt != outer) wrong += "out: $inner -> $outAt, not $outer"
        }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }

    @Test
    fun GameTestState.`a worn fire cape opens the hot vent doors`() = world { bot ->
        bot.run("give tzhaar_cape_fire")
        bot.run("wear tzhaar_cape_fire")
        val (outer, inner) = VENTS.first()
        val at = bot.pass(outer)
        check(at == inner) { "worn fire cape: $outer -> $at, not $inner" }
    }

    @Test
    fun GameTestState.`without a cape the way out is still free`() = world { bot ->
        val (outer, inner) = VENTS.first()
        val at = bot.pass(inner)
        check(at == outer) { "the way out without a cape: $inner -> $at, not $outer" }
    }

    private class Bot(val scope: GameTestScope, val session: BotSession) {
        fun run(line: String): String = session.handle(line).also { repeat(3) { scope.advance() } }

        /** Clicks Pass on the hot vent door nearest [from], from [from]; where the player ends up. */
        fun pass(from: CoordGrid): CoordGrid {
            session.handle("close")
            session.handle("tele ${from.x} ${from.z} ${from.level}")
            run("loc tzhaar_city_passthrough Pass")
            return scope.player.coords
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                for ((id, at) in MAP_LOCS) {
                    val near = (-8..8 step 8).flatMap { dx -> (-8..8 step 8).map { dz -> ZoneKey.from(at.translate(dx, dz)) } }
                    check(near.any { zone -> real.findAll(zone).any { it.id == id } }) { "loc $id isn't near $at on the map" }
                }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                body(Bot(this, session))
            }
        } finally {
            PlaythroughMode.reset()
            PlaythroughMode.strict = strict
        }
    }

    private companion object {
        /** The rows' tiles (Shortest Path transports.tsv): outside the entrance, inside by the exit. */
        val CAVE_OUTSIDE = CoordGrid(2911, 4067, 0)
        val CAVE_INSIDE = CoordGrid(2887, 10481, 0)

        /** Each hot vent door: the outer city's side, the inner city's side (loc_transports_gated.tsv). */
        val VENTS =
            listOf(
                CoordGrid(2436, 5121, 0) to CoordGrid(2436, 5119, 0),
                CoordGrid(2457, 5120, 0) to CoordGrid(2457, 5118, 0),
                CoordGrid(2474, 5138, 0) to CoordGrid(2474, 5136, 0),
                CoordGrid(2493, 5174, 0) to CoordGrid(2495, 5174, 0),
                CoordGrid(2494, 5157, 0) to CoordGrid(2496, 5157, 0),
            )

        val MAP_LOCS = listOf(60117 to CAVE_OUTSIDE, 60118 to CAVE_INSIDE) + VENTS.map { 30266 to it.first }
    }
}
