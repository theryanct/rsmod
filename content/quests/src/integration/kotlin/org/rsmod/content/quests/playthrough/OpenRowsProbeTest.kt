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
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Probe (never merged): clicks "Open" on the real object of every loc_transports.tsv row with that
 * label, with every live script loaded, and prints what happened; then looks for another way on foot
 * into the Gnome Stronghold.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OpenRowsProbeTest {
    private class Row(val id: Int, val from: CoordGrid, val to: CoordGrid)

    @Test
    fun GameTestState.`what Open does on every travel row's object`() {
        val wasStrict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val session = BotSession(this, deps, real, realCollision, File("."))
                repeat(16) { advance() }
                val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
                for (row in rows().sortedBy { if (it.id in SUSPECTS) 0 else 1 }) {
                    val loc = nearest(real, row)
                    if (loc == null) {
                        println("OPEN-ROW ${row.id} ${row.from} NOT-ON-MAP")
                        continue
                    }
                    val type = locTypes[loc]
                    val line =
                        runCatching {
                            session.handle("close")
                            session.handle("tele ${row.from.x} ${row.from.z} ${row.from.level}")
                            val before = route(flags, row.from, row.to)
                            val said = session.handle("loc ${type.internalName} Open").replace('\n', ' ').take(500)
                            repeat(3) { advance() }
                            val at = player.coords
                            val result =
                                when {
                                    before -> "ALREADY-OPEN"
                                    at == row.to -> "ACROSS"
                                    route(flags, at, row.to) -> "OPENED"
                                    at.level != row.from.level || at.chebyshevDistance(row.from) > 12 -> "MOVED"
                                    else -> "SHUT"
                                }
                            "$result at=$at | $said"
                        }.getOrElse { "ERROR ${it::class.simpleName} ${it.message}" }
                    println("OPEN-ROW ${row.id} ${type.internalName} shape=${loc.shapeId} loc=${loc.coords} ${row.from}->${row.to} $line")
                }
            }
        } finally {
            PlaythroughMode.strict = wasStrict
        }
    }

    @Test
    fun GameTestState.`another way on foot into the stronghold`() {
        val real = checkNotNull(realCollision()) { "no real map" }
        val locs = checkNotNull(realMapLocs()) { "no real objects" }
        runGameTest {
            for (doors in listOf(false, true)) {
                val edges = if (doors) doorEdges(locs, this) else emptySet()
                val outside = flood(real, CoordGrid(2461, 3380, 0), edges)
                val inside = flood(real, CoordGrid(2461, 3390, 0), edges)
                println("STRONGHOLD doors=$doors outside=${outside.size} inside=${inside.size} joined=${CoordGrid(2461, 3390, 0) in outside}")
                println("STRONGHOLD doors=$doors inside x=${inside.minOf { it.x }}..${inside.maxOf { it.x }} z=${inside.minOf { it.z }}..${inside.maxOf { it.z }}")
                if (CoordGrid(2461, 3390, 0) in outside) continue
                // Objects with an op that touch both sides: the only other crossings without a floor change.
                for (x in X step 8) for (z in Z step 8) for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) {
                    val type = locTypes[loc]
                    if (type.op.all { it == null }) continue
                    val around = (-3..5).flatMap { dx -> (-3..5).map { dz -> loc.coords.translate(dx, dz) } }
                    if (around.any { it in inside } && around.any { it in outside }) {
                        println("STRONGHOLD doors=$doors CROSSING ${type.internalName} ${loc.coords} shape=${loc.shapeId} ops=${type.op.filterNotNull()}")
                    }
                }
            }
        }
    }

    private fun rows(): List<Row> {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream(TSV)) { "$TSV not found" }.bufferedReader().use { it.readText() }
        return text.lines().map { it.split('\t') }.filter { it.size >= 9 && it[1] == "Open" }.map { p ->
            val n = p.subList(2, 8).map { it.toInt() }
            Row(p[0].toInt(), CoordGrid(n[0], n[1], n[2]), CoordGrid(n[3], n[4], n[5]))
        }
    }

    private fun GameTestScope.nearest(locs: LocRegistry, row: Row): LocInfo? =
        (-8..8 step 8).flatMap { dx -> (-8..8 step 8).map { dz -> ZoneKey.from(row.from.translate(dx, dz)) } }
            .flatMap { locs.findAll(it).toList() }
            .filter { it.id == row.id || locTypes[it].multiLoc.any { child -> child.toInt() == row.id } }
            .filter { it.coords.chebyshevDistance(row.from) <= 6 }
            .minByOrNull { it.coords.chebyshevDistance(row.from) }

    /** A short way on foot (at most [SHORT] steps): a long way round doesn't count as open. */
    private fun route(flags: CollisionFlagMap, from: CoordGrid, to: CoordGrid): Boolean {
        if (from.level != to.level || from.chebyshevDistance(to) > 12) return false
        if (from == to) return true
        val seen = hashSetOf(from)
        var edge = listOf(from)
        val steps = StepValidator(flags)
        repeat(SHORT) {
            edge = edge.flatMap { at -> STEPS.filter { (dx, dz) -> steps.canTravel(at.level, at.x, at.z, dx, dz) }.map { (dx, dz) -> at.translate(dx, dz) } }.filter { seen.add(it) }
            if (to in seen) return true
        }
        return false
    }

    private fun flood(flags: CollisionFlagMap, from: CoordGrid, doors: Set<Pair<CoordGrid, CoordGrid>>): Set<CoordGrid> {
        val steps = StepValidator(flags)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            for ((dx, dz) in STEPS) {
                val to = at.translate(dx, dz)
                if (to.x !in X || to.z !in Z || to in seen) continue
                if (!steps.canTravel(at.level, at.x, at.z, dx, dz) && (at to to) !in doors) continue
                seen += to
                queue += to
            }
        }
        return seen
    }

    /** Both directions across every closed wall-shaped door that the door code opens. */
    private fun doorEdges(locs: LocRegistry, scope: GameTestScope): Set<Pair<CoordGrid, CoordGrid>> {
        val out = HashSet<Pair<CoordGrid, CoordGrid>>()
        for (x in X step 8) for (z in Z step 8) for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) {
            if (loc.shapeId != 0 || scope.locTypes[loc].op.none { it.equals("Open", ignoreCase = true) }) continue
            val (dx, dz) = listOf(-1 to 0, 0 to 1, 1 to 0, 0 to -1)[loc.angleId]
            val other = loc.coords.translate(dx, dz)
            out += loc.coords to other
            out += other to loc.coords
        }
        return out
    }

    private companion object {
        const val TSV = "org/rsmod/content/generic/locs/transports/loc_transports.tsv"
        const val SHORT = 12
        val SUSPECTS = setOf(190, 1967, 1968, 2446, 8738, 8739, 6545, 6547, 6553, 6555, 5056, 5057, 22945)
        val X = 2304..2623
        val Z = 3264..3583
        val STEPS = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to -1, -1 to 1, 1 to 1)
    }
}
