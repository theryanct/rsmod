package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/** Probe only (not shipped): prints the real map's climbable locs and swamp logs around tiles. */
class ProbeGrandTreeLocsTest {
    @Test
    fun GameTestState.`probe grand tree and anita locs`() {
        val reg = realMapLocs() ?: error("no map locs")
        val sites =
            listOf(
                Triple("TREE", CoordGrid(2466, 3496, 0), 24),
                Triple("ANITA", CoordGrid(2390, 3514, 0), 16),
                Triple("BLOOM", CoordGrid(3440, 3336, 0), 40),
                Triple("BRIDGE", CoordGrid(3440, 3330, 0), 10),
            )
        runInjectedGameTest(PlaythroughDeps::class) { _ ->
            val byId = findLocTypes { true }.associateBy { it.id }
            for ((label, centre, r) in sites) {
                val levels = if (label == "BLOOM" || label == "BRIDGE") 0..0 else 0..3
                for (lvl in levels) {
                    for (zx in ((centre.x - r) shr 3)..((centre.x + r) shr 3)) {
                        for (zz in ((centre.z - r) shr 3)..((centre.z + r) shr 3)) {
                            for (loc in reg.findAll(ZoneKey(zx, zz, lvl))) {
                                val type = byId[loc.id] ?: continue
                                val ops = type.op.filterNotNull().joinToString("/")
                                val name = type.internalName ?: "${loc.id}"
                                val hit =
                                    if (label == "BRIDGE") {
                                        name == "druidjump_loc"
                                    } else if (label == "BLOOM") {
                                        name.startsWith("log_druidicspirit")
                                    } else {
                                        ops.contains("Climb", true) || ops.contains("Walk-", true) ||
                                            ops.contains("Go-", true) || name.contains("ladder") || name.contains("stair")
                                    }
                                if (hit) {
                                    println("PROBE-LOC $label $name ${loc.coords.x},${loc.coords.z},${loc.coords.level} shape=${loc.shape} ops=$ops")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
