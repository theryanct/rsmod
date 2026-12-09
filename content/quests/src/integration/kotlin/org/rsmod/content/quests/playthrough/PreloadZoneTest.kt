package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/** [PlaythroughBuilder.preloadZone]: a far zone's real locs are placed before any walk; twice is a no-op. */
@Execution(ExecutionMode.SAME_THREAD)
class PreloadZoneTest {
    @Test
    fun GameTestState.`preloading a zone places its real map locs once`() {
        PlaythroughMode.lines.clear()
        val castle = CoordGrid(3208, 3218, 0) // Lumbridge castle: doors, stairs, furniture
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                preloadZone(castle, radius = 8)
                preloadZone(castle, radius = 8)
            }
        )
        val counts =
            PlaythroughMode.lines.mapNotNull { Regex("""placed (\d+) locs""").find(it)?.groupValues?.get(1)?.toInt() }
        val loadedStrict = PlaythroughMode.lines.any { "loaded (strict walker)" in it }
        if (!loadedStrict) {
            assertEquals(2, counts.size, PlaythroughMode.lines.joinToString("\n"))
            assertTrue(counts[0] > 0, "first preload placed nothing: ${PlaythroughMode.lines}")
            assertEquals(0, counts[1], "second preload re-placed locs")
        }
    }
}
