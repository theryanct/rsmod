package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Test
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey

/** Freeze (OSRS Wiki "Freeze"): no walking while frozen, 5-tick immunity after, source range. */
class PlayerFreezeTest {
    @Test
    fun GameTestState.`a frozen player cannot walk, then walks, immune for 5 ticks after`() =
        runBasicGameTest {
            withCollisionState {
                val start = CoordGrid(0, 0, 0, 10, 10)
                val dest = CoordGrid(0, 0, 0, 10, 15)
                it.allocateCollision(MapSquareKey(0, 0))
                withPlayer(start) {
                    val mover = PlayerMovementProcessor(it.collision, it.routeFactory, it.stepFactory, eventBus)
                    fun tick() {
                        previousCoords = coords
                        currentMapClock++
                        processedMapClock++
                        mover.process(this)
                    }
                    check(freeze(ticks = 4)) { "freeze refused" }
                    check(!freeze(ticks = 4)) { "re-frozen while frozen" }
                    move(dest)
                    tick()
                    check(coords == start) { "walked while frozen: $coords" }
                    check(routeDestination.isEmpty()) { "route kept while frozen" }
                    repeat(4) { tick() }
                    check(!isFrozen()) { "still frozen after 4 ticks" }
                    // Immune for 5 ticks after the freeze ends.
                    check(!freeze(ticks = 4)) { "frozen again during immunity" }
                    move(dest)
                    tick()
                    check(coords != start) { "did not walk after the freeze" }
                    repeat(5) { tick() }
                    check(freeze(ticks = 4)) { "immunity did not end after 5 ticks" }
                }
            }
        }

    @Test
    fun GameTestState.`the freeze breaks when its source is out of range`() = runBasicGameTest {
        withPlayer(CoordGrid(0, 0, 0, 10, 10)) {
            val caster = Player()
            caster.coords = CoordGrid(0, 0, 0, 15, 10)
            caster.slotId = 2000
            currentMapClock = 100
            check(freeze(ticks = 32, source = caster)) { "freeze refused" }
            check(isFrozen())
            // Player sources: 10 tiles (x/z only).
            caster.coords = CoordGrid(0, 0, 1, 20, 10)
            check(isFrozen()) { "a plane change or 10 tiles broke the freeze" }
            caster.coords = CoordGrid(0, 0, 0, 21, 10)
            check(!isFrozen()) { "still frozen with the source 11 tiles away" }
            check(!freeze(ticks = 32, source = caster)) { "no immunity after the break" }
        }
    }
}
