package org.rsmod.api.route

import org.rsmod.map.CoordGrid

/**
 * Per-loc reach overrides (loc-reach-overrides.tsv beside this class): a loc [id] at its exact
 * coords is also reached from the listed tiles. Everything else keeps the engine's reach strategy,
 * so an unlisted decoration behind a wall stays unreachable. Rows are linted by
 * tools/ci/reach_overrides_lint.py (cache name/id/coords, tiles within 3, a cited source).
 */
public object LocReachOverrides {
    private const val RESOURCE = "loc-reach-overrides.tsv"

    /** (loc id, loc coords) -> tiles it may be used from. */
    private val overrides: Map<Pair<Int, CoordGrid>, Set<CoordGrid>> by lazy { load() }

    public fun allows(id: Int, loc: CoordGrid, source: CoordGrid): Boolean =
        overrides[id to loc]?.contains(source) == true

    internal fun load(): Map<Pair<Int, CoordGrid>, Set<CoordGrid>> {
        val text = LocReachOverrides::class.java.getResourceAsStream(RESOURCE)?.bufferedReader()?.readText()
        return text?.let(::parse) ?: emptyMap()
    }

    internal fun parse(text: String): Map<Pair<Int, CoordGrid>, Set<CoordGrid>> =
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.size >= 5 }
            .associate { cols ->
                val id = cols[1].trim().toInt()
                (id to coords(cols[2])) to cols[3].split(';').filter { it.isNotBlank() }.map(::coords).toSet()
            }

    private fun coords(text: String): CoordGrid {
        val (x, z, level) = text.trim().split(',').map { it.trim().toInt() }
        return CoordGrid(x, z, level)
    }
}
