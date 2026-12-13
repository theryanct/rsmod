package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/** Probe only (not shipped): Rantz's cave entrance/exit locs, their footprints and open neighbours. */
class ProbeRantzCaveTest {
    @Test
    fun GameTestState.`probe rantz cave`() {
        val reg = realMapLocs() ?: error("no map locs")
        val flags = realCollision() ?: error("no collision")
        val blocking =
            org.rsmod.routefinder.flag.CollisionFlag.LOC or
                org.rsmod.routefinder.flag.CollisionFlag.BLOCK_WALK
        val sites = listOf(CoordGrid(2630, 2999, 0) to 16, CoordGrid(2645, 9388, 0) to 32)
        runInjectedGameTest(PlaythroughDeps::class) { _ ->
            val byId = findLocTypes { true }.associateBy { it.id }
            for ((centre, r) in sites) {
                for (zx in ((centre.x - r) shr 3)..((centre.x + r) shr 3)) {
                    for (zz in ((centre.z - r) shr 3)..((centre.z + r) shr 3)) {
                        for (loc in reg.findAll(ZoneKey(zx, zz, 0))) {
                            val type = byId[loc.id] ?: continue
                            val name = type.internalName ?: "${loc.id}"
                            if (!name.startsWith("rantzogre") && !name.startsWith("chompybird_chest")) {
                                continue
                            }
                            val ops = type.op.filterNotNull().joinToString("/")
                            val odd = loc.angle.id % 2 == 1
                            val w = if (odd) type.length else type.width
                            val l = if (odd) type.width else type.length
                            val open = ArrayList<String>()
                            for (x in loc.coords.x - 1..loc.coords.x + w) {
                                for (z in loc.coords.z - 1..loc.coords.z + l) {
                                    val inside =
                                        x in loc.coords.x until loc.coords.x + w &&
                                            z in loc.coords.z until loc.coords.z + l
                                    if (inside) continue
                                    if ((flags[x, z, 0] and blocking) == 0) open += "$x,$z"
                                }
                            }
                            println(
                                "PROBE-CAVE $name id=${loc.id} ${loc.coords.x},${loc.coords.z} " +
                                    "size=${w}x$l angle=${loc.angle} shape=${loc.shape} ops=$ops open=$open"
                            )
                        }
                    }
                }
            }
        }
    }
}
