package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.BankStones
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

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
     * gated on DT2 (varbit 15128 > 41), crossed by BankStones. The stone shows Cross (its child
     * dt2_scar_stepping_stone_op) from well before 41, so at 41 the click is really made: the player is told
     * BankStones.SHUT and stays. Above 41 it crosses both ways.
     */
    @Test
    fun GameTestState.`the scar's second stepping stone stays shut before desert treasure ii and crosses after`() =
        world { bot ->
            for (landing in listOf(STONE2_EAST_SIDE, STONE2_WEST_SIDE)) bot.run("tele ${landing.x} ${landing.z} 0")
            val dt2 = checkNotNull(cacheTypes.varbits.types[DT2_VARBIT]) { "no varbit $DT2_VARBIT" }
            player.setVarBit(dt2, DT2_STONE_SHUT)
            bot.press("dt2_scar_stepping_stone", "Cross", STONE2)
            val said = "clicked from ${player.coords}"
            var heard = false
            repeat(8) {
                advance()
                if (!heard) heard = runCatching { assertMessageSent(BankStones.SHUT) }.isSuccess
            }
            check(heard) { "no \"${BankStones.SHUT}\" at dt2_scar $DT2_STONE_SHUT: the click wasn't made or wasn't refused ($said)" }
            check(player.coords == STONE2_WEST_SIDE) { "the shut stone moved the player to ${player.coords} ($said)" }
            player.setVarBit(dt2, DT2_STONE_OPEN)
            bot.click("dt2_scar_stepping_stone", "Cross", STONE2, STONE2_EAST_SIDE)
            bot.click("dt2_scar_stepping_stone", "Cross", STONE2, STONE2_WEST_SIDE)
        }

    /**
     * One click from off the bank crosses (review of 6d0ac5538: the script walked short of the origin and stopped
     * without a word, so only a second click on the origin crossed). From beside the west bank, from beside the east
     * bank, and from 6 tiles west of the west bank: the player walks to the bank and crosses, all in one click.
     */
    @Test
    fun GameTestState.`one click from off either bank walks there and crosses`() =
        world { bot ->
            for (landing in listOf(STONES_EAST_SIDE, STONES_WEST_SIDE, WEST_OFF_BANK, EAST_OFF_BANK, WEST_FAR)) {
                bot.run("tele ${landing.x} ${landing.z} 0")
            }
            bot.run("tele ${WEST_OFF_BANK.x} ${WEST_OFF_BANK.z} 0")
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_WEST, STONES_EAST_SIDE)
            bot.run("tele ${EAST_OFF_BANK.x} ${EAST_OFF_BANK.z} 0")
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_EAST, STONES_WEST_SIDE)
            bot.run("tele ${WEST_FAR.x} ${WEST_FAR.z} 0")
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_WEST, STONES_EAST_SIDE, ticks = 16)
        }

    /**
     * A click elsewhere on the way to the bank cancels the crossing: the player goes where they clicked and never
     * crosses (every tick watched).
     */
    @Test
    fun GameTestState.`a walk click on the way to the bank cancels the crossing`() =
        world { bot ->
            for (landing in listOf(STONES_EAST_SIDE, STONES_WEST_SIDE, WEST_FAR, WEST_FAR_ASIDE)) bot.run("tele ${landing.x} ${landing.z} 0")
            bot.run("tele ${WEST_FAR.x} ${WEST_FAR.z} 0")
            bot.press("dt2_scar_entry_stepping_stone", "Cross", STONE_WEST)
            advance()
            advance()
            player.moveGameClick(WEST_FAR_ASIDE)
            val trail = mutableListOf(player.coords)
            repeat(16) {
                advance()
                trail += player.coords
            }
            check(STONES_EAST_SIDE !in trail) { "crossed after the walk click: $trail" }
            check(player.coords == WEST_FAR_ASIDE) { "not at the walk click's $WEST_FAR_ASIDE: $trail" }
        }

    /**
     * Left standing on a stone (a save from before): a click takes the player off it.
     */
    @Test
    fun GameTestState.`a player left on a stone gets off`() =
        world { bot ->
            for (landing in listOf(STONES_EAST_SIDE, STONE_WEST, STONES_WEST_SIDE)) bot.run("tele ${landing.x} ${landing.z} 0")
            bot.run("tele ${STONE_WEST.x} ${STONE_WEST.z} 0")
            check(player.coords == STONE_WEST) { "no tele onto the stone: ${player.coords}" }
            bot.click("dt2_scar_entry_stepping_stone", "Cross", STONE_WEST, STONES_EAST_SIDE)
        }

    private class Bot(val scope: GameTestScope, val session: BotSession, val real: LocRegistry) {
        fun run(line: String): String = session.handle(line).also { scope.advance() }

        fun press(name: String, op: String, at: CoordGrid) {
            val id = PlaythroughNames.loc(name)
            val found = real.findAll(ZoneKey.from(at)).toList().firstOrNull { it.id == id && it.coords == at }
            val loc = checkNotNull(found) { "SETUP: no real $name at $at" }
            val type = scope.locTypes[loc]
            // A multiloc's own type has no ops (its shown child has): only a plain one is checked here.
            val own = type.op.getOrNull(0)
            check(own == null || own.equals(op, ignoreCase = true)) {
                "SETUP: $name op1 is ${type.op.getOrNull(0)}, not $op"
            }
            with(scope) { player.opLoc1(BoundLocInfo(loc, type)) }
        }

        fun walk(to: CoordGrid) {
            val said = run("walk ${to.x} ${to.z} ${to.level}")
            check(scope.player.coords == to) { "no walk to $to: $said" }
        }

        /**
         * Clicks [op] (each of these is op1) on the real [name] object at [at] from exactly where the player stands;
         * they must land on [land]. Not the bot's `locat`: it first puts the player on a tile beside the target.
         */
        fun click(name: String, op: String, at: CoordGrid, land: CoordGrid, ticks: Int = 8) {
            val from = scope.player.coords
            press(name, op, at)
            scope.advance()
            val said = "clicked $name '$op' at $at from $from"
            var waited = 0
            while (scope.player.coords != land && waited < ticks) {
                scope.advance()
                waited++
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
                body(Bot(this, session, real))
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
        /** Off the banks (the reviewer's tiles; reach_bfs on the cache map: each walks to its bank). */
        val WEST_OFF_BANK = CoordGrid(2029, 6431, 0)
        val EAST_OFF_BANK = CoordGrid(2035, 6429, 0)
        /** 6 tiles west of the west bank, and a tile 2 north of it for a walk click. */
        val WEST_FAR = CoordGrid(2023, 6430, 0)
        val WEST_FAR_ASIDE = CoordGrid(2023, 6432, 0)
        val CAMP_SIDE = CoordGrid(2064, 6436, 0)
        val ISLAND_SIDE = CoordGrid(2066, 6370, 0)
        /** The second stone (cache map) and its banks (Shortest Path "Cross Stepping Stone 49529"). */
        val STONE2 = CoordGrid(2096, 6382, 0)
        val STONE2_WEST_SIDE = CoordGrid(2094, 6382, 0)
        val STONE2_EAST_SIDE = CoordGrid(2098, 6382, 0)
        /** Desert Treasure II's progress varbit; Shortest Path opens the stone above 41. */
        const val DT2_VARBIT = 15128
        const val DT2_STONE_SHUT = 41
        const val DT2_STONE_OPEN = 42
    }
}
