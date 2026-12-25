package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.map.zone.ZoneKey

/**
 * Every boss spec's stand_ins on a normal start. The live server decodes the whole map first (GameServer.prepareGame:
 * loadMap, GameMapDecoder.decodeAll), then starts the game (startupGame: MainGameProcess.startup publishes
 * GameLifecycle.Startup), and BossArena's onGameStartup swaps each stand-in's `from` at its tile for `into`: a player
 * who walks there finds it without logging in again. This test's booted server is the same prepareGame (the whole
 * map), so each `from` must stand there as the cache places it, or startup would only warn and skip it. A stand-in
 * without `from` is added, not swapped.
 */
class BossStandInsMapTest {
    @Test
    fun GameTestState.`every boss stand-in's loc is on the whole map at startup`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            val byName = cacheTypes.locs.values.associateBy { it.internalName }
            val bad = ArrayList<String>()
            for (row in BossArenas.standInsOf(BossSpecLoader.loadAll())) {
                val from = row.from ?: continue
                val type = byName[from] ?: run { bad += "${row.key}: no loc type '$from'"; null } ?: continue
                if (registry.findAll(ZoneKey.from(row.at)).none { it.id == type.id && it.coords == row.at }) {
                    bad += "${row.key}: no $from (${type.id}) at ${row.at} on the whole map"
                }
            }
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }
}
