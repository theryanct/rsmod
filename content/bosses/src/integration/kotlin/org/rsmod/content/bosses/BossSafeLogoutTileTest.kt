package org.rsmod.content.bosses

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Every spec's `safe_logout` is a tile a player can stand on in the real map (Ryan 2026-12-07:
 * Scorpia's 3233,10325 was in the cave wall south of the exit crevice, so a relog left him stuck
 * and the crevice refused him). Ryan's rule: bosses behind an entrance save a logout outside it,
 * so these are the outer tiles; open-field bosses have none. Checked against the booted server's
 * collision.
 */
class BossSafeLogoutTileTest {
    @Test
    fun GameTestState.`every safe logout tile is walkable in the real map`() =
        runAdvancedGameTest { advanced ->
            val collision = advanced.readOnly.collision
            val bad = ArrayList<String>()
            for (spec in BossSpecLoader.loadAll()) {
                val tile = spec.arena.safeLogout ?: continue
                val area = spec.arena
                val sw = area.southWest
                val ne = area.northEast
                if (sw != null && ne != null && tile.level == sw.level &&
                    tile.x in sw.x..ne.x && tile.z in sw.z..ne.z
                ) {
                    bad += "${spec.key} $tile: inside its own arena (Ryan's rule: outside the entrance)"
                }
                val coords = CoordGrid(tile.x, tile.z, tile.level)
                when {
                    !collision.isZoneValid(coords) -> bad += "${spec.key} $coords: no map loaded"
                    collision[coords.x, coords.z, coords.level] and CollisionFlag.BLOCK_WALK != 0 ->
                        bad += "${spec.key} $coords: blocked"
                }
            }
            assertTrue(bad.isEmpty()) { "safe_logout tiles a player can't stand on: $bad" }
        }

    /**
     * Ryan 12-07: he left Scorpia by the crevice to 3242,3948, logged out there, and came back at the
     * Chaos Elemental's old safe_logout: its arena box covered the crevice. Every outside tile
     * (safe_logout, exit landing, the entrance tiles you click) must be outside every arena.
     */
    @Test
    fun `no arena covers an entrance's outside tiles`() {
        val specs = BossSpecLoader.loadAll()
        val outside = ArrayList<Pair<String, CoordGrid>>()
        for (spec in specs) {
            spec.arena.safeLogout?.let { outside += "${spec.key} safe_logout" to CoordGrid(it.x, it.z, it.level) }
            coord(spec.arena.exit["land"])?.let { outside += "${spec.key} exit" to it }
        }
        for (tile in SCORPIA_CREVICES) outside += "scorpia crevice" to tile
        val bad = ArrayList<String>()
        for ((what, tile) in outside) {
            for (spec in specs) {
                val sw = spec.arena.southWest ?: continue
                val ne = spec.arena.northEast ?: continue
                if (tile.level == sw.level && tile.x in sw.x..ne.x && tile.z in sw.z..ne.z) {
                    bad += "$what $tile is inside ${spec.key}'s arena"
                }
            }
        }
        assertTrue(bad.isEmpty()) { "outside tiles claimed by an arena: $bad" }
    }

    private fun coord(value: Any?): CoordGrid? {
        val list = value as? List<*> ?: return null
        val n = list.map { (it as? Number)?.toInt() ?: return null }
        return CoordGrid(n[0], n[1], n.getOrElse(2) { 0 })
    }

    private companion object {
        /** The surface Cavern/Crevice tiles (loc_transports.tsv, locs 26762/26763). */
        val SCORPIA_CREVICES =
            listOf(
                CoordGrid(3233, 3950, 0),
                CoordGrid(3232, 3950, 0),
                CoordGrid(3242, 3948, 0),
                CoordGrid(3243, 3948, 0),
                CoordGrid(3232, 3938, 0),
                CoordGrid(3233, 3938, 0),
            )
    }
}
