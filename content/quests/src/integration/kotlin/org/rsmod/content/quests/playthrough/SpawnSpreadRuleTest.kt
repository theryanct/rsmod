package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import java.io.File
import kotlin.math.abs
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.server.shared.module.SymbolModule

/**
 * tools/wiki-spawns/spawn_spread.tsv holds spawns moved off another npc's tile, "spread within Wiki
 * area, tile chosen by rule", and duplicate spawns dropped. The Wiki gives an area, not a tile, so
 * the tile comes from a rule, and this test recomputes it on the real map.
 *
 * The rule: lift every moved spawn, then take the moves in file order. Each move gets the nearest
 * tile to the Wiki pin centre (`coords`) within `area` tiles, by Chebyshev distance with ties by x
 * then z. The tile must not be the centre. The npc's whole footprint must be walkable and clear of
 * every other spawn's footprint. The tile must be reachable from the centre on foot. A dropped
 * spawn must not be in any spawn toml.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpawnSpreadRuleTest {
    @Test
    fun GameTestState.`spread spawns sit on the rule's tile and dropped spawns are gone`() = runAdvancedGameTest { advanced ->
        val names = Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        fun size(npc: String): Int {
            val id = names.npcs[npc] ?: error("spawn_spread.tsv: unknown npc $npc")
            return cacheTypes.npcs[id]?.size ?: error("spawn_spread.tsv: npc $npc not in the cache")
        }
        val rows =
            File(WorldNpcSpawns.repoRoot, TABLE).readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
        check(rows.isNotEmpty()) { "no rows in $TABLE" }
        val spawns = WorldNpcSpawns.all
        val present = spawns.map { it.npc to it.coords }.toSet()
        val problems = ArrayList<String>()
        val moves = ArrayList<Triple<String, CoordGrid, Pair<CoordGrid, Int>>>()
        for (p in rows) {
            check(p.size >= 5) { "$TABLE: expected npc, coords, new coords or DROP, area, reason: $p" }
            val from = WorldNpcSpawns.parse(p[1]) ?: error("$TABLE: bad coords ${p[1]}")
            if (p[2] == "DROP") {
                if (p[0] to from in present) problems += "${p[0]}\t${p[1]}\tdropped, but still spawned"
                continue
            }
            val to = WorldNpcSpawns.parse(p[2]) ?: error("$TABLE: bad coords ${p[2]}")
            moves += Triple(p[0], from, to to p[3].toInt())
        }
        // Lift every moved spawn (one row each, at its new tile), then place the moves in file order.
        val lifted = moves.map { (npc, _, t) -> npc to t.first }.toMutableList()
        val taken = HashSet<CoordGrid>()
        for (s in spawns) {
            val key = s.npc to s.coords
            if (lifted.remove(key)) continue
            taken += footprint(s.coords, names.npcs[s.npc]?.let { cacheTypes.npcs[it]?.size } ?: 1)
        }
        lifted.forEach { (npc, c) -> problems += "$npc\t${enc(c)}\tmoved, but no spawn row is on its new tile" }
        val real = advanced.readOnly.collision
        val routes = RouteFinding(real)
        for ((npc, centre, t) in moves) {
            val (to, area) = t
            val size = size(npc)
            val pick =
                (-area..area)
                    .flatMap { dx -> (-area..area).map { dz -> centre.translate(dx, dz) } }
                    .filter { it != centre }
                    .sortedWith(compareBy({ cheb(it, centre) }, { it.x }, { it.z }))
                    .firstOrNull { c ->
                        footprint(c, size).all { walkable(real, it) && it !in taken } && reaches(routes, centre, c)
                    }
            if (pick != null) taken += footprint(pick, size)
            if (pick != to) problems += "$npc\t${enc(centre)}\tat ${enc(to)}, rule picks ${pick?.let(::enc) ?: "no tile"}"
        }
        check(problems.isEmpty()) { "$TABLE disagrees with the rule or the spawn tomls (${problems.size}):\n" + problems.joinToString("\n") }
    }

    private fun footprint(c: CoordGrid, size: Int): List<CoordGrid> =
        (0 until size).flatMap { x -> (0 until size).map { z -> c.translate(x, z) } }

    private fun reaches(routes: RouteFinding, from: CoordGrid, to: CoordGrid): Boolean {
        val route =
            routes.findRoute(
                level = from.level,
                srcX = from.x,
                srcZ = from.z,
                destX = to.x,
                destZ = to.z,
                moveNear = false,
                maxWaypoints = 200,
            )
        if (!route.success) return false
        val end = route.waypoints.lastOrNull() ?: return from == to
        return end.x == to.x && end.z == to.z
    }

    private fun cheb(a: CoordGrid, b: CoordGrid): Int = maxOf(abs(a.x - b.x), abs(a.z - b.z))

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private fun enc(c: CoordGrid): String = "${c.level}_${c.x shr 6}_${c.z shr 6}_${c.x and 63}_${c.z and 63}"

    private companion object {
        const val TABLE = "tools/wiki-spawns/spawn_spread.tsv"
        // Map collision only. BLOCK_NPCS is not used: npcs set it on the tiles they stand on in the
        // test world (BlockWalk), so it would make the rule depend on where npcs are standing. Other
        // spawns are kept out by their footprints instead.
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
