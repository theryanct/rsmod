package org.rsmod.content.quests.playthrough

import java.io.File
import org.rsmod.map.CoordGrid

/**
 * multiway.json (the cache enricher's: the live boot marks its areas multiway, GameMapDecoder), read from the file
 * itself. The test map loads no map areas (rsmod-backlog#1539), so a test that needs one marks it from here.
 */
internal object MultiwayJson {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

    private val text: String by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        File(root, FILE).readText()
    }

    /** The x and z of the area whose name is [name] (it must be one box: its polygon's four corners). */
    fun box(name: String): Pair<IntRange, IntRange> {
        val start = text.indexOf("\"name\" : \"$name\"")
        check(start >= 0) { "no area named $name in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "$name isn't one box: $corners" }
        return xs.min()..xs.max() to zs.min()..zs.max()
    }

    /** Every tile of [box] on [level] (the polygon's edges are its own: PolygonMapSquareBuilder fills them). */
    fun tiles(box: Pair<IntRange, IntRange>, level: Int = 0): List<CoordGrid> =
        box.first.flatMap { x -> box.second.map { z -> CoordGrid(x, z, level) } }
}
