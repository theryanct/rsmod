package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState

/**
 * Construction P2a costume room: every built tier of each storage furniture (closed and open) has
 * its op 1 bound, each stores its Wiki list, and the treasure chest's tiers store more.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohCostumeRoomTest {
    @Test
    fun GameTestState.`every costume furniture tier opens its store`() =
        runGameTest(PohCostumeRoom::class) {
            val problems = mutableListOf<String>()
            for ((kind, tiers) in PohCostumeLocs.byKind) {
                for ((index, variants) in tiers.withIndex()) {
                    for (loc in variants) {
                        if (!eventBus.contains(LocEvents.Op1::class.java, loc.id.toLong())) {
                            problems += "$kind tier ${index + 1} ${loc.internalName}: op1 unbound"
                        }
                    }
                    if (PohCostumeData.storable(kind, index + 1).isEmpty()) problems += "$kind tier ${index + 1}: stores nothing"
                }
            }
            val chest = (1..3).map { PohCostumeData.storable("treasure_chest", it).size }
            if (!(chest[0] < chest[1] && chest[1] < chest[2])) problems += "treasure chest tiers $chest"
            assertTrue(problems.isEmpty()) { "Costume room: " + problems.joinToString("; ") }
        }
}
