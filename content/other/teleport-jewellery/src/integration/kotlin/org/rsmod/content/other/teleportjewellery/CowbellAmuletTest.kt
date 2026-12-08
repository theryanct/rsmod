package org.rsmod.content.other.teleportjewellery

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.testing.GameTestState

/**
 * Ryan's find (2026-12-07): the cowbell amulet's Charge/Teleport/Ring did nothing. Every cache
 * inventory op other than Wear (the generic equip handler) is bound, matched by its label so a
 * cache reorder can't silently unbind one.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CowbellAmuletTest {
    @Test
    fun GameTestState.`every cowbell amulet op is bound by its cache label`() =
        runGameTest(CowbellAmuletScript::class) {
            val expected =
                mapOf(
                    "cowbell_amulet_empty" to setOf("Ring", "Charge"),
                    "cowbell_amulet" to setOf("Teleport", "Ring", "Check", "Uncharge"),
                )
            val problems = mutableListOf<String>()
            for ((name, labels) in expected) {
                val type = cacheTypes.objs.values.first { it.internalName == name }
                for (label in labels) {
                    val op = type.iop.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
                    if (op == 0) {
                        problems += "$name has no '$label' op: ${type.iop}"
                        continue
                    }
                    if (!eventBus.contains(heldOp(op), type.id.toLong())) problems += "$name op$op '$label' unbound"
                }
            }
            assertTrue(problems.isEmpty()) { "Cowbell amulet: $problems" }
        }

    private fun heldOp(op: Int): Class<out HeldObjEvents> =
        when (op) {
            1 -> HeldObjEvents.Op1::class.java
            2 -> HeldObjEvents.Op2::class.java
            3 -> HeldObjEvents.Op3::class.java
            4 -> HeldObjEvents.Op4::class.java
            else -> HeldObjEvents.Op5::class.java
        }
}
