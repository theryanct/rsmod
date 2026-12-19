package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The murderer's hideout on the real map: the trapdoor landed behind the corridor's wall, in a closed strip, with the door
 * to the blood out of reach. Every step here is checked on foot first, and the door is the real one, opened by the general
 * door code as on the live server. The quest's playthrough places the player beside the blood, so it can't see a bad landing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WritingsOnTheWallHideoutTest {
    private lateinit var flags: CollisionFlagMap

    @Test
    fun GameTestState.`the trapdoor leads to the blood and the quest can be finished`() = hideout {
        down()
        toTheBlood()
    }

    @Test
    fun GameTestState.`the ladder up can be reached from the landing`() = hideout {
        down()
        climbUp()
    }

    /** The way round the old landing: a teleport into the corridor. It must work before and after the fix. */
    @Test
    fun GameTestState.`from the corridor the quest can be finished`() = hideout {
        down()
        standAt(CORRIDOR, teleport = true)
        toTheBlood()
    }

    /** Saves from before the landing moved: every corner of the closed strip. */
    @Test
    fun GameTestState.`a player who logs in behind the corridor's wall can go on`() = hideout {
        forceState(WritingsOnTheWall.IN_LAIR)
        val old = "a save from when the trapdoor landed behind the corridor's wall"
        expectLoginRelocation(1622..1622, 9931..9936, CORRIDOR, old, level = 0)
        expectLoginRelocation(1623..1623, 9931..9931, CORRIDOR, old, level = 0)
        expectLoginRelocation(1624..1624, 9931..9936, CORRIDOR, old, level = 0)
        for ((x, z) in listOf(1624 to 9933, 1624 to 9936, 1622 to 9936, 1623 to 9931)) {
            standAt(CoordGrid(x, z, 0), teleport = true)
            relog()
            walksTo(DOOR)
        }
        // A login in the corridor itself stays where it was.
        standAt(DOOR, teleport = true)
        relog()
        server("still at the door") { check(it.coords == DOOR) { "at ${it.coords}, not $DOOR" } }
        toTheBlood()
    }

    private fun PlaythroughBuilder.down() {
        forceState(WritingsOnTheWall.LAIR)
        locOp("wotw_hideout_trapdoor_bush", "Inspect", near = PLANT, radius = 0, options = listOf("Go down it."), expectDialogue = true)
        expectState(WritingsOnTheWall.IN_LAIR)
    }

    private fun PlaythroughBuilder.toTheBlood() {
        walksTo(DOOR)
        locOp("fai_varrock_shanty_door", "Open", near = DOOR, radius = 0, from = DOOR)
        walksTo(BLOOD)
        locOp("wotw_blood_hideout_inspect", "Inspect", near = BLOOD, radius = 0, from = BLOOD, expectDialogue = true)
        expectComplete()
    }

    private fun PlaythroughBuilder.climbUp() {
        walksTo(CORRIDOR)
        locOp("wotw_hideout_ladder", "Climb-up", near = LADDER, radius = 0, from = CORRIDOR)
        expectNear(ISLAND, radius = 0)
    }

    /** The player can walk, from where they stand, exactly onto [to]: on the real ground, with doors as they are now. */
    private fun PlaythroughBuilder.walksTo(to: CoordGrid) {
        server("can walk to $to") { player ->
            val at = player.coords
            check(at.level == to.level) { "at $at, not on the level of $to" }
            if (at != to) {
                val route =
                    RouteFinding(flags).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
                check(route.success && !route.alternative) { "no way on foot from $at to $to" }
            }
        }
    }

    /** [steps] in a world with the real ground and objects of the hideout, and the live server's door code. */
    @Suppress("UNCHECKED_CAST")
    private fun GameTestState.hideout(steps: PlaythroughBuilder.() -> Unit) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects" }
        val doors = (Class.forName("org.rsmod.content.generic.locs.doors.DoorFallback") as Class<out PluginScript>).kotlin as KClass<out PluginScript>
        runPlaythrough(playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class, doors) { steps() }) {
            for (x in X step 8) for (z in Z step 8) {
                for (loc in mapLocs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) {
                    placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
                }
            }
            // Last, so the ground is exactly the real one whatever placing the objects did to it.
            flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
            for (x in X) for (z in Z) {
                if (!ground.isZoneAllocated(x, z, 0)) continue
                flags.allocateIfAbsent(x, z, 0)
                flags[x, z, 0] = ground[x, z, 0]
            }
        }
    }

    private companion object {
        val PLANT = CoordGrid(1615, 3582, 0)
        val ISLAND = CoordGrid(1616, 3583, 0)
        val LADDER = CoordGrid(1623, 9932, 0)
        val CORRIDOR = CoordGrid(1623, 9933, 0)
        val DOOR = CoordGrid(1623, 9936, 0)
        val BLOOD = CoordGrid(1625, 9942, 0)
        val X = 1608..1639
        val Z = 9920..9951
    }
}
