package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.TEMPLE_DUNGEON
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.TEMPLE_TRAPDOOR_SIDE
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Temple of Marimbo Dungeon's way in and out (OSRS Wiki, Monkey Madness I: "Go down the
 * trapdoor", "travel back up the ladder"). No greegree is worn or carried: a human must get out
 * too.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleDungeonExitTest {
    @Test
    fun GameTestState.`a player without a greegree climbs down the trapdoor and back up the rope`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class) {
                standAt(TEMPLE_TRAPDOOR_SIDE, teleport = true)
                locOp("mm_temple_trapdoor", "Open|Climb-down", near = TRAPDOOR, radius = 1)
                expectNear(TEMPLE_DUNGEON, radius = 0, walkable = true)
                locOp("mm_climbing_rope_bottom_temple", "Climb", near = ROPE, radius = 1)
                expectNear(TEMPLE_TRAPDOOR_SIDE, radius = 0, walkable = true)
            }
        )

    /** On the booted server's map: the rope, the crack to the hot rocks and the flames are on foot. */
    @Test
    fun GameTestState.`the trapdoor's landing leads to the rope, the crack and the wall of flame`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            assertTrue(real.reaches(TEMPLE_DUNGEON, ROPE, LocShape.CentrepieceStraight.id)) { "no way to the rope" }
            assertTrue(real.reaches(TEMPLE_DUNGEON, CRACK, LocShape.WallStraight.id)) { "no way to the crack" }
            assertTrue(real.reaches(TEMPLE_DUNGEON, BY_THE_FLAMES)) { "no way to the wall of flame" }
            // Why the landing moved: from the old pin's nearest free tile there is no way to any of them.
            val old = real.nearestWalkable(OLD_PIN, 3)
            assertFalse(real.reaches(old, ROPE, LocShape.CentrepieceStraight.id)) { "$old reached the rope" }
            assertFalse(real.reaches(old, BY_THE_FLAMES)) { "$old reached the wall of flame" }
        }

    private fun CollisionFlagMap.reaches(from: CoordGrid, to: CoordGrid, shape: Int = -1): Boolean {
        val route =
            RouteFinding(this)
                .findRoute(
                    level = from.level,
                    srcX = from.x,
                    srcZ = from.z,
                    destX = to.x,
                    destZ = to.z,
                    locShape = shape,
                    moveNear = false,
                    maxWaypoints = 200,
                )
        return route.success && !route.alternative
    }

    private companion object {
        /** Cache map. */
        val TRAPDOOR = CoordGrid(2807, 2785, 0)
        val ROPE = CoordGrid(2808, 9201, 0)
        val CRACK = CoordGrid(2805, 9199, 0)
        val BY_THE_FLAMES = CoordGrid(2808, 9191, 0)

        val OLD_PIN = CoordGrid(2807, 9185, 0)
    }
}
