package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.flag.CollisionFlag

/** The field of the quest boss tests ([onBossField]): one test's ditch is never there for the next. */
@Execution(ExecutionMode.SAME_THREAD)
class QuestBossFieldTest {
    @Test
    fun GameTestState.`a change to the booted server's map fails the test and is taken out again`() {
        val shared = collision
        for (failsItself in listOf(false, true)) {
            val failure =
                assertThrows(IllegalStateException::class.java) {
                    onBossField(BOSS, NO_QUEST) { boss ->
                        boss.coords.let { shared.add(it.x, it.z, it.level, CollisionFlag.BLOCK_WALK) }
                        check(!failsItself) { "its own failure" }
                    }
                }
            assertTrue((if (failsItself) "its own failure" else "FieldMap.ditch") in failure.message.orEmpty(), "${failure.message}")
            assertEquals(false, shared.isZoneAllocated(6400, 6400, 0), "left behind; the test fails itself: $failsItself")
        }
    }

    @Test
    fun GameTestState.`a ditch is there for its own test only`() {
        onBossField(BOSS, NO_QUEST) { boss -> FieldMap.ditch(listOf(boss.coords)) }
        assertEquals(false, collision.isZoneAllocated(6400, 6400, 0), "in the booted server's map")
    }

    private companion object {
        const val BOSS = "mm_demon"
        val NO_QUEST = emptyList<KClass<out PluginScript>>()
    }
}
