package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.BankStones
import org.rsmod.content.skills.agility.GenericObstacles
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Stepping stones crossed bank to bank in one click (generic-locs BankStones), played on the real map with every live
 * script loaded. Agility's generic stepping stones (a hop onto the stone) used to take these clicks and leave the player
 * on a stone with water or a blocked edge all round (rsmod-backlog#1504).
 *
 * - Eastern Brimhaven Dungeon (Wiki "Stepping stones (Eastern Brimhaven Dungeon)"): 56 Agility toward the island from
 *   either side, level 1 away from it.
 * - The hespori island's stone in Mort Myre Swamp: east is A Night at the Theatre's (not built), so it is shut with
 *   quest gates on (the default) and open with them off; west is free.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BankStonesLiveTest {
    @Test
    fun GameTestState.`brimhaven stones need 56 agility toward the island and nothing away from it`() =
        world { bot ->
            bot.load(listOf(ISLAND_NORTH, ISLAND_SOUTH, DRAGON_SIDE, ENTRANCE_SIDE))
            bot.agility(55)
            bot.refused("karamja_dungeon_stepping_stone_end", STONE_ENTRANCE, "You need an Agility level of 56 to do that.")
            bot.agility(56)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_ENTRANCE, ISLAND_NORTH)
            bot.agility(1)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_ISLAND_NORTH, ENTRANCE_SIDE)
            // (The far stone of a pair isn't clicked from a bank here: at this pair a wall stands between a bank and
            // its far stone, so that click never reaches the script.)
            // The southern pair: toward the island from the red dragons' side, then back.
            bot.tele(DRAGON_SIDE)
            bot.agility(55)
            bot.refused("karamja_dungeon_stepping_stone_end", STONE_DRAGONS, "You need an Agility level of 56 to do that.")
            bot.agility(56)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_DRAGONS, ISLAND_SOUTH)
            bot.agility(1)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_ISLAND_SOUTH, DRAGON_SIDE)
        }

    @Test
    fun GameTestState.`a player left standing on a brimhaven stone gets off with a click`() =
        world { bot ->
            bot.load(listOf(ISLAND_NORTH, ENTRANCE_SIDE))
            bot.agility(1)
            bot.tele(STONE_ENTRANCE)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_ENTRANCE, ENTRANCE_SIDE)
        }

    @Test
    fun GameTestState.`the tobquest stone stays shut eastward and lets a player back west`() =
        world { bot ->
            bot.load(listOf(TOB_EAST, TOB_WEST))
            bot.tele(TOB_EAST)
            bot.click("tobquest_stepping_stone", TOB_STONE, TOB_WEST)
            bot.refused("tobquest_stepping_stone", TOB_STONE, BankStones.SHUT)
            // Left standing on the stone: off to the free side.
            bot.tele(TOB_STONE)
            bot.click("tobquest_stepping_stone", TOB_STONE, TOB_WEST)
        }

    /**
     * With quest gates off (Feature.QuestGates, as every quest-gated transport) the way east onto the hespori island is
     * open: one click from the west bank lands on the east bank. Turned on again, the same click is refused, so the
     * toggle is what opened it.
     */
    @Test
    fun GameTestState.`with quest gates off the tobquest stone crosses eastward`() =
        world { bot ->
            bot.load(listOf(TOB_EAST, TOB_WEST))
            bot.tele(TOB_WEST)
            try {
                player.setFeature(Feature.QuestGates, false)
                bot.click("tobquest_stepping_stone", TOB_STONE, TOB_EAST)
                bot.click("tobquest_stepping_stone", TOB_STONE, TOB_WEST)
            } finally {
                player.setFeature(Feature.QuestGates, true)
            }
            bot.refused("tobquest_stepping_stone", TOB_STONE, BankStones.SHUT)
        }

    /**
     * Refused from off the bank (an earlier build moved the player from both tiles). The engine's own approach to an
     * ap-op may walk the player a step or two until the stone is in sight; the script itself must not move them. Every
     * tick is watched: no move of more than a run step (2 tiles) in one tick, no landing on either bank's far side or
     * the stone, and the refusal is said.
     */
    @Test
    fun GameTestState.`a refused click from off the bank never jumps or crosses`() =
        world { bot ->
            bot.load(listOf(ENTRANCE_SIDE, ISLAND_NORTH, BRIMHAVEN_OFF_BANK, TOB_WEST, TOB_EAST, TOB_OFF_BANK, TOB_FAR_WEST))
            bot.agility(55)
            bot.tele(BRIMHAVEN_OFF_BANK)
            bot.refused(
                "karamja_dungeon_stepping_stone_end",
                STONE_ENTRANCE,
                "You need an Agility level of 56 to do that.",
                forbidden = listOf(STONE_ENTRANCE, ISLAND_NORTH),
            )
            bot.tele(TOB_OFF_BANK)
            bot.refused("tobquest_stepping_stone", TOB_STONE, BankStones.SHUT, forbidden = listOf(TOB_STONE, TOB_EAST))
            // South of the stone both origins are equally far in a straight line (5 tiles, 7 by steps): an earlier build
            // took the east one, its walk failed and the player was put on the west origin. The bank they can walk to
            // decides. The tie leans on load order: BankStones' sort keeps equal rows as LocTransports loaded them, the
            // generated file's east-origin row before the hand file's west one, so a straight-line pick would take east
            // and fail here. Reorder those files and that regression would pass this case.
            bot.tele(TOB_FAR_WEST)
            bot.refused("tobquest_stepping_stone", TOB_STONE, BankStones.SHUT, forbidden = listOf(TOB_STONE, TOB_EAST))
        }

    /**
     * One click from off the bank crosses when allowed (an earlier build walked short of the origin and stopped without
     * a word). Brimhaven at 56 Agility from a tile south-east of the entrance bank, whose
     * way to the bank is longer than the straight line (a detour); the hespori stone's free way west from off the east bank.
     */
    @Test
    fun GameTestState.`an allowed crossing from off the bank takes one click`() =
        world { bot ->
            bot.load(listOf(ENTRANCE_SIDE, ISLAND_NORTH, BRIMHAVEN_OFF_BANK, TOB_WEST, TOB_EAST, TOB_EAST_OFF_BANK))
            bot.agility(56)
            bot.tele(BRIMHAVEN_OFF_BANK)
            bot.click("karamja_dungeon_stepping_stone_end", STONE_ENTRANCE, ISLAND_NORTH)
            bot.tele(TOB_EAST_OFF_BANK)
            bot.click("tobquest_stepping_stone", TOB_STONE, TOB_WEST)
        }

    /**
     * Neither bank can be walked to (the tiles round the player blocked by a loc flag on the collision map, which
     * blocks walking and not sight; taken off again after, as the map is shared by every test of this class): the
     * player is told "I can't reach that!" and stays, instead of silence.
     */
    @Test
    fun GameTestState.`a player who can reach neither bank is told so`() =
        world { bot ->
            bot.load(listOf(TOB_WEST, TOB_EAST, TOB_OFF_BANK))
            bot.tele(TOB_OFF_BANK)
            val walled = mutableListOf<CoordGrid>()
            try {
                for (dx in -1..1) for (dz in -1..1) {
                    val tile = TOB_OFF_BANK.translate(dx, dz)
                    if (tile == TOB_OFF_BANK || bot.collision[tile.x, tile.z, tile.level] and CollisionFlag.LOC != 0) continue
                    bot.collision.add(tile.x, tile.z, tile.level, CollisionFlag.LOC)
                    walled += tile
                }
                bot.refused("tobquest_stepping_stone", TOB_STONE, CANT_REACH)
            } finally {
                for (tile in walled) bot.collision.remove(tile.x, tile.z, tile.level, CollisionFlag.LOC)
            }
        }

    /**
     * GenericObstacles' BANK_STONES (agility, part of its QUEST_OWNED) and BankStones.NAMES (generic-locs) are two lists:
     * this keeps them one, both ways, and checks GenericObstacles really leaves each to BankStones.
     */
    @Test
    fun GameTestState.`generic obstacles leave every bank stone to bank stones`() =
        runGameTest(GenericObstacles::class) {
            assertEquals(BankStones.NAMES, GenericObstacles.BANK_STONES) {
                "GenericObstacles.BANK_STONES and BankStones.NAMES differ: name each stone in both"
            }
            for (name in BankStones.NAMES) {
                val type = cacheTypes.locs.values.first { it.internalName == name }
                assertFalse(eventBus.isClaimed(LocEvents.Ap1::class.java, type.id)) {
                    "GenericObstacles binds $name: add it to its QUEST_OWNED"
                }
            }
        }

    private class Bot(
        val scope: GameTestScope,
        val session: BotSession,
        val real: LocRegistry,
        val collision: CollisionFlagMap,
    ) {
        fun run(line: String): String = session.handle(line).also { scope.advance() }

        /** The bot copies the real map only around a tele or a walk: load each landing first. */
        fun load(tiles: List<CoordGrid>) {
            for (tile in tiles) tele(tile)
        }

        fun tele(to: CoordGrid) {
            val said = run("tele ${to.x} ${to.z} ${to.level}")
            check(scope.player.coords == to) { "no tele to $to: $said" }
        }

        /**
         * Op1 on the real [name] loc at [at], from exactly where the player stands. Not the bot's `locat`: it first
         * puts the player on a tile beside the target, so a click from the bank, from further off or from a stone
         * would really be one from that tile.
         */
        fun press(name: String, at: CoordGrid) {
            val id = PlaythroughNames.loc(name)
            val found = real.findAll(ZoneKey.from(at)).toList().firstOrNull { it.id == id && it.coords == at }
            val loc = checkNotNull(found) { "SETUP: no real $name at $at" }
            with(scope) { player.opLoc1(BoundLocInfo(loc, locTypes[loc])) }
        }

        fun agility(level: Int) {
            with(scope) {
                player.setBaseLevel(stats.agility, level)
                player.setCurrentLevel(stats.agility, level)
            }
        }

        /** Clicks Cross on the [name] stone at [at] from exactly where the player stands; they must land on [land]. */
        fun click(name: String, at: CoordGrid, land: CoordGrid) {
            val from = scope.player.coords
            press(name, at)
            scope.advance()
            val said = "clicked $name at $at from $from"
            var ticks = 0
            while (scope.player.coords != land && ticks < 12) {
                scope.advance()
                ticks++
            }
            check(scope.player.coords == land) { "$name at $at from $from: at ${scope.player.coords}, not $land ($said)" }
        }

        /**
         * Clicks Cross on the [name] stone at [at] from exactly where the player stands (the real loc, opLoc1: the bot's
         * `locat` first puts the player on a tile beside the target, which hid what the script does): the player is
         * told [line]. With [forbidden] empty they stay exactly where they are; otherwise every tick is watched: no move
         * of more than 2 tiles (a run step) in a tick and no tile of [forbidden] (the stone, the far bank).
         */
        fun refused(name: String, at: CoordGrid, line: String, forbidden: List<CoordGrid> = emptyList()) {
            val from = scope.player.coords
            press(name, at)
            val said = "clicked $name at $at from $from"
            val trail = mutableListOf(from)
            var heard = false
            var ticks = 0
            while (ticks < 12) {
                if (!heard) heard = runCatching { scope.assertMessageSent(line) }.isSuccess
                scope.advance()
                trail += scope.player.coords
                ticks++
            }
            check(heard) { "$name at $at from $from: no \"$line\" ($said) trail $trail" }
            for ((a, b) in trail.zipWithNext()) {
                check(a.chebyshevDistance(b) <= 2) { "$name at $at from $from: jumped $a -> $b (trail $trail)" }
            }
            check(trail.none { it in forbidden }) { "$name at $at from $from: reached ${trail.filter { it in forbidden }} ($trail)" }
            if (forbidden.isEmpty()) {
                check(scope.player.coords == from) { "$name at $at from $from: moved to ${scope.player.coords} ($said)" }
            }
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                body(Bot(this, session, real, deps.collision))
            }
        } finally {
            PlaythroughMode.reset()
            PlaythroughMode.strict = strict
        }
    }

    private companion object {
        /** Cache map placements (karamja_dungeon_stepping_stone_end, tobquest_stepping_stone). */
        val STONE_ENTRANCE = CoordGrid(2684, 9548, 0)
        val STONE_ISLAND_NORTH = CoordGrid(2688, 9547, 0)
        val STONE_ISLAND_SOUTH = CoordGrid(2695, 9531, 0)
        val STONE_DRAGONS = CoordGrid(2696, 9527, 0)
        val TOB_STONE = CoordGrid(3499, 3355, 0)
        /** The rows' banks (loc_transports.tsv, loc_transports_hand.tsv). */
        val ENTRANCE_SIDE = CoordGrid(2682, 9548, 0)
        val ISLAND_NORTH = CoordGrid(2690, 9547, 0)
        val ISLAND_SOUTH = CoordGrid(2695, 9533, 0)
        val DRAGON_SIDE = CoordGrid(2697, 9525, 0)
        val TOB_WEST = CoordGrid(3497, 3355, 0)
        val TOB_EAST = CoordGrid(3501, 3355, 0)
        /** Off each bank, where walking to the bank is longer than the straight line. */
        val BRIMHAVEN_OFF_BANK = CoordGrid(2683, 9545, 0)
        val TOB_OFF_BANK = CoordGrid(3498, 3359, 0)
        /** Off the east bank (reach_bfs on the cache map: walks to 3501,3355). */
        val TOB_EAST_OFF_BANK = CoordGrid(3503, 3357, 0)
        /** The engine's line (Constants.dm_reach). */
        const val CANT_REACH = "I can't reach that!"
        /** South of the stone, as far from either origin in a straight line; only the west one can be walked to. */
        val TOB_FAR_WEST = CoordGrid(3499, 3350, 0)
    }
}
