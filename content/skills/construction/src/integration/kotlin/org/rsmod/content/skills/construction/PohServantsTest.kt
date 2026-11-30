package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState

/**
 * Construction P2a servants: the dining room bell-pulls ring and the servant's money bag opens.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohServantsTest {
    @Test
    fun GameTestState.`bell-pulls and the money bag are bound`() =
        runGameTest(PohServants::class) {
            val problems = mutableListOf<String>()
            for (loc in PohServantLocs.bellpulls + PohServantLocs.moneybag) {
                if (!eventBus.contains(LocEvents.Op1::class.java, loc.id.toLong())) problems += "${loc.internalName} op1"
            }
            assertTrue(problems.isEmpty()) { "Unbound: $problems" }
        }
}
