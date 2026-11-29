package org.rsmod.content.skills.agility

import java.io.File
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * agility.tsv / pyramid.tsv / brimhaven.tsv rows as the integration tests read them (AgilityData
 * is internal to main). Coordinates keep `null` for a "*" axis.
 */
internal object AgilityCourseData {
    data class Tile(val x: Int?, val z: Int?, val level: Int) {
        fun resolve(fill: CoordGrid): CoordGrid = CoordGrid(x ?: fill.x, z ?: fill.z, level)

        fun matches(coords: CoordGrid): Boolean =
            coords.level == level && (x == null || coords.x == x) && (z == null || coords.z == z)

        override fun toString(): String = "${x ?: "*"},${z ?: "*"},$level"
    }

    data class Course(
        val key: String,
        val title: String,
        val lapBonus: Double,
        val markChance: Int,
        val markSpawn: CoordGrid?,
    )

    data class Obstacle(
        val course: String,
        val step: Int,
        val locs: List<String>,
        val level: Int,
        val xp: Double,
        val climb: Boolean,
        val anim: String,
        val ticks: Int,
        val end: Tile,
        val start: Tile?,
    ) {
        val key: String
            get() = "$course $step"
    }

    data class Shortcut(val locs: List<String>, val anim: String, val a: Tile, val b: Tile)

    /** A landing/start tile declared by a data row: [label] names the row, [loc] the loc tile. */
    data class Declared(val label: String, val tile: Tile, val fill: CoordGrid?)

    val courses: List<Course> by lazy {
        rows("agility.tsv").filter { it[0] == "course" }.map { Course(it[1], it[2], it[3].toDouble(), it[4].toInt(), markTile(it[5])) }
    }

    val obstacles: List<Obstacle> by lazy {
        rows("agility.tsv")
            .filter { it[0] == "obstacle" }
            .map {
                Obstacle(
                    course = it[1],
                    step = it[2].toInt(),
                    locs = it[3].split(','),
                    level = it[4].toInt(),
                    xp = it[5].toDouble(),
                    climb = it[6] == "climb",
                    anim = it[7],
                    ticks = it[8].toInt(),
                    end = checkNotNull(tile(it[9])),
                    start = tile(it[10]),
                )
            }
    }

    val shortcuts: List<Shortcut> by lazy {
        rows("agility.tsv")
            .filter { it[0] == "shortcut" }
            .map { Shortcut(it[1].split(','), it[4], checkNotNull(tile(it[6])), checkNotNull(tile(it[7]))) }
    }

    /** Every landing / take-off tile the agility data declares, with the row it came from. */
    fun declaredTiles(): List<Declared> {
        val out = ArrayList<Declared>()
        for (o in obstacles) {
            val fill = o.start?.takeIf { it.x != null && it.z != null }?.resolve(CoordGrid.NULL)
            out += Declared("obstacle ${o.key} ${o.locs.first()} end", o.end, fill)
            o.start?.let { out += Declared("obstacle ${o.key} ${o.locs.first()} start", it, null) }
        }
        for (s in shortcuts) {
            out += Declared("shortcut ${s.locs.first()} a", s.a, null)
            out += Declared("shortcut ${s.locs.first()} b", s.b, null)
        }
        for (p in rows("pyramid/pyramid.tsv")) {
            val loc = tile(p[2])?.resolve(CoordGrid.NULL)
            when (p[0]) {
                "obstacle" -> {
                    out += Declared("pyramid ${p[1]} ${p[2]} a", checkNotNull(tile(p[6])), loc)
                    out += Declared("pyramid ${p[1]} ${p[2]} b", checkNotNull(tile(p[7])), loc)
                }
                "stairs" -> out += Declared("pyramid stairs ${p[1]} ${p[2]} dest", checkNotNull(tile(p[3])), null)
            }
        }
        for (p in rows("brimhaven/brimhaven.tsv")) {
            when (p[0]) {
                "cross" -> out += Declared("brimhaven cross ${p[1]} ${p[2]} landing", checkNotNull(tile(p[4])), null)
                "wall" -> {
                    out += Declared("brimhaven wall ${p[1]} ${p[2]} a", checkNotNull(tile(p[3])), null)
                    out += Declared("brimhaven wall ${p[1]} ${p[2]} b", checkNotNull(tile(p[4])), null)
                }
                "climb" -> out += Declared("brimhaven climb ${p[1]} ${p[2]} dest", checkNotNull(tile(p[3])), null)
            }
        }
        return out
    }

    /** Loc names of every agility data row (courses, shortcuts, pyramid, brimhaven). */
    fun allLocNames(): Set<String> {
        val names = LinkedHashSet<String>()
        obstacles.forEach { names += it.locs }
        shortcuts.forEach { names += it.locs }
        rows("pyramid/pyramid.tsv").forEach { names += it[1] }
        rows("brimhaven/brimhaven.tsv").filter { it[0] != "trap" }.forEach { names += it[1] }
        return names
    }

    fun tile(text: String): Tile? {
        if (text == "-") return null
        val p = text.split(',')
        return Tile(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toInt())
    }

    fun rows(resource: String): List<List<String>> {
        val stream = checkNotNull(Agility::class.java.getResourceAsStream(resource)) { "No resource $resource" }
        return stream.bufferedReader().useLines { lines ->
            lines
                .map { it.trimEnd() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .toList()
        }
    }

    /** "Walkable" as the engine sees it: zone allocated and no BLOCK_WALK / LOC on the tile. */
    fun blockedFlags(collision: CollisionFlagMap, coords: CoordGrid): String? {
        if (!collision.isZoneAllocated(coords.x, coords.z, coords.level)) return "no zone"
        val flags = collision[coords.x, coords.z, coords.level]
        val names = ArrayList<String>()
        if (flags and CollisionFlag.BLOCK_WALK != 0) names += "BLOCK_WALK (no floor / blocked floor)"
        if (flags and CollisionFlag.LOC != 0) names += "LOC"
        return if (names.isEmpty()) null else "flags=0x${flags.toString(16)} ${names.joinToString("+")}"
    }

    val repoRoot: File by lazy {
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "content/areas").isDirectory }
            ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }

    private fun markTile(cell: String): CoordGrid? {
        if (cell == "-") return null
        val (x, z, level) = cell.split(',').map { it.trim().toInt() }
        return CoordGrid(x, z, level)
    }
}
