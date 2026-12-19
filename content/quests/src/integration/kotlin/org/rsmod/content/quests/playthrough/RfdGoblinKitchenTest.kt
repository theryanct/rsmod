package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The ladder in Goblin Village down to Mudknuckles' kitchen (rsmod-backlog#1086): it led to 2959,9905, outside the kitchen
 * on tiles without a floor. These tests use the real ladders and then route, on the real map, from where the player landed.
 * RfdGoblinGeneralsPlaythroughTest places the player beside the cook, so it can't see a bad landing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdGoblinKitchenTest {
    @Test
    fun GameTestState.`the village ladder leads to the goblin cook and back up`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdGoblins.GOB_INSPECTED)
                down()
                walksTo(real, KITCHEN, "the goblin cook")
                locOp("100_goblin_ladder_up", "Climb-up", near = KITCHEN_LADDER, radius = 0)
                walksTo(real, HUT, "the village ladder")
            }
        )
    }

    @Test
    fun GameTestState.`after the explosion the village ladder leads to the burnt kitchen and back up`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdGoblins.GOB_EXPLODED)
                down()
                walksTo(real, BURNT_KITCHEN, "the burnt goblin cook")
                locOp("100_goblin_ladder_up_charred", "Climb-up", near = BURNT_LADDER, radius = 0)
                walksTo(real, HUT, "the village ladder")
            }
        )
    }

    /** The way round the old landing: down the ladder, then a teleport to 2981,9908,0. Before the fix only the climb back up failed here. */
    @Test
    fun GameTestState.`a teleport to the goblin cook after the ladder is enough for all his steps`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdGoblins.GOB_INSPECTED)
                down()
                standAt(KITCHEN, teleport = true)
                talk("goblin_cook", at = COOK, options = listOf("I need your help...", "What do you need? Maybe I can get it for you."))
                expectState(RfdGoblins.GOB_CHARCOAL)
                give("charcoal")
                talk("goblin_cook", at = COOK, options = listOf("I've got the charcoal you were after."))
                expectState(RfdGoblins.GOB_EXPLODED)
                standAt(KITCHEN, teleport = true)
                talk("goblin_cook", at = COOK, options = listOf("I need your help..."))
                expectState(RfdGoblins.GOB_TOLD)
                for (dish in listOf("100goblin_dyed_oranges", "100goblin_spicey_maggots", "100goblin_soggy_bread")) give(dish)
                talk("goblin_cook", at = COOK, options = listOf("I've got the ingredients we need..."))
                expectState(RfdGoblins.GOB_SLOP)
                expectCarrying("100goblin_compromise_mush")
                walksTo(real, FOOT_OF_LADDER, "the ladder up")
                locOp("100_goblin_ladder_up", "Climb-up", near = KITCHEN_LADDER, radius = 0)
                server("above ground") { check(it.coords.z < 6400) { "still at ${it.coords}" } }
            }
        )
    }

    /** Saves from before the ladder led to the kitchen. */
    @Test
    fun GameTestState.`a player who logs in outside the kitchen walls can go on`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdGoblins.GOB_INSPECTED)
                val old = "a save from when the village ladder led outside the kitchen"
                expectLoginRelocation(2944..3007, 9856..9919, HUT, old, level = 0)
                // The landing itself, open ground, and three tiles right beside the kitchens' walls.
                for ((x, z) in listOf(2959 to 9905, 2970 to 9890, 2976 to 9914, 2988 to 9912, 2988 to 9872)) {
                    val at = CoordGrid(x, z, 0)
                    standAt(at, teleport = true)
                    relog()
                    walksTo(real, HUT, "the village ladder")
                }
            }
        )
    }

    /** Logging out inside either kitchen changes nothing. */
    @Test
    fun GameTestState.`a player who logs in inside a kitchen stays there`() =
        runPlaythrough(
            playthrough(RFD_GOBLINS, RfdGoblins::class, RecipeForDisaster::class) {
                for (at in listOf(KITCHEN, FOOT_OF_LADDER, EAST_END, BURNT_KITCHEN)) {
                    standAt(at, teleport = true)
                    relog()
                    server("still in the kitchen") { check(it.coords == at) { "at ${it.coords}, not $at" } }
                }
            }
        )

    /**
     * With the general ladder code loaded, as on the live server, on the real tiles and objects: alone it leads outside the
     * kitchen (its partner is 21 tiles from where it looks, it looks 20 tiles round); beside the quest's own ladders it isn't used.
     */
    @Test
    fun GameTestState.`the general ladder code leads outside the kitchen and the quest's own ladder to its foot`() {
        assertEquals(CoordGrid(2959, 9905, 0), climbOnRealMap(LadderFallback::class), "the general code alone")
        val own = climbOnRealMap(LadderFallback::class, RfdGoblins::class, RecipeForDisaster::class)
        assertEquals(FOOT_OF_LADDER, own, "with the quest's own ladders")
    }

    /** Climbs down the village ladder with only [scripts] loaded; where the player stands after. */
    private fun GameTestState.climbOnRealMap(vararg scripts: KClass<out PluginScript>): CoordGrid {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        var end = HUT
        runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
            for ((xs, zs) in listOf(2944..2975 to 3488..3519, 2928..3007 to 9872..9935)) {
                for (x in xs step 8) for (z in zs step 8) copyZone(real, mapLocs, deps.collision, CoordGrid(x, z, 0))
            }
            val ladder = findLocs(VILLAGE_LADDER).single { it.coords == VILLAGE_LADDER && it.id == PlaythroughNames.loc("100_goblin_ladder_down") }
            player.teleport(HUT)
            advance()
            player.opLoc1(BoundLocInfo(ladder, locTypes[ladder]))
            advance(ticks = 6)
            end = player.coords
        }
        return end
    }

    /** The real tiles and objects of the zone at [base]. */
    private fun GameTestScope.copyZone(real: CollisionFlagMap, mapLocs: LocRegistry, to: CollisionFlagMap, base: CoordGrid) {
        if (!real.isZoneAllocated(base.x, base.z, base.level)) return
        to.allocateIfAbsent(base.x, base.z, base.level)
        for (loc in mapLocs.findAll(ZoneKey.from(base))) {
            val type = locTypes.types[loc.id] ?: continue
            placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
        for (x in base.x until base.x + 8) for (z in base.z until base.z + 8) to[x, z, base.level] = real[x, z, base.level]
    }

    private fun PlaythroughBuilder.down() {
        standAt(HUT, teleport = true)
        locOp("100_goblin_ladder_down", "Climb-down", near = VILLAGE_LADDER, radius = 0)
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
        val VILLAGE_LADDER = CoordGrid(2960, 3507, 0)
        /** The one tile the village ladder is used from, inside the hut. */
        val HUT = CoordGrid(2960, 3506, 0)
        val KITCHEN_LADDER = CoordGrid(2981, 9916, 0)
        val FOOT_OF_LADDER = CoordGrid(2981, 9915, 0)
        val KITCHEN = CoordGrid(2981, 9908, 0)
        val EAST_END = CoordGrid(2989, 9909, 0)
        val COOK = coords("0_46_154_38_53")
        val BURNT_LADDER = CoordGrid(2981, 9876, 0)
        val BURNT_KITCHEN = CoordGrid(2981, 9870, 0)
    }
}
