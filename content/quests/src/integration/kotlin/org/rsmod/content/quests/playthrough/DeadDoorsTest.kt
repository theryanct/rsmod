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
 * (theryanct/rsmod-backlog#1313: nothing opened the Gnome Stronghold's gate). From every tile its rows name a
 * door must do something a player sees. It doesn't count when nothing handles the click, the click does nothing,
 * or the door can't be reached. A click that fails is tried once more when every door has swung shut again,
 * because the click from the other side may have left it open. Every row must have its door on our map. Fix
 * a dead door (often a `loc_transports_open.tsv` row) or list it in [DEAD] with the reason. A quest door of
 * `loc_transports_open.tsv` refuses silently here, as its quest isn't done: OpenGatesTest opens those.
 *
 * It can't see: a door without an "Open" row, or one that answers but leads nowhere.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DeadDoorsTest {
    private class Row(val id: Int, val from: CoordGrid, val gated: Boolean)

    private class Click(val row: Row, val loc: LocInfo, val door: String)

    @Test
    fun GameTestState.`every door with a travel row does something when it is opened`() {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                val questDoors = rows(OPEN_TSV).filter { it.gated }.map { it.id }.toSet()
                check(StrictProblems.install()) { "can't listen for refused and silent clicks" }
                val missing = sortedSetOf<Int>()
                val clicks =
                    rows(TSV).mapNotNull { row ->
                        val loc = nearest(real, row)
                        if (loc == null) missing += row.id
                        loc?.let { Click(row, it, "${row.id} ${locTypes[it].internalName} at ${it.coords.x},${it.coords.z},${it.coords.level}") }
                    }
                fun fails(click: Click): String? {
                    val from = click.row.from
                    session.handle("close")
                    session.handle("tele ${from.x} ${from.z} ${from.level}")
                    // A new runner has heard nothing yet; otherwise the same message twice shows only once.
                    session.handle("quest Desert Treasure I")
                    StrictProblems.lines.clear()
                    StrictProblems.clearDedupe()
                    val said = session.handle("loc ${locTypes[click.loc].internalName} Open")
                    repeat(3) { advance() }
                    return problem(said, StrictProblems.lines.toList(), click.row.id in questDoors)
                }
                val again = clicks.filter { fails(it) != null }
                session.handle("close")
                session.handle("tele 3222 3218 0")
                repeat(SHUT_AGAIN) { advance() }
                val dead = sortedMapOf<String, MutableList<String>>()
                for (click in again) {
                    val why = fails(click) ?: continue
                    dead.getOrPut(click.door) { ArrayList() } += "from ${click.row.from.x},${click.row.from.z}: $why"
                }
                println("DEAD-DOORS clicked=${clicks.size} again=${again.size} missing=$missing dead=$dead")
                check(clicks.size >= 300) { "only ${clicks.size} doors clicked" }
                check(missing.isEmpty()) { "rows without a door near them: $missing" }
                val new = dead - DEAD.keys
                check(new.isEmpty()) { "${new.size} doors do nothing:\n" + new.entries.joinToString("\n") { "${it.key}: ${it.value}" } }
                val fixed = DEAD.keys - dead.keys
                check(fixed.isEmpty()) { "no longer dead, take them off the list: $fixed" }
            }
        } finally {
            StrictProblems.uninstall()
            PlaythroughMode.reset()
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
            .filter { loc ->
                val type = locTypes[loc]
                loc.id == row.id ||
                    type.multiLoc.any { it.toInt() == row.id } ||
                    type.multiLocDefault == row.id ||
                    type.internalName in OTHER_NUMBER[row.id].orEmpty()
            }
            .filter { it.coords.chebyshevDistance(row.from) <= NEAR }
            .minByOrNull { it.coords.chebyshevDistance(row.from) }

    private companion object {
        const val TSV = "org/rsmod/content/generic/locs/transports/loc_transports.tsv"
        const val OPEN_TSV = "org/rsmod/content/generic/locs/transports/loc_transports_open.tsv"
        const val NOTHING = "Nothing interesting happens."
        const val CANT_REACH = "I can't reach that!"
        const val NEAR = 6

        /** A door stays open for 500 ticks (DoorConstants.DURATION). */
        const val SHUT_AGAIN = 510

        /** Doors that can't be used, and why. */
        val DEAD =
            mapOf(
                "12350 hundred_lumbridge_doubledoorr at 1868,5323,0" to
                    "Recipe for Disaster's dining room: magic barriers stand before this door and are the way out",
                "22119 brain_mon_entrance_door_multi at 3805,2844,0" to "The Great Brain Robbery isn't built",
            )

        /** Rows whose loc id is another object in our cache, and the doors that stand there. */
        val OTHER_NUMBER =
            mapOf(
                // The strange wall's outer panels open; the middle ones are studied.
                4384 to setOf("horror_far_left_door", "horror_far_right_door"),
                20391 to setOf("sophanem_gate_left", "sophanem_gate_right"),
            )
    }
}
