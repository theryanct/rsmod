package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The prison cell in Port Piscarilius on the real map (rsmod-backlog#1309): its loose plank is in a wall one tile beyond the
 * cell's floor, so a click on it from inside was answered with "I can't reach that!". Every click here is on the real wall,
 * from a tile the player can stand on, in both directions.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WritingsOnTheWallCellTest {
    @Test
    fun GameTestState.`out of the cell, back in for the blood and out again`() = cell {
        forceState(WritingsOnTheWall.ESCAPE_PLAN)
        standAt(CELL, teleport = true)
        removePlank(from = CELL)
        expectState(WritingsOnTheWall.ESCAPED)
        at(OUTSIDE)
        // Jensen's house, not under test here.
        for (clue in CLUES) setVarbit(clue, 1)
        forceState(WritingsOnTheWall.CELL_BLOOD)
        climb(from = OUTSIDE)
        at(CELL)
        locOp("wotw_blood_piscarilius_inspect", "Inspect", near = BLOOD, radius = 1, from = CELL)
        expectState(WritingsOnTheWall.TO_SHAYZIEN)
        climb(from = CELL)
        at(OUTSIDE)
    }

    @Test
    fun GameTestState.`the plank can be removed from the far corner of the cell`() = cell {
        forceState(WritingsOnTheWall.ESCAPE_PLAN)
        standAt(CORNER, teleport = true)
        removePlank(from = CORNER)
        expectState(WritingsOnTheWall.ESCAPED)
        at(OUTSIDE)
    }

    /** A save from inside the cell: the plank is out, the climb wasn't made. */
    @Test
    fun GameTestState.`a player who logs in in the cell after removing the plank can climb out`() = cell {
        forceState(WritingsOnTheWall.ESCAPED)
        setVarbit("wotw_plank_removed", 1)
        standAt(CELL, teleport = true)
        relog()
        climb(from = CELL)
        at(OUTSIDE)
    }

    private fun PlaythroughBuilder.removePlank(from: CoordGrid) =
        locOp(
            "wotw_piscarilius_cell_wall_blocked",
            "Remove-plank",
            near = WALL,
            radius = 0,
            from = from,
            options = listOf("Climb through the gap."),
            expectDialogue = true,
            resumeOp = "Climb-over",
        )

    private fun PlaythroughBuilder.climb(from: CoordGrid) =
        locOp("wotw_piscarilius_cell_wall_unblocked", "Climb-over", near = WALL, radius = 0, from = from, expectDialogue = true)

    private fun PlaythroughBuilder.at(tile: CoordGrid) = server("stands at $tile") { check(it.coords == tile) { "at ${it.coords}, not $tile" } }

    /** [steps] in a world with the real ground and objects around the cell. */
    private fun GameTestState.cell(steps: PlaythroughBuilder.() -> Unit) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects" }
        runPlaythrough(playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) { steps() }) {
            for (x in X step 8) for (z in Z step 8) {
                for (loc in mapLocs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) {
                    placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
                }
            }
            // Last, so the ground is exactly the real one whatever placing the objects did to it.
            val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
            for (x in X) for (z in Z) {
                if (!ground.isZoneAllocated(x, z, 0)) continue
                flags.allocateIfAbsent(x, z, 0)
                flags[x, z, 0] = ground[x, z, 0]
            }
        }
    }

    private companion object {
        val CELL = CoordGrid(1787, 3781, 0)
        val CORNER = CoordGrid(1785, 3779, 0)
        val OUTSIDE = CoordGrid(1787, 3783, 0)
        val WALL = CoordGrid(1787, 3782, 0)
        val BLOOD = CoordGrid(1788, 3780, 0)
        val X = 1776..1807
        val Z = 3768..3799
        val CLUES =
            listOf(
                "wotw_piscarilius_head",
                "wotw_piscarilius_feet",
                "wotw_piscarilius_blood",
                "wotw_piscarilius_torso",
                "wotw_piscarilius_dagger",
                "wotw_piscarilius_wardrobe",
                "wotw_piscarilius_bed",
            )
    }
}
