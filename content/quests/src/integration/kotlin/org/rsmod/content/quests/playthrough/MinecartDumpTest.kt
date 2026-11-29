package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.flag.CollisionFlag

/** Diagnostic (temporary): where the Lovakengj minecart locs are, and walkable tiles beside them. */
@Execution(ExecutionMode.SAME_THREAD)
class MinecartDumpTest {
    @Test
    fun GameTestState.`dump lovakengj minecarts`() {
        val registry = realMapLocs() ?: error("no map locs")
        runBasicGameTest {
            val names = cacheTypes.locs.values.filter { it.internalName?.contains("minecart") == true }
            val ids = names.filter { it.internalName?.startsWith("lovakengj_minecart") == true }.associateBy { it.id }
            val out = StringBuilder("MINECART-DUMP\n")
            for (t in ids.values.sortedBy { it.id }) {
                out.append("type ${t.id} ${t.internalName} ops=${t.op.toList()} size=${t.width}x${t.length}\n")
            }
            for ((station, pin) in PINS) {
                val found = ArrayList<String>()
                for (dx in -2..2) for (dz in -2..2) {
                    val zone = ZoneKey.from(pin.translate(dx * 8, dz * 8))
                    for (loc in registry.findAll(zone)) {
                        val type = ids[loc.id] ?: continue
                        if (type.internalName != "lovakengj_minecart") continue
                        val free =
                            listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -2 to 0, 2 to 0, 0 to -2, 0 to 2)
                                .map { (x, z) -> loc.coords.translate(x, z) }
                                .filter { walkable(it) }
                        found += "${loc.coords.x},${loc.coords.z} a${loc.angle} s${loc.shape} free=" +
                            free.joinToString(";") { "${it.x},${it.z}" }
                    }
                }
                out.append("$station pin=${pin.x},${pin.z}: ${found.distinct()}\n")
            }
            println(out)
        }
    }

    private fun GameTestState.walkable(at: CoordGrid): Boolean =
        collision.isZoneAllocated(at.x, at.z, at.level) &&
            (collision[at.x, at.z, at.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private companion object {
        val PINS =
            listOf(
                "Arceuus" to CoordGrid(1669, 3833, 0),
                "Farming Guild" to CoordGrid(1218, 3738, 0),
                "Hosidius South" to CoordGrid(1808, 3480, 0),
                "Hosidius West" to CoordGrid(1657, 3542, 0),
                "Kingstown" to CoordGrid(1698, 3660, 0),
                "Kourend Woodland" to CoordGrid(1571, 3466, 0),
                "Lovakengj" to CoordGrid(1518, 3732, 0),
                "Mount Quidamortem" to CoordGrid(1255, 3548, 0),
                "Northern Tundras" to CoordGrid(1648, 3930, 0),
                "Port Piscarilius" to CoordGrid(1761, 3709, 0),
                "Shayzien East" to CoordGrid(1591, 3620, 0),
                "Shayzien West" to CoordGrid(1414, 3577, 0),
            )
    }
}
