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
 * the door code, so each of those doors is clicked here for real, with every live script loaded. A door
 * may refuse with a reason; "Nothing interesting happens." means that nothing handles it, as with the Gnome
 * Stronghold's gate (theryanct/rsmod-backlog#1313). Fix such a door (often a `loc_transports_open.tsv` row) or
 * list it in [DEAD] with the reason.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DeadDoorsTest {
    private class Row(val id: Int, val from: CoordGrid)

    @Test
    fun GameTestState.`every door with a travel row does something when it is opened`() {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                val dead = sortedMapOf<Int, String>()
                val broken = ArrayList<String>()
                var clicked = 0
                for (row in rows()) {
                    val loc = nearest(real, row) ?: continue
                    val name = locTypes[loc].internalName
                    session.handle("close")
                    session.handle("tele ${row.from.x} ${row.from.z} ${row.from.level}")
                    // A new runner has heard nothing yet; otherwise the same message twice shows only once.
                    session.handle("quest Desert Treasure I")
                    val said = session.handle("loc $name Open")
                    repeat(3) { advance() }
                    if (said.startsWith("ERROR")) broken += "${row.id} $name from ${row.from}: ${said.lines().first()}"
                    if (NOTHING in said) dead[row.id] = "$name at ${loc.coords} from ${row.from}"
                    clicked++
                }
                println("DEAD-DOORS clicked=$clicked dead=$dead broken=$broken")
                check(clicked >= 300) { "only $clicked doors clicked" }
                check(broken.isEmpty()) { "${broken.size} clicks broke:\n" + broken.joinToString("\n") }
                val new = dead - DEAD.keys
                check(new.isEmpty()) { "${new.size} doors do nothing:\n" + new.entries.joinToString("\n") { "${it.key} ${it.value}" } }
                val fixed = DEAD.keys - dead.keys
                check(fixed.isEmpty()) { "no longer dead, take them off the list: $fixed" }
            }
        } finally {
            PlaythroughMode.strict = strict
        }
    }

    private fun rows(): List<Row> {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream(TSV)) { "$TSV not found" }.bufferedReader().use { it.readText() }
        return text.lines().map { it.split('\t') }.filter { it.size >= 9 && it[1] == "Open" }.map { p ->
            Row(p[0].toInt(), CoordGrid(p[2].toInt(), p[3].toInt(), p[4].toInt()))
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
        const val NOTHING = "Nothing interesting happens."
        const val NEAR = 6

        /** Doors that still do nothing, by loc id, and why. */
        val DEAD = mapOf(22119 to "brain_mon_entrance_door_multi: The Great Brain Robbery isn't built")
    }
}
