package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * tools/ci/climb_pairs.py counts a climb as served (not left to the ladder guess) when a loc
 * transport row covers it. Three up/down pairs from the climbs that rule took off the baseline (both
 * locs of each pair are among them), in three regions, climbed both ways with the ladder fallback
 * loaded too: the transport row wins and the player lands on the real tile and
 * level. The guess would not: up from Brimhaven Dungeon's level 0 it lands on the surface, the
 * bamboo ladder's guess stops on level 1, and Hosidius's ladder comes up 128 tiles from the hole.
 * Further tests climb bridge-level locs (placed on level 0 here, as GameMapDecoder stands them)
 * and the hand-kept climb rows, and check those rows' landings on the real map.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ServedClimbsTest {
    @Test
    fun GameTestState.`brimhaven dungeon cave stairs climb between levels 0 and 2`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb("karam_dungeon_cavestairs", "Walk-up", CoordGrid(2648, 9592, 0), listOf(CoordGrid(2643, 9595, 2)))
            climb(
                "karam_dungeon_cavestairs_lev2_down",
                "Walk-down",
                CoordGrid(2644, 9593, 2),
                listOf(CoordGrid(2649, 9591, 0)),
            )
        }

    @Test
    fun GameTestState.`ape atoll bridge ladder climbs between levels 0 and 2`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb("mm_bridge_ladder", "Climb-up", CoordGrid(2803, 2734, 0), listOf(CoordGrid(2803, 2733, 2)))
            climb("mm_bridge_ladder_top", "Climb-down", CoordGrid(2803, 2734, 2), listOf(CoordGrid(2803, 2735, 0)))
        }

    @Test
    fun GameTestState.`hosidius dungeon ladder goes down from the surface and back up`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "hosdun_entrance_ladder_hole",
                "Climb-down",
                CoordGrid(1702, 3574, 0),
                listOf(CoordGrid(1830, 9973, 0)),
            )
            climb("hosdun_entrance_ladder", "Climb-up", CoordGrid(1830, 9974, 0), listOf(CoordGrid(1702, 3575, 0)))
        }

    /**
     * The cache stores these on level 1 under a bridge (level-1 LINK_BELOW), and the game, like
     * GameMapDecoder, stands them on level 0, where their transport row is. Placed with the map's own
     * angle, the player starting on the row's origin tile.
     */
    @Test
    fun GameTestState.`bridge-level climbs on level 0 take their transport row`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "pandemonium_ladder_down",
                "Climb-down",
                CoordGrid(3046, 2980, 0),
                listOf(CoordGrid(1503, 4642, 0)),
                LocAngle.West,
                stand = CoordGrid(3046, 2979, 0),
            )
            climb(
                "zeah_cata_exit_02",
                "Climb-up",
                CoordGrid(1650, 9986, 0),
                listOf(CoordGrid(1469, 3653, 0)),
                LocAngle.South,
                stand = CoordGrid(1649, 9986, 0),
            )
            climb(
                "slp_basement_exit",
                "Climb-up",
                CoordGrid(3733, 9683, 0),
                listOf(CoordGrid(3720, 3307, 0)),
                LocAngle.East,
                stand = CoordGrid(3732, 9683, 0),
            )
            climb(
                "hunterguild_stairs_up01",
                "Climb-up",
                CoordGrid(1557, 9448, 0),
                listOf(CoordGrid(1557, 3047, 0), CoordGrid(1558, 3047, 0)),
                LocAngle.West,
                stand = CoordGrid(1557, 9451, 0),
            )
        }

    /** loc_transports_hand.tsv's climb block (2026-12-12): rows the generated file misses. */
    @Test
    fun GameTestState.`hand-kept climb rows take the player to their landing`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "balance40up",
                "Climb-up",
                CoordGrid(2578, 9584, 0),
                listOf(CoordGrid(2567, 9524, 0)),
                LocAngle.West,
                stand = CoordGrid(2578, 9583, 0),
            )
            climb(
                "myq4_hideout_exit",
                "Climb-up",
                CoordGrid(3604, 9611, 0),
                listOf(CoordGrid(3606, 3215, 0)),
                LocAngle.East,
                stand = CoordGrid(3603, 9611, 0),
            )
            climb(
                "prif_crystal_staircase_k",
                "Climb up",
                CoordGrid(3263, 6079, 0),
                listOf(CoordGrid(3268, 6082, 2)),
                LocAngle.West,
                stand = CoordGrid(3263, 6078, 0),
            )
        }

    /**
     * The map-placed block: each lands on the partner loc's approach tile (the open tile nearest the
     * climber's origin from which the partner is reached), on the floor the guess misses.
     */
    @Test
    fun GameTestState.`map-placed climb rows reach the partner's floor`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb(
                "goblin_ladder_bottom",
                "Climb-up",
                CoordGrid(2954, 3497, 0),
                listOf(CoordGrid(2953, 3497, 2)),
                LocAngle.South,
                stand = CoordGrid(2953, 3497, 0),
            )
            climb(
                "tapoyauik_temple_entrance",
                "Climb-down",
                CoordGrid(1693, 3230, 0),
                listOf(CoordGrid(1693, 9633, 2)),
                LocAngle.West,
                stand = CoordGrid(1692, 3230, 0),
            )
            climb(
                "goblin_ladder_top",
                "Climb-down",
                CoordGrid(2954, 3497, 2),
                listOf(CoordGrid(2953, 3497, 0)),
                LocAngle.South,
                stand = CoordGrid(2953, 3497, 2),
            )
            // The bottom stairs' forced approach leaves only the east face open at this angle.
            climb(
                "moki_stairs",
                "Climb-up",
                CoordGrid(1284, 9496, 0),
                listOf(CoordGrid(1283, 9496, 1)),
                LocAngle.South,
                stand = CoordGrid(1287, 9496, 0),
            )
        }

    /**
     * The isolated pairs the ladder guess misses by a whole map area (the Lunar Isle mine's slanty
     * ladder, the mah3 cellar stairs) and the basement exits whose trapdoor is the partner (the
     * Champions' Guild, the vmq4 Janus house): each lands on its partner's approach tile.
     */
    @Test
    fun GameTestState.`isolated climb pairs land beside their partner`() =
        runGameTest(TransportFallback::class, LadderFallback::class) {
            climb("lunar_mine_slanty_ladder_down", "Climb-down", CoordGrid(2142, 3944, 0), listOf(CoordGrid(2330, 10352, 2)))
            climb("lunar_mine_slanty_ladder_up", "Climb-up", CoordGrid(2330, 10353, 2), listOf(CoordGrid(2141, 3944, 0)))
            // The cellar stairs (1x2, forced approach) at their map angle, climbed from the approach
            // tile the map gives each (the other's landing).
            climb(
                "mah3_cellar_stairs_down",
                "Climb-down",
                CoordGrid(2854, 3868, 0),
                listOf(CoordGrid(2810, 10267, 0)),
                LocAngle.South,
                stand = CoordGrid(2856, 3868, 0),
            )
            climb(
                "mah3_cellar_stairs",
                "Climb-up",
                CoordGrid(2811, 10267, 0),
                listOf(CoordGrid(2856, 3868, 0)),
                LocAngle.South,
                stand = CoordGrid(2810, 10267, 0),
            )
            // Both force the approach from the south (rev 243 loc dump: forceapproach=south).
            climb(
                "champions_ladderup",
                "Climb-up",
                CoordGrid(3190, 9758, 0),
                listOf(CoordGrid(3190, 3356, 0)),
                stand = CoordGrid(3190, 9757, 0),
            )
            climb(
                "vmq4_janus_basement_stairs",
                "Climb-up",
                CoordGrid(1641, 9492, 0),
                listOf(CoordGrid(1644, 3092, 0)),
                stand = CoordGrid(1641, 9491, 0),
            )
        }

    /**
     * Both climb blocks: every landing is walkable on the real map, and from every map-placed landing
     * the game's reach check reaches one of the partner locs, from a tile other than the partner's.
     */
    @Test
    fun GameTestState.`every hand-kept climb landing is walkable on the real map`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val registry = advanced.readOnly.locRegistry
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        // The climb rows of a block: after its header comment, up to the next bare "#" separator
        // (where another block, e.g. boats or passes, starts), with a climb option.
        fun rows(header: String) =
            text.substringAfter(header, "").substringBefore("\n#\n").lines().drop(1)
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size > 10 && it[1].startsWith("Climb") }
        val climbs = rows(CLIMB_BLOCK)
        val mapped = rows(MAP_BLOCK)
        check(climbs.size >= 9) { "only ${climbs.size} rows after '$CLIMB_BLOCK'" }
        check(mapped.size >= 50) { "only ${mapped.size} rows after '$MAP_BLOCK'" }
        fun dest(p: List<String>) = CoordGrid(p[5].toInt(), p[6].toInt(), p[7].toInt())
        fun open(d: CoordGrid) = real.isZoneAllocated(d.x, d.z, d.level) && real[d.x, d.z, d.level] and BLOCKING == 0
        fun reachesClimb(d: CoordGrid): Boolean =
            (-4..4).any { dx ->
                (-4..4).any { dz ->
                    val c = d.translate(dx, dz)
                    registry.findAll(ZoneKey.from(c)).any { loc ->
                        val type = cacheTypes.locs[loc.id]
                        loc.coords == c &&
                            loc.coords != d &&
                            loc.id in PARTNERS &&
                            type != null &&
                            reaches(real, d, BoundLocInfo(loc, type))
                    }
                }
            }
        val bad =
            (climbs + mapped).filter { !open(dest(it)) }.map { "${it[10]} -> ${it[5]},${it[6]},${it[7]} blocked" } +
                mapped.filter { open(dest(it)) && !reachesClimb(dest(it)) }.map {
                    "${it[10]} -> ${it[5]},${it[6]},${it[7]} reaches no partner loc"
                }
        check(bad.isEmpty()) { "Climb landings:\n" + bad.joinToString("\n") }
    }

    private fun reaches(map: CollisionFlagMap, from: CoordGrid, loc: BoundLocInfo): Boolean =
        ReachStrategy.reached(
            flags = map,
            level = from.level,
            srcX = from.x,
            srcZ = from.z,
            destX = loc.coords.x,
            destZ = loc.coords.z,
            destWidth = loc.width,
            destLength = loc.length,
            srcSize = 1,
            locAngle = loc.angleId,
            locShape = loc.shapeId,
            blockAccessFlags = loc.forceApproachFlags,
        )

    /**
     * Climbs [name]'s [op] at [at] (placed at [angle]) from [stand]; the player must land on one of
     * [expected] (the rows for a wide loc).
     */
    private fun GameTestScope.climb(
        name: String,
        op: String,
        at: CoordGrid,
        expected: List<CoordGrid>,
        angle: LocAngle = LocAngle.West,
        stand: CoordGrid = at.translateX(-1),
    ) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..5) { "$name has no '$op' op (ops=${type.op.toList()})" }
        allocZoneCollision(at)
        val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, angle)
        allocZoneCollision(stand)
        player.teleport(stand)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        var ticks = 0
        while (player.coords !in expected && ticks < 10) {
            advance(ticks = 1)
            ticks++
        }
        assertTrue(player.coords in expected) {
            "$name '$op' at $at: landed on ${player.coords}, want one of $expected"
        }
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
        const val CLIMB_BLOCK = "# Climbs the generated file misses"
        const val MAP_BLOCK = "# Climbs placed from the cache map"
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        /**
         * Cache ids of the partner locs the map-placed rows were placed from (the climb loc on the
         * other floor, or the trapdoor/manhole above a cellar ladder).
         */
        val PARTNERS =
            setOf(
                881, 4776, 4777, 6086, 6278, 11636, 15896, 15898, 15899, 15901, 16450, 16556, 31029, 31030,
                48042, 48043, 48047, 51556, 54525, 54526, 55047, 56476, 56607, 57357, 60731, 60732, 62152, 62153,
                // The isolated pairs and basement trapdoors (Champions' Guild 10558, vmq4 Janus 56512).
                10558, 14995, 14996, 50508, 50509, 56512,
            )
    }
}
