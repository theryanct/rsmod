package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.LockedPassages
import org.rsmod.game.type.loc.UnpackedLocType

/**
 * QUEST BLOCK 5, multilocs (world review): quest doors are often an op-less multiloc base whose
 * shown child carries "Open". door() must bind the child's op, not silently bind nothing.
 * Checked on real cache types through the block's own target resolution (no script registered:
 * every integration test loads every script, so a test script would collide with real quests).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LockedPassagesMultilocTest {
    @Test
    fun GameTestState.`an op-less multiloc base resolves to its children that have Open`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null) {
            val types = locTypes
            val base =
                types.values.firstOrNull { base ->
                    !base.hasOpen() && base.children().any { types[it]?.hasOpen() == true }
                }
            assertNotNull(base, "no op-less multiloc base with an Open child in the cache")
            val targets = LockedPassages.bindTargets(types, base!!, "Open")
            assertFalse(targets.any { it.id == base.id }, "the op-less base has no Open to bind")
            assertTrue(targets.isNotEmpty(), "Open children of ${base.internalName} not targeted")
            val openChildren = base.children().filter { types[it]?.hasOpen() == true }
            assertTrue(targets.map { it.id }.containsAll(openChildren), "every Open child is bound")
        }
    }

    @Test
    fun GameTestState.`a plain door resolves to itself`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null) {
            val shed = locTypes.values.first { it.internalName == "fenk_shed_door" }
            val targets = LockedPassages.bindTargets(locTypes, shed, "Open")
            assertTrue(targets.any { it.id == shed.id }, "fenk_shed_door binds its own Open")
        }
    }

    private fun UnpackedLocType.hasOpen(): Boolean = op.any { it.equals("Open", ignoreCase = true) }

    private fun UnpackedLocType.children(): List<Int> =
        multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }
}
