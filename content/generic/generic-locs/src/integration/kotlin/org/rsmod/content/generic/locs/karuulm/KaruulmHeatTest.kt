package org.rsmod.content.generic.locs.karuulm

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Karuulm Slayer Dungeon's heat (Wiki "Karuulm Slayer Dungeon"): 4 damage every tick beyond the entrance
 * chamber, the Hydra's chamber too, unless the player wears boots of stone, boots of brimstone or granite boots, or
 * claimed the Elite Kourend & Kebos Diary's reward. The entrance chamber and the world outside never burn.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KaruulmHeatTest {
    @Test
    fun GameTestState.`barefoot beyond the entrance chamber burns 4 a tick`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            val lost = hpLost(BEYOND_CHAMBER)
            check(lost in (TICKS - 2) * KaruulmHeat.DAMAGE..TICKS * KaruulmHeat.DAMAGE) { "lost $lost hp in $TICKS ticks" }
        }

    @Test
    fun GameTestState.`the Hydra's chamber burns too`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            val lost = hpLost(HYDRA_CHAMBER)
            check(lost in (TICKS - 2) * KaruulmHeat.DAMAGE..TICKS * KaruulmHeat.DAMAGE) { "lost $lost hp in $TICKS ticks" }
        }

    @Test
    fun GameTestState.`the middle and upper floors burn too`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            for (at in listOf(GREATER_DEMONS, SULPHUR_LIZARDS, DRAKES, FIRE_GIANTS, HELLHOUNDS)) {
                val lost = hpLost(at)
                check(lost in (TICKS - 2) * KaruulmHeat.DAMAGE..TICKS * KaruulmHeat.DAMAGE) { "$at: lost $lost hp" }
            }
        }

    @Test
    fun GameTestState.`leaving the dungeon stops it within a tick`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            check(hpLost(BEYOND_CHAMBER) > 0) { "no burn before leaving" }
            player.placeAt(LUMBRIDGE)
            advance(ticks = 1)
            val left = player.hitpoints
            advance(ticks = TICKS)
            val after = left - player.hitpoints
            check(after <= KaruulmHeat.DAMAGE) { "burnt $after after leaving" }
        }

    @Test
    fun GameTestState.`the cool chamber is exactly the tiles the landing reaches without the rocks`() =
        runAdvancedGameTest { advanced ->
            val map = advanced.readOnly.collision
            val routes = RouteFinding(map, searchMapSize = WIDE, ringBufferSize = WIDE * WIDE)
            fun reachedFrom(from: CoordGrid, to: CoordGrid): Boolean {
                if (to == from) return true
                val route =
                    routes.findRoute(
                        level = 0,
                        srcX = from.x,
                        srcZ = from.z,
                        destX = to.x,
                        destZ = to.z,
                        moveNear = false,
                        maxWaypoints = 400,
                    )
                val end = route.waypoints.lastOrNull()
                return route.success && !route.alternative && end != null && end.x == to.x && end.z == to.z
            }
            fun reached(to: CoordGrid): Boolean = reachedFrom(ELEVATOR_LANDING, to)
            val box = KaruulmHeat.ENTRANCE_CHAMBER
            val problems = ArrayList<String>()
            // Six open tiles in the box are walled in (CI 51279354025): the landing never reaches them. They are named
            // here, so any other unreached tile fails, and none of them may be reached from the rocks' far sides
            // either: a tile reached that way would stay cool where it should burn. A reached tile outside the box
            // fails too (it would burn inside the cool room).
            val closedOff = HashSet<CoordGrid>()
            for (x in box.minX - 1..box.maxX + 1) for (z in box.minZ - 1..box.maxZ + 1) {
                val tile = CoordGrid(x, z, 0)
                if (!walkable(map, tile)) continue
                val inside = box.contains(tile)
                val got = reached(tile)
                if (got && !inside) problems += "$tile: reached from the landing, outside the cool box"
                if (!got && inside) closedOff += tile
            }
            if (closedOff != WALLED_IN) problems += "walled-in tiles in the box: $closedOff, expected $WALLED_IN"
            for (pocket in WALLED_IN) for (from in listOf(BEYOND_CHAMBER, WEST_OF_CHAMBER, EAST_OF_CHAMBER)) {
                if (reachedFrom(from, pocket)) problems += "$pocket (cool) is reached from $from, past the rocks"
            }
            for (beyond in listOf(BEYOND_CHAMBER, WEST_OF_CHAMBER, EAST_OF_CHAMBER)) {
                if (reached(beyond)) problems += "$beyond, past the rocks, is reached on foot"
                if (!KaruulmHeat.inHeat(beyond)) problems += "$beyond, past the rocks, does not burn"
            }
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }

    @Test
    fun GameTestState.`each of the three boots stops it`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            for (boots in listOf("boots_of_stone", "boots_of_brimstone", "granite_boots")) {
                player.worn[Wearpos.Feet.slot] = InvObj(objTypes.values.first { it.internalName == boots }, 1)
                val lost = hpLost(BEYOND_CHAMBER)
                check(lost == 0) { "$boots: lost $lost hp" }
            }
        }

    @Test
    fun GameTestState.`other boots do not`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            player.worn[Wearpos.Feet.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_boots" }, 1)
            check(hpLost(BEYOND_CHAMBER) > 0) { "dragon boots kept the heat off" }
        }

    @Test
    fun GameTestState.`the elite Kourend reward claimed stops it`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            AchievementDiaries().setClaimed(player, DiaryRegion.Kourend, DiaryTier.Elite)
            val lost = hpLost(BEYOND_CHAMBER)
            check(lost == 0) { "elite claimed: lost $lost hp" }
        }

    @Test
    fun GameTestState.`the entrance chamber and the world outside never burn`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            for (at in listOf(ELEVATOR_LANDING, LUMBRIDGE)) {
                val lost = hpLost(at)
                check(lost == 0) { "$at: lost $lost hp" }
            }
        }

    /** Logs in at [at] with full hp and counts the hp lost over [TICKS] ticks. */
    private fun GameTestScope.hpLost(at: CoordGrid): Int {
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.placeAt(at)
        eventBus.publish(SessionStateEvent.Login(player))
        advance(ticks = TICKS)
        return 99 - player.hitpoints
    }

    private companion object {
        const val TICKS = 10

        /** The elevator's landing in the cool entrance chamber (KaruulmElevator.DUNGEON). */
        val ELEVATOR_LANDING = CoordGrid(1311, 10188, 0)

        /** North of the chamber's north stepover (HydraRouteTest ROCKS_NORTH). */
        val BEYOND_CHAMBER = CoordGrid(1311, 10216, 0)

        /** A tile in the Hydra's chamber, by his spawn. */
        val HYDRA_CHAMBER = CoordGrid(1364, 10265, 0)

        val LUMBRIDGE = CoordGrid(3222, 3218, 0)

        /** Past the chamber's west and east Rocks (agility.tsv's far sides). */
        val WEST_OF_CHAMBER = CoordGrid(1301, 10205, 0)
        val EAST_OF_CHAMBER = CoordGrid(1322, 10205, 0)

        /** Spawn tiles on the other two floors (world-spawn npcs_members.toml). */
        val GREATER_DEMONS = CoordGrid(1127, 10160, 0)
        val SULPHUR_LIZARDS = CoordGrid(1184, 10140, 0)
        val DRAKES = CoordGrid(1176, 10200, 0)
        val FIRE_GIANTS = CoordGrid(1130, 10261, 0)
        val HELLHOUNDS = CoordGrid(1198, 10262, 0)

        const val WIDE = 320

        /** The open tiles in the cool chamber's box that walls close off from the landing (the cache map). */
        val WALLED_IN =
            setOf(
                CoordGrid(1303, 10213, 0),
                CoordGrid(1305, 10194, 0),
                CoordGrid(1306, 10194, 0),
                CoordGrid(1308, 10189, 0),
                CoordGrid(1308, 10192, 0),
                CoordGrid(1315, 10190, 0),
            )
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0
}
