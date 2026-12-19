package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.awowogei.HotRocks
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The cave with the long hot rock (Recipe for Disaster: Freeing King Awowogei): in and out by the
 * cracks, and the hot coals, which only a zombie monkey crosses unhurt. Nobody may be shut in: a player
 * who takes the greegree off by the rock still gets back.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HotRocksTest {
    @Test
    fun GameTestState.`the cracks lead in and back out`() =
        cave {
            expectNear(HotRocks.CAVE_SIDE, radius = 0, walkable = true)
            locOp("100_ilm_cavewall_crack", "Enter", near = CAVE_CRACK, radius = 1, expectDialogue = true)
            expectHeard("You squeeze through the gap.")
            expectNear(HotRocks.TEMPLE_SIDE, radius = 0, walkable = true)
        }

    @Test
    fun GameTestState.`a zombie monkey is carried over the coals both ways, unhurt`() =
        cave {
            give(ZOMBIE)
            heldOp(ZOMBIE, "Hold")
            stepTo(EAST)
            stepTo(EAST_EDGE)
            idle(4)
            expectNear(WEST_EDGE, radius = 0, walkable = true)
            stepTo(WEST)
            stepTo(WEST_EDGE)
            idle(4)
            expectNear(EAST_EDGE, radius = 0, walkable = true)
            server("not burnt") { check(it.hitpoints == HP) { "hitpoints ${it.hitpoints}" } }
        }

    @Test
    fun GameTestState.`a human is burnt again and again and gets no further`() =
        cave {
            stepTo(EAST)
            stepTo(EAST_EDGE)
            expectMessage("The hot rocks burn your feet.")
            idle(2)
            var first = HP
            server("burnt once") {
                first = it.hitpoints
                check(first < HP) { "not hurt" }
            }
            idle(6)
            server("and again") { check(it.hitpoints < first) { "hurt only once: ${it.hitpoints}" } }
            expectNear(EAST_EDGE, radius = 0)
            stepTo(EAST)
            idle(2)
            server("safe off the coals") { first = it.hitpoints }
            idle(6)
            server("still safe") { check(it.hitpoints >= first) { "burnt off the coals" } }
        }

    @Test
    fun GameTestState.`a player stopped on the coals crosses as soon as they hold the greegree`() =
        cave {
            give(ZOMBIE)
            stepTo(EAST)
            stepTo(EAST_EDGE)
            idle(4)
            expectNear(EAST_EDGE, radius = 0)
            heldOp(ZOMBIE, "Hold")
            idle(4)
            expectNear(WEST_EDGE, radius = 0, walkable = true)
            idle(4)
            expectNear(WEST_EDGE, radius = 0)
        }

    @Test
    fun GameTestState.`a human by the rock gets back east, burnt`() =
        cave {
            stepTo(WEST)
            stepTo(WEST_EDGE)
            expectMessage("The hot rocks burn your feet.")
            idle(4)
            expectNear(EAST_EDGE, radius = 0, walkable = true)
            server("burnt") { check(it.hitpoints < HP) { "not hurt" } }
        }

    /** Logging in is what starts the coals here: set down between the invisible walls, nothing runs yet. */
    @Test
    fun GameTestState.`a player who logs in between the walls is moved out east`() =
        coals {
            expectLoginRelocation(MIDDLE.x..MIDDLE.x, MIDDLE.z..MIDDLE.z, EAST_EDGE, "shut in between the invisible walls")
            standAt(MIDDLE, teleport = true)
            idle(4)
            expectNear(MIDDLE, radius = 0)
            relog()
            idle(4)
            expectNear(EAST_EDGE, radius = 0, walkable = true)
        }

    /** Pure rule: only a step onto an edge from its own side crosses, so nobody bounces. */
    @Test
    fun `being set down on the far edge does not send the player back`() {
        assertEquals(WEST_EDGE, HotRocks.crossing(EAST, EAST_EDGE, zombie = true))
        assertNull(HotRocks.crossing(WEST_EDGE, WEST_EDGE, zombie = true))
        assertEquals(EAST_EDGE, HotRocks.crossing(WEST, WEST_EDGE, zombie = true))
        assertNull(HotRocks.crossing(EAST_EDGE, EAST_EDGE, zombie = true))
        assertNull(HotRocks.crossing(EAST, EAST_EDGE, zombie = false))
        assertNull(HotRocks.crossing(null, EAST_EDGE, zombie = true))
        assertEquals(WEST_EDGE, HotRocks.crossing(EAST_EDGE, EAST_EDGE, zombie = true, turned = true))
        assertNull(HotRocks.crossing(WEST_EDGE, WEST_EDGE, zombie = true, turned = true))
        assertEquals(EAST_EDGE, HotRocks.crossing(null, MIDDLE, zombie = false))
    }

    /** On the booted server's map: every place the script sets a player down leads on, on foot. */
    @Test
    fun GameTestState.`every landing of the subquest leads on, and the coals are closed to walking`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val wall = LocShape.WallStraight.id
            val landing = MonkeyMadnessI.TEMPLE_DUNGEON
            assertTrue(real.reaches(landing, TEMPLE_CRACK, wall)) { "trapdoor to crack" }
            assertTrue(real.reaches(HotRocks.TEMPLE_SIDE, landing)) { "crack back to the rope's foot" }
            assertTrue(real.reaches(HotRocks.CAVE_SIDE, CAVE_CRACK, wall)) { "crack back out" }
            assertTrue(real.reaches(HotRocks.CAVE_SIDE, EAST_EDGE)) { "onto the coals from the east" }
            assertTrue(real.reaches(WEST_EDGE, ROCK_SIDE)) { "over the coals to the rock" }
            assertTrue(real.reaches(ROCK_SIDE, WEST_EDGE)) { "from the rock to the coals" }
            assertFalse(real.reaches(EAST_EDGE, WEST_EDGE)) { "the coals can be walked over" }
            assertTrue(real.reaches(RfdAwowogei.NUT_CAVE, BUSH_SIDE)) { "nut cave to the bush" }
            assertTrue(real.reaches(RfdAwowogei.NUT_CAVE_MOUTH, HOLE_SIDE)) { "back to the hole" }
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

    /** In through the temple's crack, at [HP] hitpoints. */
    private fun GameTestState.cave(steps: PlaythroughBuilder.() -> Unit) =
        coals {
            standAt(HotRocks.TEMPLE_SIDE, teleport = true)
            locOp("100_ilm_zombie_cave_crack", "Enter", near = TEMPLE_CRACK, radius = 1, expectDialogue = true)
            steps()
        }

    private fun GameTestState.coals(steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_AWOWOGEI,
                RfdAwowogei::class,
                HotRocks::class,
                RecipeForDisaster::class,
                MonkeyMadnessI::class,
                PlayerHitScript::class,
            ) {
                setLevel("hitpoints", HP)
                preloadZone(MIDDLE, radius = 12)
                steps()
            }
        )

    /** Sets the tile as a step would leave it; the coals' timer sees it on that tick. */
    private fun PlaythroughBuilder.stepTo(to: CoordGrid) = server("step onto $to") { it.coords = to }

    private companion object {
        const val ZOMBIE = "mm_monkey_greegree_for_large_zombie_monkey"
        const val HP = 80

        val TEMPLE_CRACK = CoordGrid(2805, 9199, 0)
        val CAVE_CRACK = CoordGrid(3069, 5485, 0)
        /** The first tile east of the coals: bare floor (cache map). */
        val EAST = CoordGrid(HotRocks.EAST_EDGE + 1, 5485, 0)
        val EAST_EDGE = CoordGrid(HotRocks.EAST_EDGE, 5485, 0)
        val MIDDLE = CoordGrid(HotRocks.WEST_EDGE + 1, 5485, 0)
        val WEST_EDGE = CoordGrid(HotRocks.WEST_EDGE, 5485, 0)
        val WEST = CoordGrid(3060, 5485, 0)
        val ROCK_SIDE = CoordGrid(3057, 5485, 0)
        val BUSH_SIDE = CoordGrid(3022, 5457, 0)
        val HOLE_SIDE = CoordGrid(2758, 2730, 0)
    }
}
