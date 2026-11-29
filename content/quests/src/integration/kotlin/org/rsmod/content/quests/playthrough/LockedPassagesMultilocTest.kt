package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.blocks.LockedPassages
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 5, multilocs (world review): quest doors are often an op-less multiloc base whose
 * shown child carries "Open". door() on the base must bind the child's op (the engine resolves the
 * child first), not silently bind nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LockedPassagesMultilocTest {
    /** Binds door() on the first real cache multiloc whose base lacks "Open" but a child has it. */
    class MultilocDoorScript @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            val base =
                locTypes.values.firstOrNull { base ->
                    !base.hasOpen() && base.children().any { locTypes[it]?.hasOpen() == true }
                } ?: return
            picked = base
            pickedChildren = base.children().filter { locTypes[it]?.hasOpen() == true }
            with(LockedPassages) {
                door(locTypes, base, quest = null, key = null, unlocked = { true }, onLocked = {})
            }
        }

        private fun UnpackedLocType.hasOpen(): Boolean = op.any { it.equals("Open", ignoreCase = true) }

        private fun UnpackedLocType.children(): List<Int> =
            multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }

        companion object {
            @Volatile var picked: UnpackedLocType? = null
            @Volatile var pickedChildren: List<Int> = emptyList()
        }
    }

    @Test
    fun GameTestState.`door on an op-less multiloc base binds the shown child's Open`() =
        runInjectedGameTest(PlaythroughDeps::class, null, MultilocDoorScript::class) {
            val base = MultilocDoorScript.picked
            assertNotNull(base, "no op-less multiloc base with an Open child in the cache")
            assertFalse(boundOp(base!!.id), "the op-less base itself has no op to bind")
            val children = MultilocDoorScript.pickedChildren
            assertTrue(children.any { boundOp(it) }, "no Open bound on children $children")
        }

    private fun GameTestScope.boundOp(id: Int): Boolean =
        listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
            .any { eventBus.contains(it, id) }
}
