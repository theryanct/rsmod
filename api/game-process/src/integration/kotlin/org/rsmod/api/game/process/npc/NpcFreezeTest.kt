package org.rsmod.api.game.process.npc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.game.process.npc.NpcMovementProcessor
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.npc.freeze.freezeTicksLeft
import org.rsmod.api.npc.freeze.isFrozen
import org.rsmod.api.npc.freeze.isStunned
import org.rsmod.api.npc.freeze.resistedFreezeTicks
import org.rsmod.api.npc.freeze.stun
import org.rsmod.api.npc.freeze.unfreeze
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcFactory
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Npc freeze and stun (OSRS Wiki "Freeze", "Stun (status)"; api/npc freeze): neither lets the npc
 * walk; a freeze is followed by a 5-tick immunity; stuns do not stack; Wiki freeze resistance
 * shortens a freeze (rounded down, rounding unsourced) and 100% stops it.
 */
class NpcFreezeTest {
    @Test
    fun GameTestState.`a frozen npc cannot walk, then walks, immune for 5 ticks after`() = runBasicGameTest {
        withCollisionState {
            val start = CoordGrid(0, 0, 0, 10, 10)
            val dest = CoordGrid(0, 0, 0, 10, 15)
            it.allocateCollision(ZoneKey(1, 1, 0))
            val npc = npcFactory.create(npcTypeFactory.create(), start)
            withNpc(npc) {
                val movement = NpcMovementProcessor(it.collision, it.stepFactory, eventBus)
                fun tick() {
                    previousCoords = coords
                    currentMapClock++
                    processedMapClock++
                    movement.process(this)
                }
                assertTrue(freeze(ticks = 4), "freeze refused")
                assertFalse(freeze(ticks = 4), "re-frozen while frozen")
                walk(dest)
                tick()
                assertEquals(start, coords, "walked while frozen")
                assertTrue(routeDestination.isEmpty(), "route kept while frozen")
                repeat(3) { tick() }
                assertFalse(isFrozen(), "still frozen after 4 ticks")
                assertFalse(freeze(ticks = 4), "frozen again during the 5-tick immunity")
                walk(dest)
                tick()
                assertTrue(coords != start, "did not walk after the freeze")
                repeat(4) { tick() }
                assertTrue(freeze(ticks = 4), "immunity did not end after 5 ticks")
            }
        }
    }

    @Test
    fun GameTestState.`a stunned npc cannot walk and a stun does not stack`() = runBasicGameTest {
        withCollisionState {
            val start = CoordGrid(0, 0, 0, 10, 10)
            it.allocateCollision(ZoneKey(1, 1, 0))
            val npc = npcFactory.create(npcTypeFactory.create(), start)
            withNpc(npc) {
                val movement = NpcMovementProcessor(it.collision, it.stepFactory, eventBus)
                assertTrue(stun(ticks = 5), "stun refused")
                assertFalse(stun(ticks = 5), "a second stun stacked")
                walk(CoordGrid(0, 0, 0, 10, 15))
                previousCoords = coords
                currentMapClock++
                movement.process(this)
                assertEquals(start, coords, "walked while stunned")
                currentMapClock += 4
                assertFalse(isStunned(), "still stunned after 5 ticks")
                assertTrue(stun(ticks = 5), "no new stun after the first ended")
            }
        }
    }

    @Test
    fun GameTestState.`unfreeze returns the ticks removed and starts the immunity`() = runBasicGameTest {
        val npc = npcFactory.create(npcTypeFactory.create(), CoordGrid(0, 0, 0, 10, 10))
        withNpc(npc) {
            currentMapClock = 100
            assertTrue(freeze(ticks = 32))
            currentMapClock = 110
            assertEquals(22, freezeTicksLeft())
            assertEquals(22, unfreeze(), "ticks of binding removed")
            assertFalse(isFrozen())
            assertEquals(0, unfreeze(), "nothing left to remove")
            assertFalse(freeze(ticks = 8), "no immunity after the unbind")
            currentMapClock = 115
            assertTrue(freeze(ticks = 8), "immunity is 5 ticks")
        }
    }

    @Test
    fun `freeze resistance shortens the freeze, rounded down, and 100 percent stops it`() {
        assertEquals(32, resistedFreezeTicks(32, 0))
        // Phantom Muspah 33%: 32 * 67 / 100 = 21.44.
        assertEquals(21, resistedFreezeTicks(32, 33))
        // Scurrius 50%: the tentacle's 8 ticks become 4.
        assertEquals(4, resistedFreezeTicks(8, 50))
        assertEquals(0, resistedFreezeTicks(32, 100))
        assertEquals(0, resistedFreezeTicks(0, 0))
    }
}
