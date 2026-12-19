package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The walls in Legends' Quest's caves, used as a client does it: the caves' real ground and objects are loaded first,
 * then each click goes through the server's own handler from a tile beside the wall, and the player walks. The marked
 * wall kept players on their own side or put them in solid rock, and so did one jagged wall (rsmod-backlog#1303).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LegendsWallsTest {
    @Test
    fun GameTestState.`the marked wall lets the player in from every tile beside it`() =
        everyTile(MARKED_OUTSIDE, "lgancientwalldoor", "Use", listOf(MARKED_WALL_FACE), reach = OPAL_SIDE)

    @Test
    fun GameTestState.`the marked wall lets the player back out from every tile beside it`() =
        everyTile(MARKED_INSIDE, "lgancientwalldoor", "Use", listOf(MARKED_WALL_BACK), reach = OUTSIDE_CAVE)

    @Test
    fun GameTestState.`both jagged walls let the player further in from every tile beside them`() =
        everyTile(JAGGED_SOUTH_EAST, "crumbled_wall", "Jump-over", JAGGED_FACES, reach = OUTSIDE_CAVE)

    @Test
    fun GameTestState.`both jagged walls let the player back from every tile beside them`() =
        everyTile(JAGGED_NORTH_WEST, "crumbled_wall", "Jump-over", JAGGED_FACES, reach = STRENGTH_GATE_SIDE)

    /** The runes are used up only once, also if the player first stays; then all seven rocks, the book and the way back. */
    @Test
    fun GameTestState.`the runes open the wall for good, and the rocks, the book and the way back are on foot`() =
        inCaves { real ->
            forceState(LegendsQuest.PURE_WATER)
            setLevel("agility", 99)
            for (rune in listOf("soulrune", "mindrune", "earthrune")) give(rune)
            give("lawrune", 2)
            for (gem in GEMS.keys) give(gem)
            val start = OUTSIDE_LANDING // A useOnLoc's `from` is the tile the use itself fires from.
            for (rune in listOf("soulrune", "mindrune", "earthrune", "lawrune")) {
                useOnLoc(rune, "lgancientwalldoor", near = MARKED_WALL_FACE, radius = 0, expectDialogue = true, from = start)
            }
            useOnLoc(
                "lawrune",
                "lgancientwalldoor",
                near = MARKED_WALL_FACE,
                radius = 0,
                expectDialogue = true,
                options = listOf("No, I'll stay here."),
                from = start,
            )
            server("stayed outside") { player -> check(reaches(real, player.coords, OUTSIDE_CAVE)) { "at ${player.coords}" } }
            expectNotCarrying("lawrune")
            locOp("lgancientwalldoor", "Use", near = MARKED_WALL_FACE, radius = 0, expectDialogue = true, from = start)
            expectNear(INSIDE_LANDING, radius = 0)
            server("every carved rock can be walked up to") { player ->
                for ((gem, rock) in GEMS) {
                    val beside = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).map { (dx, dz) -> rock.translate(dx, dz) }
                    check(beside.any { reaches(real, player.coords, it) }) { "no way on foot from ${player.coords} to the $gem rock at $rock" }
                }
            }
            for ((gem, rock) in GEMS) {
                useOnLoc(gem, "lg_gemplacerock", near = rock, radius = 0, expectDialogue = true)
                expectNotCarrying(gem)
            }
            pickUp("book_of_binding", near = LegendsQuest.GEM_ROOM_MIDDLE, radius = 4, placeIfMissing = false)
            expectCarrying("book_of_binding")
            locOp("lgancientwalldoor", "Use", near = MARKED_WALL_BACK, radius = 0, expectDialogue = true, from = OPAL_SIDE)
            expectNear(OUTSIDE_LANDING, radius = 0)
            pinRandom(1)
            locOp("crumbled_wall", "Jump-over", near = JAGGED_FACES[0], radius = 0, from = OUTSIDE_LANDING)
            server("back by the strength gate") { player ->
                check(reaches(real, player.coords, STRENGTH_GATE_SIDE)) { "no way on foot from ${player.coords} to the strength gate" }
            }
        }

    /** A save from before the fix, inside the rock: in again on the side the player was going to. */
    @Test
    fun GameTestState.`a player saved inside the rock stands on free ground after logging in`() =
        inCaves { real ->
            forceState(LegendsQuest.PURE_WATER)
            setVarp("legends_progress", ALL_RUNES)
            val stuck = ArrayList<String>()
            for ((rock, goal) in ROCK_TILES) {
                standAt(rock, teleport = true)
                relogHere() // A plain relog counts the move as a loss.
                server("out of $rock") { player ->
                    if (!reaches(real, player.coords, goal)) stuck += "$rock: at ${player.coords}, no way on foot to $goal"
                }
            }
            server("all out") { check(stuck.isEmpty()) { stuck.joinToString("\n", "\n") } }
        }

    @Test
    fun GameTestState.`the login moves nobody else`() =
        inCaves {
            for (rock in ROCK_TILES.keys) {
                standAt(rock, teleport = true)
                relog()
                expectNear(rock, radius = 0)
            }
            forceState(LegendsQuest.PURE_WATER)
            for (tile in listOf(INSIDE_LANDING, OUTSIDE_LANDING, CoordGrid(2780, 9306, 0), CoordGrid(2789, 9297, 0))) {
                standAt(tile, teleport = true)
                relog()
                expectNear(tile, radius = 0)
            }
        }

    /** Uses [loc] at each of [faces] from each of [tiles]; afterwards the player must be able to walk to [reach]. */
    private fun GameTestState.everyTile(tiles: List<CoordGrid>, loc: String, op: String, faces: List<CoordGrid>, reach: CoordGrid) =
        inCaves { real ->
            forceState(LegendsQuest.PURE_WATER)
            setVarp("legends_progress", ALL_RUNES)
            setLevel("agility", 99)
            val wrong = ArrayList<String>()
            for (face in faces) for (tile in tiles) {
                server("SETUP: $tile is on the other side") {
                    check(!reaches(real, tile, reach)) { "SETUP: $reach can be reached from $tile without the wall" }
                }
                if (op == "Jump-over") pinRandom(1) // The jump's own roll: 1 always succeeds.
                locOp(loc, op, near = face, radius = 0, expectDialogue = op == "Use", from = tile)
                server("through $loc at $face from $tile") { player ->
                    val at = player.coords
                    if (!reaches(real, at, reach)) {
                        val rock = if (at in ROCK_TILES) ", inside the rock" else ""
                        wrong += "$loc at $face from $tile: ended at $at$rock, no way on foot to $reach"
                    }
                }
                clearPins()
            }
            server("every tile") { check(wrong.isEmpty()) { "${wrong.size} of ${faces.size * tiles.size} wrong:\n" + wrong.joinToString("\n") } }
        }

    private fun GameTestState.inCaves(steps: PlaythroughBuilder.(CollisionFlagMap) -> Unit) {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        runPlaythrough(playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class) { steps(real) }) { loadCaves(real, locs) }
    }

    private fun reaches(real: CollisionFlagMap, from: CoordGrid, to: CoordGrid): Boolean {
        if (from == to) return true
        val route = RouteFinding(real).findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false)
        return route.success && !route.alternative
    }

    /** Puts the real map's objects and ground into the test world, as the live server has them from boot. */
    private fun GameTestScope.loadCaves(real: CollisionFlagMap, locs: LocRegistry) {
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
        for (x in CAVES_X step 8) for (z in CAVES_Z step 8) {
            for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
        }
        // Last, so the ground is exactly the real one whatever placing the objects did to it.
        for (x in CAVES_X) for (z in CAVES_Z) {
            if (!real.isZoneAllocated(x, z, 0)) continue
            flags.allocateIfAbsent(x, z, 0)
            flags[x, z, 0] = real[x, z, 0]
        }
    }

    private companion object {
        val CAVES_X = 2752..2815
        val CAVES_Z = 9280..9343

        /** The marked wall is two objects: the face outside, and the back in the cavern with the carved rocks. */
        val MARKED_WALL_FACE = CoordGrid(2779, 9305, 0)
        val MARKED_WALL_BACK = CoordGrid(2776, 9303, 0)
        val JAGGED_FACES = listOf(CoordGrid(2789, 9295, 0), CoordGrid(2790, 9296, 0))

        /** Every free tile within two steps of each wall (from the game's map). */
        val MARKED_OUTSIDE = tiles(2779 to 9306, 2779 to 9307, 2780 to 9305, 2780 to 9306, 2780 to 9307, 2781 to 9305, 2781 to 9306, 2781 to 9307)
        val MARKED_INSIDE =
            tiles(
                2774 to 9301, 2774 to 9302, 2774 to 9303, 2774 to 9304, 2774 to 9305, 2775 to 9301, 2775 to 9302,
                2775 to 9303, 2775 to 9304, 2776 to 9301, 2776 to 9302, 2777 to 9301, 2777 to 9302, 2778 to 9301,
            )
        val JAGGED_NORTH_WEST = tiles(2787 to 9297, 2788 to 9296, 2788 to 9297, 2788 to 9298, 2789 to 9296, 2789 to 9297, 2789 to 9298)
        val JAGGED_SOUTH_EAST = tiles(2789 to 9294, 2790 to 9293, 2790 to 9294, 2790 to 9295, 2791 to 9293, 2791 to 9294, 2791 to 9295, 2792 to 9294)

        val INSIDE_LANDING = CoordGrid(2775, 9303, 0)
        val OUTSIDE_LANDING = CoordGrid(2780, 9305, 0)

        /** A tile in each part of the caves: the carved rocks, the cave between the walls, and the strength gate's. */
        val OPAL_SIDE = CoordGrid(2772, 9300, 0)
        val OUTSIDE_CAVE = CoordGrid(2783, 9306, 0)
        val STRENGTH_GATE_SIDE = CoordGrid(2810, 9313, 0)

        /** Where the walls put players inside the rock, and where each must be able to go after logging in. */
        val ROCK_TILES =
            mapOf(CoordGrid(2778, 9304, 0) to OPAL_SIDE, CoordGrid(2777, 9304, 0) to OUTSIDE_CAVE, CoordGrid(2791, 9297, 0) to OUTSIDE_CAVE)

        /** Quest Helper's carved rock for each gem. */
        val GEMS =
            linkedMapOf(
                "opal" to CoordGrid(2764, 9309, 0),
                "jade" to CoordGrid(2771, 9303, 0),
                "red_topaz" to CoordGrid(2772, 9295, 0),
                "sapphire" to CoordGrid(2781, 9291, 0),
                "emerald" to CoordGrid(2757, 9297, 0),
                "ruby" to CoordGrid(2767, 9289, 0),
                "diamond" to CoordGrid(2774, 9287, 0),
            )

        const val ALL_RUNES = 5 shl LegendsQuest.RUNES_SHIFT

        fun tiles(vararg at: Pair<Int, Int>): List<CoordGrid> = at.map { (x, z) -> CoordGrid(x, z, 0) }
    }
}
