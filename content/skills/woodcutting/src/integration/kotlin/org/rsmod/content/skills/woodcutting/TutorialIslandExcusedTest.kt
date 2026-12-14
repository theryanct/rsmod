package org.rsmod.content.skills.woodcutting

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/**
 * Tutorial Island (both the original island and the 2020 "Tutorial Island 2") is out of scope (Ryan
 * scope rule). Its unbound ops are excused in the C1 allow list (tools/quest-check/op_coverage_allow.tsv:
 * kind, base, op, label, reason; any square), not bound and not left in the shrink-only baseline.
 *
 * Regions ([REGIONS]) are the map squares of the Wiki's Tutorial Island coordinates: the "Tutorial
 * Island" infobox map (3100,3100) and its mine map (3096,9516), and the infobox map pins of every Wiki
 * NPC whose location is Tutorial Island (Gielinor Guide 3094,3107 / 1686,6115, Magic Instructor
 * 3141,3087 / 1733,6096, Mining Instructor 3081,9504 / 1673,12512, ...). A key is excused only when every
 * baseline row of it was in these squares and the type is placed nowhere else; the cache's newbie / tut2
 * types that also stand in other squares (sailing intro, The Node, a 5448 copy) stay baselined.
 */
class TutorialIslandExcusedTest {
    @Test
    fun GameTestState.`tutorial island ops are excused, not baselined`() = runBasicGameTest {
        val allow = rows("tools/quest-check/op_coverage_allow.tsv").filter { it.getOrNull(4).orEmpty().startsWith(REASON) }
        val baseline = rows("tools/quest-check/op_coverage_baseline.tsv")
        assertTrue(allow.size == EXCUSED) { "tutorial island allow rows ${allow.map { it.take(4) }}" }
        val locs = cacheTypes.locs.types
        for (row in allow) {
            assertTrue(row[0] == "loc") { "not a loc row: $row" }
            val type = locs[row[1].toInt()]
            assertTrue(type != null) { "no loc ${row[1]} for $row" }
            checkNotNull(type)
            assertTrue(PREFIXES.any { type.internalName?.startsWith(it) == true }) {
                "${type.internalName} (${type.id}) is not a Tutorial Island type"
            }
            val slot = row[2].removePrefix("op").toInt()
            assertTrue(type.op.getOrNull(slot - 1).equals(row[3], ignoreCase = true)) {
                "${type.internalName} op$slot is ${type.op.getOrNull(slot - 1)}, row says ${row[3]}"
            }
            val left = baseline.filter { it.take(4) == row.take(4) }
            assertTrue(left.isEmpty()) { "${type.internalName} still baselined: $left" }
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
        val PREFIXES = listOf("newbie", "tut2_")

        /** Map squares ((x >> 6) << 8 | z >> 6) of the Wiki coordinates above. */
        val REGIONS = setOf(6751, 6851, 7007, 12336, 12436, 12592)

        /**
         * Keys with rows in [REGIONS] that also occur elsewhere, so they stay baselined: church organ
         * (11316), newbietree / newbiedeadtree2 / newbieoaktree (5448, 5958, 12079, 12080, 12335),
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
