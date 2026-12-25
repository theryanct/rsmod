package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Stand-ins for quests that aren't built (quest_stand_ins.tsv), the way boss specs' `stand_ins` do it for a boss's way
 * in: a placed multiloc whose option only shows once an unbuilt quest is far enough along is swapped, for good, for its
 * own child that shows the option, same tile, angle and shape. Every player sees the option and no quest varbit is
 * written. Each row names the quest's backlog issue: it comes out when that quest is built, and the quest's gate returns.
 */
class QuestStandIns
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val rows = rows(locTypes)
        if (rows.isEmpty()) return
        // At startup, and again at each login (a test world, or anything that reset the map, never saw startup); as
        // the bosses' stand-ins (BossArena).
        onGameStartup { for (row in rows) place(row) }
        onPlayerLogin { for (row in rows) place(row) }
    }

    private fun place(row: Row) {
        if (locRepo.findExact(row.at, row.into) != null) return
        val placed = locRepo.findExact(row.at, row.from)
        if (placed == null) {
            logger.warn { "quest_stand_ins.tsv: no ${row.from.internalName} at ${row.at}" }
            return
        }
        locRepo.change(placed, row.into, Int.MAX_VALUE)
    }

    /** One row: the placed multiloc [from] at [at] becomes its child [into] (public for the map test). */
    public data class Row(val from: UnpackedLocType, val into: UnpackedLocType, val at: CoordGrid, val backlog: String)

    public companion object {
        public const val FILE = "quest_stand_ins.tsv"

        /** The rows, checked against the cache: [Row.into] must be one of [Row.from]'s own forms. */
        public fun rows(locTypes: LocTypeList): List<Row> {
            val byName = locTypes.values.associateBy { it.internalName }
            val stream = QuestStandIns::class.java.getResourceAsStream(FILE) ?: error("$FILE missing from resources")
            return stream.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { line ->
                        val p = line.split('\t')
                        check(p.size >= 6) { "$FILE: needs from, into, x, z, level, backlog: $line" }
                        val from = byName[p[0]] ?: error("$FILE: no loc '${p[0]}'")
                        val into = byName[p[1]] ?: error("$FILE: no loc '${p[1]}'")
                        val forms = from.multiLoc.map { it.toInt() and 0xFFFF } + from.multiLocDefault
                        check(into.id in forms) { "$FILE: ${into.internalName} is not a form of ${from.internalName}" }
                        check(p[5].startsWith("rsmod-backlog#")) { "$FILE: ${p[0]} needs its quest's backlog issue: $line" }
                        Row(from, into, CoordGrid(p[2].toInt(), p[3].toInt(), p[4].toInt()), p[5])
                    }
                    .toList()
            }
        }
    }
}
