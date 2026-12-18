package org.rsmod.content.skills.woodcutting

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.zone.ZoneKey

/**
 * Tutorial Island (both the original island and the 2020 "Tutorial Island 2") is out of scope (Ryan
 * scope rule). Its unbound ops are excused in the C1 allow list (tools/quest-check/op_coverage_allow.tsv:
 * kind, base, op, label, reason; any square), not bound and not left in the shrink-only baseline.
 *
 * Checked by region, not by name: every map placement of an excused loc type, anywhere in the booted
 * server's map, must stand in one of [REGIONS]. A type with even one placement elsewhere must stay
 * baselined, so a later cache placing it off the island fails here.
 *
 * [REGIONS] are the map squares ((x >> 6) << 8 | z >> 6) of the Wiki's Tutorial Island coordinates:
 * - 12336: Wiki "Tutorial Island" infobox map (3100,3100), and Wiki NPC infobox map pins of NPCs located
 *   on Tutorial Island (Gielinor Guide 3094,3107, Survival Expert 3103,3095, Banker 3120,3125, ...);
 * - 12436: Wiki "Tutorial Island" mine map (3096,9516), Mining Instructor 3081,9504;
 * - 12592: Magic Instructor 3141,3087;
 * - 6751: Tutorial Island 2 (2020) pins: Gielinor Guide 1686,6115, Survival Expert 1695,6103, ...;
 * - 6851: Mining Instructor (2020) 1673,12512;
 * - 7007: Magic Instructor (2020) 1733,6096.
 * Not regions: 12080, 12079 and 12335 are split squares. The Wiki "Newbie Melody" music area (the island,
 * x 3054.5-3156, z 3055-3135) only covers their edges, and the cache holds other content in them (Bay of
 * Sarim sailing rapids in 12080, the sailing-intro wreck islet in 12079, The Node in 12335).
 */
class TutorialIslandExcusedTest {
    @Test
    fun GameTestState.`tutorial island ops are excused, not baselined`() {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        val locs = checkNotNull(registry)
        val allow = rows("tools/quest-check/op_coverage_allow.tsv").filter { it.getOrNull(4).orEmpty().startsWith(REASON) }
        val baseline = rows("tools/quest-check/op_coverage_baseline.tsv")
        assertTrue(allow.size == EXCUSED) { "tutorial island allow rows ${allow.map { it.take(4) }}" }
        for (row in allow) {
            assertTrue(row[0] == "loc") { "not a loc row: $row" }
            val left = baseline.filter { it.take(4) == row.take(4) }
            assertTrue(left.isEmpty()) { "${row.take(4)} still baselined: $left" }
        }

        val ids = allow.map { it[1].toInt() }.toSet()
        val squares = HashMap<Int, MutableSet<Int>>()
        for (zx in 0 until MAX_ZONE_X) {
            for (zz in 0 until MAX_ZONE_Z) {
                for (level in 0..3) {
                    for (loc in locs.findAll(ZoneKey(zx, zz, level))) {
                        val id = loc.entity.id
                        if (id !in ids) continue
                        val c = loc.coords
                        squares.getOrPut(id) { HashSet() } += ((c.x shr 6) shl 8) or (c.z shr 6)
                    }
                }
            }
        }
        for (id in ids) {
            val placed = squares[id].orEmpty()
            assertTrue(placed.isNotEmpty()) { "loc $id: no map placement found" }
            val off = placed - REGIONS
            assertTrue(off.isEmpty()) { "loc $id is also placed off Tutorial Island in squares $off" }
        }

        // Every baseline row still in the regions belongs to a key that also occurs outside them.
        val inRegions = baseline.filter { it.getOrNull(4)?.toIntOrNull() in REGIONS }
        val unexpected = inRegions.filter { "${it[0]} ${it[1]} ${it[2]}" !in LEFT_OUT }
        assertTrue(unexpected.isEmpty()) { "baseline rows in Tutorial Island squares not excused: $unexpected" }
    }

    /** Data rows of a repo file (the repo root found from the working directory up). */
    private fun rows(path: String): List<List<String>> {
        val root =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "tools/quest-check").isDirectory }
                ?: error("no repo root above ${System.getProperty("user.dir")}")
        val file = File(root, path)
        assertTrue(file.isFile) { "missing $file" }
        return file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
    }

    private companion object {
        const val REASON = "out of scope: Tutorial Island (Ryan scope rule)"
        const val EXCUSED = 9

        /** Zones below the instance working area (x 6432+) and the map's z range. */
        const val MAX_ZONE_X = 6400 / 8
        const val MAX_ZONE_Z = 2048

        /** Map squares of the Wiki coordinates in the class KDoc. */
        val REGIONS = setOf(6751, 6851, 7007, 12336, 12436, 12592)

        /**
         * Keys with rows in [REGIONS] that also occur elsewhere, so they stay baselined: church organ
         * (11316, 5448), newbietree / newbiedeadtree2 / newbieoaktree (5448, 5958, 12079, 12080, 12335),
         * newbiebankbooth (5448), green poll booth (many squares).
         */
        val LEFT_OUT =
            setOf(
                "loc 416 op1",
                "loc 9730 op1",
                "loc 9733 op1",
                "loc 9734 op1",
                "loc 10083 op1",
                "loc 26815 op1",
            )
    }
}
