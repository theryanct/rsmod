package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState

/**
 * Construction P2a, flatpacks (Wiki "Flatpack"): the workbench script boots (every flatpack obj
 * the room data names and every workbench loc resolves) and offers Work-at on each bench.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohWorkbenchTest {
    @Test
    fun GameTestState.`every workbench has a work-at op and every flatpack resolves`() =
        runGameTest(PohWorkbench::class) {
            for (bench in (1..5).map { "poh_workbench_$it" }) {
                val type = cacheTypes.locs.types.values.first { it.internalName == bench }
                assertTrue(type.op.any { it.equals("Work-at", ignoreCase = true) }) { "$bench ops ${type.op.toList()}" }
            }
            val packs = cacheTypes.objs.values.count { it.internalName?.startsWith("poh_flatpack_") == true }
            assertTrue(packs > 100) { "flatpack objs $packs" }
        }
}
