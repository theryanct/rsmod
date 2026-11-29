package org.rsmod.game.timer

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.game.type.timer.TimerType

/**
 * Regression (2026-11-29): timer maps keyed on `id.toShort()`, so every custom timer >= 32768
 * (65xxx: companion_tick, poison, antifire, farming_refresh, blast_mine_fuse...) wrapped to another
 * key and its script never fired. Schedules EVERY timer.sym id >= 32768 and checks each comes back
 * out under its own id once expired.
 */
class CustomTimerIdsTest {
    private val customTimers: List<TimerType> by lazy {
        val sym = findSym() ?: error("timer.sym not found from ${File(".").absolutePath}")
        sym.readLines()
            .mapNotNull { line ->
                val cols = line.trim().split('\t')
                val id = cols.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                if (id < 32768) null else TimerType(id, cols.getOrNull(1))
            }
    }

    @Test
    fun `every custom player timer expires under its own id`() {
        assertTrue(customTimers.isNotEmpty(), "no timer.sym ids >= 32768")
        val map = PlayerTimerMap()
        for (timer in customTimers) map.schedule(timer, mapClock = 0, interval = 1)
        val expired = map.map { it.intKey }.toSet()
        assertEquals(customTimers.map { it.id }.toSet(), expired)
        for (timer in customTimers) map.remove(timer)
        assertTrue(!map.isNotEmpty, "remove(timer) must remove the same key schedule() used")
    }

    @Test
    fun `every custom npc timer is stored under its own id`() {
        val map = NpcTimerMap()
        for (timer in customTimers) map.schedule(timer, interval = 1)
        assertEquals(customTimers.map { it.id }.toSet(), map.map { it.intKey }.toSet())
    }

    private fun findSym(): File? {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val f = File(dir, ".data/symbols/timer.sym")
            if (f.isFile) return f
            dir = dir.parentFile
        }
        return null
    }
}
