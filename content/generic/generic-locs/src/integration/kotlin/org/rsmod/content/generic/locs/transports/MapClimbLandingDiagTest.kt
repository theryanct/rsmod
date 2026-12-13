package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.routefinder.flag.CollisionFlag

/** Temporary diagnostic (removed before the PR): which map-placed climb landings are blocked, and what is open. */
@Execution(ExecutionMode.SAME_THREAD)
class MapClimbLandingDiagTest {
    @Test
    fun GameTestState.`diag map-placed landings`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val text =
            checkNotNull(javaClass.classLoader.getResourceAsStream(HAND)) { "$HAND not found" }
                .bufferedReader()
                .use { it.readText() }
        val rows =
            text.substringAfter("# Climbs placed from the cache map", "").lines().drop(1).filter {
                it.isNotBlank() && !it.startsWith("#")
            }
        val blocking = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        val out = StringBuilder("DIAG rows=${rows.size}\n")
        for (row in rows) {
            val p = row.split('\t')
            val x = p[5].toInt()
            val z = p[6].toInt()
            val lv = p[7].toInt()
            fun open(tx: Int, tz: Int) = real.isZoneAllocated(tx, tz, lv) && real[tx, tz, lv] and blocking == 0
            if (open(x, z)) continue
            val near = ArrayList<String>()
            for (dz in 2 downTo -2) for (dx in -2..2) if (open(x + dx, z + dz)) near += "${dx},${dz}"
            out.append("BLOCKED ${p[10]} ${p[2]},${p[3]},${p[4]} -> $x,$z,$lv open=$near\n")
        }
        error(out.toString())
    }

    private companion object {
        const val HAND = "org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv"
    }
}
