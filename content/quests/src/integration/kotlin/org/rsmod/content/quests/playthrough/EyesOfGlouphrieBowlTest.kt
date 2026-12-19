package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Brimstail's singing bowl on the real map (rsmod-backlog#1305): it stands on an island in a rift, and there is no way
 * over during the quest. Every "Inspect" here is a click on the real bowl from where the player stands; the quest's own
 * playthrough puts the player beside the bowl, so it can't see that nobody gets there.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EyesOfGlouphrieBowlTest {
    @Test
    fun GameTestState.`the bowl can be inspected from brimstail's side of the rift, and the quest goes on`() =
        bowl(from = BRIMSTAIL) {
            locOp("eyeglo_gnome_machine_02_multiloc", "Unlock", near = MACHINE, radius = 1)
            expectState(EyesOfGlouphrie.LOOKED)
        }

    @Test fun GameTestState.`the bowl can be inspected from the west side`() = bowl(from = WEST) {}

    @Test fun GameTestState.`the bowl can be inspected from the north side`() = bowl(from = NORTH) {}

    private fun GameTestState.bowl(from: CoordGrid, then: PlaythroughBuilder.() -> Unit) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val mapLocs = checkNotNull(realMapLocs()) { "no real objects" }
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(EYES_OF_GLOUPHRIE, EyesOfGlouphrie::class) {
                forceState(EyesOfGlouphrie.STARTED)
                standAt(from, teleport = true)
                server("click Inspect on the real bowl from $from") { player ->
                    val id = PlaythroughNames.loc("eyeglo_singing_bowl")
                    val found = mapLocs.findAll(ZoneKey.from(BOWL)).toList().firstOrNull { it.id == id && it.coords == BOWL }
                    val bowl = checkNotNull(found) { "SETUP: no real bowl at $BOWL" }
                    with(scope) { player.opLoc1(BoundLocInfo(bowl, locTypes[bowl])) }
                }
                idle(TICKS)
                expectVarbit("eyeglo_bowl_seen", 1)
                server("still on the cave's side of the rift") {
                    check(it.coords.x !in ISLAND_X || it.coords.z !in ISLAND_Z) { "at ${it.coords}" }
                }
                then()
            }
        ) {
            scope = this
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
        val BOWL = CoordGrid(2388, 9813, 0)
        val BRIMSTAIL = CoordGrid(2409, 9816, 0)
        val WEST = CoordGrid(2383, 9814, 0)
        val NORTH = CoordGrid(2388, 9818, 0)
        val MACHINE = CoordGrid(2390, 9826, 0)
        val X = 2376..2423
        val Z = 9800..9831
        val ISLAND_X = 2386..2390
        val ISLAND_Z = 9810..9816

        /** Enough for the walk round the rift. */
        const val TICKS = 40
    }
}
