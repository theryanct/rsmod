package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * No way through is dead: the travel code skips the "Open" rows of `loc_transports.tsv` and leaves them to
 * the door code, so each of those doors is clicked here for real, with every live script loaded
 * (theryanct/rsmod-backlog#1313: nothing opened the Gnome Stronghold's gate). From at least one of its rows'
 * tiles a door must do something a player sees. It doesn't count when nothing handles the click, the click does
 * nothing, or the door can't be reached. Rows with no such door near them are counted too. Fix such a door
 * (often a `loc_transports_open.tsv` row) or list it in [DEAD] or [NOT_ON_MAP] with the reason. A quest door of
 * `loc_transports_open.tsv` refuses silently here, as its quest isn't done: OpenGatesTest opens those.
 *
 * It can't see: a door without an "Open" row, one that answers but leads nowhere, or a side that stays shut
 * when another side works.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DeadDoorsTest {
    private class Row(val id: Int, val from: CoordGrid, val gated: Boolean)

    @Test
    fun GameTestState.`every door with a travel row does something when it is opened`() {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                val works = HashSet<String>()
                val failed = sortedMapOf<String, MutableList<String>>()
                val missing = sortedSetOf<Int>()
                val questDoors = rows(OPEN_TSV).filter { it.gated }.map { it.id }.toSet()
                var clicked = 0
                check(StrictProblems.install()) { "can't listen for refused and silent clicks" }
                for (row in rows(TSV)) {
                    val loc = nearest(real, row)
                    if (loc == null) {
                        missing += row.id
                        continue
                    }
                    val name = locTypes[loc].internalName
                    session.handle("close")
                    session.handle("tele ${row.from.x} ${row.from.z} ${row.from.level}")
                    // A new runner has heard nothing yet; otherwise the same message twice shows only once.
                    session.handle("quest Desert Treasure I")
                    StrictProblems.lines.clear()
                    StrictProblems.clearDedupe()
                    val said = session.handle("loc $name Open")
                    repeat(3) { advance() }
                    val door = "${row.id} $name at ${loc.coords.x},${loc.coords.z},${loc.coords.level}"
                    val why = problem(said, StrictProblems.lines.toList(), row.id in questDoors)
                    if (why == null) works += door else failed.getOrPut(door) { ArrayList() } += "from ${row.from.x},${row.from.z}: $why"
                    clicked++
                }
                val dead = failed - works
                println("DEAD-DOORS clicked=$clicked work=${works.size} dead=${dead.size} missing=$missing")
                for ((door, why) in failed) println("DEAD-DOORS ${if (door in works) "one side only" else "DEAD"} $door: $why")
                check(clicked >= 300) { "only $clicked doors clicked" }
                val new = dead.filterKeys { it.substringBefore(' ').toInt() !in DEAD }
                check(new.isEmpty()) { "${new.size} doors do nothing:\n" + new.entries.joinToString("\n") { "${it.key}: ${it.value}" } }
                val fixed = DEAD.keys - dead.keys.map { it.substringBefore(' ').toInt() }.toSet()
                check(fixed.isEmpty()) { "no longer dead, take them off the list: $fixed" }
                check(missing == NOT_ON_MAP.keys) { "rows without a door near them: $missing, listed: ${NOT_ON_MAP.keys}" }
            }
        } finally {
            StrictProblems.uninstall()
            PlaythroughMode.strict = strict
        }
    }

    /** Why a click doesn't count as working, or null. A quest door's silent refusal is its answer. */
    private fun problem(said: String, logged: List<String>, questDoor: Boolean): String? =
        when {
            said.startsWith("ERROR") || said.startsWith("FAIL") -> said.lines().first()
            NOTHING in said -> NOTHING
            CANT_REACH in said -> CANT_REACH
            else -> logged.firstOrNull { !(questDoor && it.startsWith("NOOP")) }
        }

    private fun rows(file: String): List<Row> {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream(file)) { "$file not found" }.bufferedReader().use { it.readText() }
        return text.lines().map { it.split('\t') }.filter { it.size >= 9 && it[1] == "Open" }.map { p ->
            Row(p[0].toInt(), CoordGrid(p[2].toInt(), p[3].toInt(), p[4].toInt()), !p.getOrNull(11).isNullOrBlank())
        }
    }

    private fun GameTestScope.nearest(locs: LocRegistry, row: Row): LocInfo? =
        (-8..8 step 8)
            .flatMap { dx -> (-8..8 step 8).map { dz -> ZoneKey.from(row.from.translate(dx, dz)) } }
            .flatMap { locs.findAll(it).toList() }
            .filter { it.id == row.id || locTypes[it].multiLoc.any { child -> child.toInt() == row.id } }
            .filter { it.coords.chebyshevDistance(row.from) <= NEAR }
            .minByOrNull { it.coords.chebyshevDistance(row.from) }

    private companion object {
        const val TSV = "org/rsmod/content/generic/locs/transports/loc_transports.tsv"
        const val OPEN_TSV = "org/rsmod/content/generic/locs/transports/loc_transports_open.tsv"
        const val NOTHING = "Nothing interesting happens."
        const val CANT_REACH = "I can't reach that!"
        const val NEAR = 6

        /** Doors that still do nothing, by loc id, and why. */
        val DEAD = mapOf(22119 to "brain_mon_entrance_door_multi: The Great Brain Robbery isn't built")

        /** Rows whose door doesn't stand near their tile on our map, by loc id, and why. */
        val NOT_ON_MAP = mapOf<Int, String>()
    }
}
