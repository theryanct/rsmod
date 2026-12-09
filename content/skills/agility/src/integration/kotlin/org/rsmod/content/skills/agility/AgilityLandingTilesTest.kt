package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/**
 * Ryan's find (Draynor rooftop, 2026-11-29): the narrow wall dropped the player "in the air" at
 * 3089,3261,3 (the tile beside the roof has no floor; the map marks it BLOCK_WALK). Every landing
 * and take-off tile the agility data declares (agility.tsv obstacles and shortcuts, pyramid.tsv,
 * brimhaven.tsv) must be walkable on its plane in the booted server's real collision: zone
 * allocated (an unallocated zone has no ground at all), no BLOCK_WALK (no floor, or a blocked
 * floor) and no blocking LOC. A "*" axis is filled from the row's start / loc tile; rows that can't
 * be filled are counted as skipped.
 */
class AgilityLandingTilesTest {
    @Test
    fun GameTestState.`agility landing tiles are walkable`() = runAdvancedGameTest { advanced ->
        val collision = advanced.readOnly.collision
        val bad = ArrayList<String>()
        val allowed = ArrayList<String>()
        var checked = 0
        var skipped = 0
        for (declared in AgilityCourseData.declaredTiles()) {
            val tile = declared.tile
            val fill = declared.fill
            if ((tile.x == null || tile.z == null) && fill == null) {
                skipped++
                continue
            }
            val coords = tile.resolve(fill ?: org.rsmod.map.CoordGrid.NULL)
            checked++
            val flags = AgilityCourseData.blockedFlags(collision, coords) ?: continue
            val row = "${declared.label} at ${coords.x},${coords.z},${coords.level}: $flags"
            val reason = ALLOWLIST.entries.firstOrNull { declared.label.startsWith(it.key) }?.value
            if (reason != null) {
                allowed += "$row (allowlisted: $reason)"
            } else {
                bad += "$row; nearest walkable ${nearestWalkable(collision, coords)}"
            }
        }
        println("AGILITY LANDING TILES: checked $checked, skipped $skipped (* unresolved), ${bad.size} bad, ${allowed.size} allowlisted")
        allowed.forEach { println("ALLOWLISTED LANDING $it") }
        bad.forEach { println("BAD LANDING $it") }
        assertTrue(checked > 100) { "Only $checked agility tiles checked." }
        assertTrue(bad.isEmpty()) {
            "Agility landing / take-off tiles that are not walkable (${bad.size}):\n" + bad.joinToString("\n")
        }
    }

    /** The closest walkable tile within 4 (Chebyshev rings), so a bad tile can be fixed from the log. */
    private fun nearestWalkable(
        collision: org.rsmod.routefinder.collision.CollisionFlagMap,
        tile: org.rsmod.map.CoordGrid,
    ): String {
        for (r in 1..4) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    val c = tile.translate(dx, dz)
                    if (AgilityCourseData.blockedFlags(collision, c) == null) return "${c.x},${c.z},${c.level}"
                }
            }
        }
        return "none within 4"
    }

    private companion object {
        /**
         * Rows whose tile is BLOCK_WALK on purpose, checked against the cache terrain (the tile has
         * a floor: overlay/underlay present, settings bit 1 set) and the next obstacle's position.
         */
        val ALLOWLIST =
            linkedMapOf(
                "obstacle draynor 2 " to
                    "the tightrope's own west end tile (rooftops_draynor_tightrope_end decor, floored); " +
                    "Ryan confirmed the Draynor ropes look right",
                "obstacle draynor 3 " to
                    "tightrope 2 starts on its first rope tile 3092,3276 and ends on its end decor 3092,3267 " +
                    "(both floored rope tiles)",
                "obstacle alkharid 4 rooftops_kharid_slide_side start" to
                    "the zip line takes off from its own loc tile 3302,3163,3 (the player grips the line there)",
                "obstacle pollnivneach 8 " to
                    "the treetop jump lands in the tree's crown strip x 3362 (floored, blockwalk), where the " +
                    "drying line 3363,3000 is jumped from",
                "obstacle ardougne 6 " to
                    "the steep roof ridge 2654-2657 x 3297-3300 is floored but blockwalk; the next gap " +
                    "(2656,3296) is jumped from its end 2656,3297",
            )
    }
}
