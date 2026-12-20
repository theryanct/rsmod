package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The rope bridge in the Hollows, the only way from the Swamp Boaty to Curpile Fyod, used as a client does it: the
 * Hollows' real ground and objects are loaded first, every click goes through the server's own handler from the tile
 * the player is standing on, and the ways on foot in between are looked up on the real map (rsmod-backlog#1308).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HollowsBridgeTest {
    @Test
    fun GameTestState.`from the boat over the mended bridge to curpile, his doors and back`() =
        inHollows { real ->
            forceState(InSearchOfTheMyreque.BOAT_FIXED)
            give("coins", 10)
            give("hammer")
            give("woodplank", 3)
            give("nails", 225)
            locOp("route_rowboat_mortton", "Board", near = BOAT_MORTTON, radius = 2)
            onFoot(real, "the boat to the south tree", SOUTH)
            server("SETUP: Curpile can't be reached without the bridge") { player ->
                check(!reaches(real, player.coords, BY_CURPILE)) { "SETUP: there is a way on foot" }
            }
            climbSouth(to = DECK[0])
            for (piece in 1..3) {
                relog() // Each piece is saved as it is mended, and the player is still on the bridge.
                expectNear(DECK[piece - 1], radius = 0)
                locOp("route_swampbridge_$piece", "Repair", near = DECK[piece], radius = 0, from = DECK[piece - 1])
                expectVarbit("bridgerung$piece", 1)
                expectLeft("woodplank", 3 - piece)
                expectLeft("nails", 225 - 75 * piece)
                expectState(if (piece == 3) MENDED else InSearchOfTheMyreque.IN_HOLLOWS)
                expectNear(if (piece == 3) NORTH else DECK[piece], radius = 0)
            }
            expectCarrying("hammer")
            onFoot(real, "the north tree to Curpile", BY_CURPILE)
            onFoot(real, "the north tree to the doors", *BY_DOORS)
            relog()
            expectState(MENDED)
            locOp("spooky_tree_base_forbridge", "Cross-bridge", near = NORTH_TREE, radius = 0, from = NORTH)
            expectNear(SOUTH, radius = 0)
            onFoot(real, "the south tree to the boat", HOLLOWS)
            locOp("spooky_tree_base_forbridge", "Cross-bridge", near = SOUTH_TREE, radius = 0, from = SOUTH)
            expectNear(NORTH, radius = 0)
        }

    /** A player past Curpile from before the bridge: it counts as mended, both ways, and nothing is written for them. */
    @Test
    fun GameTestState.`everyone from stage 52 on crosses both ways in one click`() =
        inHollows {
            for (stage in listOf(MENDED, InSearchOfTheMyreque.CURPILE, InSearchOfTheMyreque.EXIT, InSearchOfTheMyreque.COMPLETE)) {
                forceState(stage)
                climbSouth(to = NORTH)
                locOp("spooky_tree_base_forbridge", "Climb", near = NORTH_TREE, radius = 0, from = NORTH)
                expectNear(SOUTH, radius = 0)
                for (piece in 1..3) expectVarbit("bridgerung$piece", 0)
                expectState(stage)
            }
        }

    @Test
    fun GameTestState.`every tile of a bridge half mended has a way off, also after logging in`() =
        inHollows {
            forceState(InSearchOfTheMyreque.IN_HOLLOWS)
            setVarbit("bridgerung1", 1)
            setVarbit("bridgerung2", 1)
            standAt(DECK[2], teleport = true)
            relog()
            expectNear(DECK[2], radius = 0)
            locOp("route_swampbridge_1", "Cross", near = DECK[1], radius = 0, from = DECK[2])
            expectNear(DECK[1], radius = 0)
            locOp("swamp_bridge1", "Cross", near = DECK[0], radius = 0, from = DECK[1])
            expectNear(DECK[0], radius = 0)
            locOp("spooky_tree_base_forbridge", "Climb", near = SOUTH_TREE, radius = 0, from = DECK[0])
            expectNear(SOUTH, radius = 0)
            // And back up, over what is mended.
            climbSouth(to = DECK[0])
            locOp("route_swampbridge_1", "Cross", near = DECK[1], radius = 0, from = DECK[0])
            locOp("route_swampbridge_2", "Cross", near = DECK[2], radius = 0, from = DECK[1])
            expectNear(DECK[2], radius = 0)
            // Nobody can be north of a broken bridge; if someone is, the tree takes them out.
            locOp("spooky_tree_base_forbridge", "Climb", near = NORTH_TREE, radius = 0, from = NORTH)
            expectNear(SOUTH, radius = 0)
            expectState(InSearchOfTheMyreque.IN_HOLLOWS)
            // Logged out between the last repair and climbing down.
            forceState(MENDED)
            setVarbit("bridgerung3", 1)
            standAt(DECK[3], teleport = true)
            relog()
            locOp("spooky_tree_base_forbridge", "Cross-bridge", near = NORTH_TREE, radius = 0, from = DECK[3])
            expectNear(NORTH, radius = 0)
        }

    @Test
    fun GameTestState.`without a hammer, a plank or 75 steel nails nothing is taken or mended`() =
        inHollows {
            forceState(InSearchOfTheMyreque.IN_HOLLOWS)
            give("woodplank")
            give("nails", 75)
            climbSouth(to = DECK[0])
            refused(1, "You need a hammer to repair the bridge.", planks = 1, nails = 75)
            give("hammer")
            locOp("route_swampbridge_1", "Repair", near = DECK[1], radius = 0, from = DECK[0])
            expectVarbit("bridgerung1", 1)
            expectNear(DECK[1], radius = 0)
            give("woodplank")
            give("nails", 74)
            refused(2, NO_MATERIALS, planks = 1, nails = 74)
            give("nails", 76)
            locOp("route_swampbridge_2", "Repair", near = DECK[2], radius = 0, from = DECK[1])
            expectNear(DECK[2], radius = 0)
            refused(3, NO_MATERIALS, planks = 0, nails = 75)
        }

    @Test
    fun GameTestState.`before the boat is mended the tree stays on the ground`() =
        inHollows {
            for (stage in listOf(0, InSearchOfTheMyreque.STARTED, InSearchOfTheMyreque.CYREG)) {
                forceState(stage)
                climbSouth(to = SOUTH)
            }
        }

    private fun PlaythroughBuilder.climbSouth(to: CoordGrid) {
        locOp("spooky_tree_base_forbridge", "Climb", near = SOUTH_TREE, radius = 0, from = SOUTH)
        expectNear(to, radius = 0)
    }

    private fun PlaythroughBuilder.refused(piece: Int, message: String, planks: Int, nails: Int) {
        locOp("route_swampbridge_$piece", "Repair", near = DECK[piece], radius = 0, from = DECK[piece - 1])
        expectMessage(message)
        expectLeft("woodplank", planks)
        expectLeft("nails", nails)
        expectVarbit("bridgerung$piece", 0)
        expectNear(DECK[piece - 1], radius = 0)
        expectState(InSearchOfTheMyreque.IN_HOLLOWS)
    }

    private fun PlaythroughBuilder.expectLeft(obj: String, count: Int) {
        if (count == 0) expectNotCarrying(obj) else expectCarrying(obj, count)
    }

    private fun PlaythroughBuilder.onFoot(real: CollisionFlagMap, way: String, vararg to: CoordGrid) {
        server("on foot from $way") { player ->
            check(to.any { reaches(real, player.coords, it) }) { "no way on foot from ${player.coords} to any of ${to.toList()}" }
        }
    }

    private fun GameTestState.inHollows(steps: PlaythroughBuilder.(CollisionFlagMap) -> Unit) {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        runPlaythrough(playthrough(IN_SEARCH_OF_THE_MYREQUE, InSearchOfTheMyreque::class) { steps(real) }) { loadHollows(real, locs) }
    }

    private fun reaches(real: CollisionFlagMap, from: CoordGrid, to: CoordGrid): Boolean {
        if (from == to) return true
        val route = RouteFinding(real).findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false)
        return route.success && !route.alternative
    }

    /** Puts the real map's objects and ground into the test world, as the live server has them from boot. */
    private fun GameTestScope.loadHollows(real: CollisionFlagMap, locs: LocRegistry) {
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
        for (x in HOLLOWS_X step 8) for (z in HOLLOWS_Z step 8) {
            for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
        }
        // Last, so the ground is exactly the real one whatever placing the objects did to it.
        for (x in HOLLOWS_X) for (z in HOLLOWS_Z) {
            if (!real.isZoneAllocated(x, z, 0)) continue
            flags.allocateIfAbsent(x, z, 0)
            flags[x, z, 0] = real[x, z, 0]
        }
    }

    private companion object {
        val HOLLOWS_X = 3480..3527
        val HOLLOWS_Z = 3368..3455

        /** Quest Helper: "repairBridge", the stage with the bridge whole. */
        const val MENDED = 52

        const val NO_MATERIALS = "You need a plank and 75 steel nails to repair this part of the bridge."

        val BOAT_MORTTON = CoordGrid(3523, 3284, 0)
        val HOLLOWS = CoordGrid(3499, 3380, 0)

        /** The map's own objects: a tree at either end and the bridge between them. */
        val SOUTH_TREE = CoordGrid(3502, 3426, 0)
        val NORTH_TREE = CoordGrid(3502, 3431, 0)
        val DECK = (3427..3430).map { CoordGrid(3502, it, 0) }

        /** Shortest Path, "Cross-bridge Tree 5003". */
        val SOUTH = CoordGrid(3502, 3425, 0)
        val NORTH = CoordGrid(3502, 3432, 0)

        /**
         * A free tile beside Curpile Fyod's spawn; any tile of the ground south of the doors in the hill (3509-3510,3447),
         * since 3509,3446 itself has no route on the real map.
         */
        val BY_CURPILE = CoordGrid(3508, 3439, 0)
        val BY_DOORS = (3507..3512).flatMap { x -> (3444..3446).map { z -> CoordGrid(x, z, 0) } }.toTypedArray()
    }
}
