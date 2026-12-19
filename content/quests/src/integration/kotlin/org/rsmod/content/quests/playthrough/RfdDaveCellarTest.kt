package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Doris's trapdoor and the cellar below it (rsmod-backlog#1310): the way down landed behind the cellar wall, in a closed
 * pocket of nine tiles. These tests use the real trapdoor and stairs and then route, on the real map, from where the
 * player landed. RfdEvilDavePlaythroughTest places the player beside Dave, so it can't see a bad landing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdDaveCellarTest {
    @Test
    fun GameTestState.`the trapdoor leads to evil dave and the stairs, and the stairs back up to the house`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdDave.DAVE_INSPECTED)
                locOp("100_dave_celler_trapdoor_closed", "Open", near = TRAPDOOR, radius = 0, expectDialogue = false)
                locOp("100_dave_celler_trapdoor_open", "Go-down", near = TRAPDOOR, radius = 0, expectDialogue = false)
                cellar(real)
                locOp("100_dave_celler_stairs", "Climb", near = STAIRS, radius = 0, expectDialogue = false)
                walksTo(real, CoordGrid(3079, 3493, 0), "Doris's house")
            }
        )
    }

    /** The way round the old landing: down the trapdoor, then a teleport to 3077,9893,0. It must work before and after the fix. */
    @Test
    fun GameTestState.`a teleport to the foot of the stairs after the trapdoor leads to evil dave and back up`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdDave.DAVE_INSPECTED)
                locOp("100_dave_celler_trapdoor_closed", "Open", near = TRAPDOOR, radius = 0, expectDialogue = false)
                locOp("100_dave_celler_trapdoor_open", "Go-down", near = TRAPDOOR, radius = 0, expectDialogue = false)
                standAt(FOOT_OF_STAIRS, teleport = true)
                cellar(real)
                locOp("100_dave_celler_stairs", "Climb", near = STAIRS, radius = 0, expectDialogue = false)
                walksTo(real, CoordGrid(3079, 3493, 0), "Doris's house")
            }
        )
    }

    /** Saves from before the landing moved. */
    @Test
    fun GameTestState.`a player who logs in behind the cellar wall can go on`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdDave.DAVE_INSPECTED)
                val old = "a save from when the trapdoor landed behind the wall"
                expectLoginRelocation(3074..3077, 9891..9892, FOOT_OF_STAIRS, old, level = 0)
                expectLoginRelocation(3074..3075, 9893..9893, FOOT_OF_STAIRS, old, level = 0)
                for (at in listOf(CoordGrid(3077, 9892, 0), CoordGrid(3074, 9891, 0), CoordGrid(3074, 9893, 0))) {
                    standAt(at, teleport = true)
                    relog()
                    cellar(real)
                }
                // A login in the cellar itself stays where it was.
                val beside = CoordGrid(3078, 9893, 0)
                standAt(beside, teleport = true)
                relog()
                server("still in the cellar") { check(it.coords == beside) { "at ${it.coords}, not $beside" } }
            }
        )
    }

    private fun PlaythroughBuilder.cellar(real: CollisionFlagMap) {
        walksTo(real, CoordGrid(3080, 9890, 0), "Evil Dave")
        walksTo(real, FOOT_OF_STAIRS, "the stairs up")
    }

    /** The player can walk, from where they stand, exactly onto [to]. */
    private fun PlaythroughBuilder.walksTo(real: CollisionFlagMap, to: CoordGrid, what: String) {
        server("walks on to $what") { player ->
            val at = player.coords
            check(at.level == to.level) { "landed on $at: $what is on level ${to.level}" }
            val route =
                RouteFinding(real).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
            check(route.success && !route.alternative) { "landed on $at: no way on foot to $what ($to)" }
        }
    }

    private companion object {
        val TRAPDOOR = CoordGrid(3077, 3493, 0)
        val STAIRS = CoordGrid(3076, 9893, 0)
        val FOOT_OF_STAIRS = CoordGrid(3077, 9893, 0)
    }
}
