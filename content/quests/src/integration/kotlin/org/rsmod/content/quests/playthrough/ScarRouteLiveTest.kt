package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.map.CoordGrid

/**
 * The way through the Scar to the Leviathan's island (Wiki "The Leviathan": "proceed east of the Abyssal Rift
 * towards Wizard Persten's camp. A rowboat there can then be used to reach the island"), played for real: every live
 * script loaded, the map's own objects and collision. Each click is made from where the player stands after walking
 * there. The stepping stones stand 2 tiles off each bank with a blocked edge between (dt2_scar_falloff1), and agility's
 * generic stepping stones (a hop onto the stone) used to take the click: the player was left on a walled-in stone.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ScarRouteLiveTest {
    @Test
    fun GameTestState.`a player walks from the rift over the stones to the island and back out through the rift`() =
        world { bot ->
            // The bot copies the real map into its world only around a tele or a walk: load the far landings
            // first (a jump into a zone that isn't there is refused), then start at the rift's landing.
            for (landing in listOf(TEMPLE, ISLAND_SIDE, CAMP_SIDE, STONES_EAST_SIDE)) bot.run("tele ${landing.x} ${landing.z} 0")
            bot.run("tele ${SCAR_LANDING.x} ${SCAR_LANDING.z} 0")
            bot.walk(STONES_WEST_SIDE)
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_WEST, STONES_EAST_SIDE)
            bot.walk(CAMP_SIDE)
            bot.click("dt2_scar_boat_camp", "Travel", CAMP_BOAT, ISLAND_SIDE)
            bot.click("dt2_scar_boat_island", "Travel", ISLAND_BOAT, CAMP_SIDE)
            bot.walk(STONES_EAST_SIDE)
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_EAST, STONES_WEST_SIDE)
            bot.walk(SCAR_LANDING)
            bot.click("dt2_scar_rift", "Enter", RIFT, TEMPLE)
        }

    /** Talk-to (Transcript:Catalytic Guardian, after Desert Treasure II): "Yes." sends the player to the Scar. */
    @Test
    fun GameTestState.`talking to the catalytic guardian sends the player to the scar`() =
        world { bot ->
            for (landing in listOf(SCAR_LANDING, TEMPLE)) bot.run("tele ${landing.x} ${landing.z} 0")
            val said = bot.run("talk dt2_catalytic_guardian_2ops Yes.")
            var ticks = 0
            while (player.coords != SCAR_LANDING && ticks < 12) {
                advance()
                ticks++
            }
            check(player.coords == SCAR_LANDING) { "Talk-to 'Yes.' left the player at ${player.coords} ($said)" }
        }

    /**
     * The second stepping stone (dt2_scar_stepping_stone at 2096,6382, past the Leviathan): Shortest Path's rows,
     * gated on DT2 (varbit 15128 > 41). Below that it leaves the player where they are; above it, it crosses both ways.
     */
    @Test
    fun GameTestState.`the scar's second stepping stone stays shut before desert treasure ii and crosses after`() =
        world { bot ->
            for (landing in listOf(STONE2_EAST_SIDE, STONE2_WEST_SIDE)) bot.run("tele ${landing.x} ${landing.z} 0")
            val said = bot.run("locat dt2_scar_stepping_stone Cross ${STONE2.x} ${STONE2.z} 0")
            repeat(6) { advance() }
            check(player.coords == STONE2_WEST_SIDE) { "the shut stone moved the player to ${player.coords} ($said)" }
            val dt2 = checkNotNull(cacheTypes.varbits.types[DT2_VARBIT]) { "no varbit $DT2_VARBIT" }
            player.setVarBit(dt2, DT2_STONE_OPEN)
            bot.click("dt2_scar_stepping_stone", "Cross", STONE2, STONE2_EAST_SIDE)
            bot.click("dt2_scar_stepping_stone", "Cross", STONE2, STONE2_WEST_SIDE)
        }

    private class Bot(val scope: GameTestScope, val session: BotSession) {
        fun run(line: String): String = session.handle(line).also { scope.advance() }

        fun walk(to: CoordGrid) {
            val said = run("walk ${to.x} ${to.z} ${to.level}")
            check(scope.player.coords == to) { "no walk to $to: $said" }
        }

        /** Clicks [op] on the [name] object at [at] from where the player stands; they must land on [land]. */
        fun click(name: String, op: String, at: CoordGrid, land: CoordGrid) {
            val from = scope.player.coords
            val said = run("locat $name $op ${at.x} ${at.z} ${at.level}")
            var ticks = 0
            while (scope.player.coords != land && ticks < 8) {
                scope.advance()
                ticks++
            }
            check(scope.player.coords == land) { "$name '$op' at $at from $from: at ${scope.player.coords}, not $land ($said)" }
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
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
        /** Cache map placements. */
        val RIFT = CoordGrid(2011, 6432, 0)
        val STONE_WEST = CoordGrid(2031, 6430, 0)
        val STONE_EAST = CoordGrid(2033, 6430, 0)
        val CAMP_BOAT = CoordGrid(2065, 6435, 0)
        val ISLAND_BOAT = CoordGrid(2065, 6371, 0)
        /** The rows' tiles (loc_transports_hand.tsv) and the Catalytic Guardian's landing. */
        val SCAR_LANDING = CoordGrid(2012, 6435, 0)
        val TEMPLE = CoordGrid(3613, 9472, 0)
        val STONES_WEST_SIDE = CoordGrid(2029, 6430, 0)
        val STONES_EAST_SIDE = CoordGrid(2035, 6430, 0)
        val CAMP_SIDE = CoordGrid(2064, 6436, 0)
        val ISLAND_SIDE = CoordGrid(2066, 6370, 0)
        /** The second stone (cache map) and its banks (Shortest Path "Cross Stepping Stone 49529"). */
        val STONE2 = CoordGrid(2096, 6382, 0)
        val STONE2_WEST_SIDE = CoordGrid(2094, 6382, 0)
        val STONE2_EAST_SIDE = CoordGrid(2098, 6382, 0)
        /** Desert Treasure II's progress varbit; Shortest Path opens the stone above 41. */
        const val DT2_VARBIT = 15128
        const val DT2_STONE_OPEN = 42
    }
}
