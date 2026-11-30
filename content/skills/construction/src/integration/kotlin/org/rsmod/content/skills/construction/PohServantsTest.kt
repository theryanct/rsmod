package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState

/**
 * Construction P2a servants: the bell-pulls ring and the servant's money bag opens, and nobody
 * can be hired without two bedrooms with beds (a fresh house has none).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohServantsTest {
    @Test
    fun GameTestState.`bell-pulls and the money bag are bound`() =
        runGameTest(PohServants::class, Construction::class) {
            val problems = mutableListOf<String>()
            for (loc in PohServantLocs.bellpulls + PohServantLocs.moneybag) {
                if (!eventBus.contains(LocEvents.Op1::class.java, loc.id.toLong())) problems += "${loc.internalName} op1"
            }
            assertTrue(problems.isEmpty()) { "Unbound: $problems" }
            assertTrue(PohHouseApi.bedroomsWithBeds(player) == 0) { "A new house has no bedrooms" }
        }
}
