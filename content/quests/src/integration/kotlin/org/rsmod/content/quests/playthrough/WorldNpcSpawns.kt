package org.rsmod.content.quests.playthrough

import java.io.File
import org.rsmod.map.CoordGrid

/**
 * Every toml npc spawn (`[[spawn]]` entries with `npc` + `coords` in content's toml resources), read once
 * per JVM. These files are what the map packer (MapNpcSpawnCollector) turns into the world's npc
 * spawns; the collector itself needs the builder classpath scan and returns packed ids without
 * file names, so the runner and the sweeps read the same files directly.
 */
internal object WorldNpcSpawns {
    data class Spawn(val file: String, val npc: String, val coords: CoordGrid)

    val repoRoot: File by lazy {
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "content/areas").isDirectory }
            ?: error("No content/areas above ${System.getProperty("user.dir")}")
    }

    val all: List<Spawn> by lazy { read() }

    val byNpc: Map<String, List<Spawn>> by lazy { all.groupBy { it.npc } }

    private fun read(): List<Spawn> {
        val out = ArrayList<Spawn>()
        File(repoRoot, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "/build/" !in it.invariantSeparatorsPath }
            .forEach { file ->
                var npc: String? = null
                for (line in file.readLines()) {
                    if (line.startsWith("[[")) npc = null
                    NPC.find(line)?.let { npc = it.groupValues[1] }
                    val coords = COORDS.find(line)?.groupValues?.get(1) ?: continue
                    val name = npc ?: continue
                    val grid = parse(coords) ?: continue
                    out += Spawn(file.name, name, grid)
                }
            }
        return out
    }

    /** `level_mx_mz_lx_lz` (the toml coords format). */
    fun parse(text: String): CoordGrid? {
        val p = text.split('_').mapNotNull { it.toIntOrNull() }
        if (p.size != 5) return null
        return CoordGrid(p[1] * 64 + p[3], p[2] * 64 + p[4], p[0])
    }

    private val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
    private val COORDS = Regex("""^coords\s*=\s*'([^']+)'""")
}
