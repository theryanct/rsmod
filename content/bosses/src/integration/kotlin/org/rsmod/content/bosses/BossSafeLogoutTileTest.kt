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
}
