package org.rsmod.content.generic.locs.transports

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * quest_stand_ins.tsv on a normal start. The live server decodes the whole map first (GameServer.prepareGame:
 * loadMap, GameMapDecoder.decodeAll), then starts the game (startupGame: MainGameProcess.startup publishes
 * GameLifecycle.Startup), and QuestStandIns' onGameStartup swaps each row's [QuestStandIns.Row.from] at its tile for
 * its form: a player who walks there finds the stand-in without logging in again. This test's booted server is the
 * same prepareGame (the whole map), so every row's loc must stand there as placed by the cache, or startup would only
 * warn and skip it. The rope at Weiss is two of them: the rope (33187) and its trail (33188).
 */
class QuestStandInsMapTest {
    @Test
    fun GameTestState.`every stand-in's loc is on the whole map at startup`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            val rows = QuestStandIns.rows(cacheTypes.locs)
            val bad =
                rows.filterNot { row -> registry.findAll(ZoneKey.from(row.at)).any { it.id == row.from.id && it.coords == row.at } }
                    .map { "${row(it)}: no ${it.from.internalName} (${it.from.id}) there on the whole map" }
            check(bad.isEmpty()) { bad.joinToString("\n") }
            for ((into, at) in ROPE) {
                check(rows.any { it.into.id == into && it.at == at }) { "no stand-in into $into at $at: ${rows.map(::row)}" }
            }
        }

    private fun row(r: QuestStandIns.Row): String = "${r.from.internalName} -> ${r.into.internalName} at ${r.at}"

    private companion object {
        /** Weiss's rope: my2arm_cliff_shortcut_3_rope (33187) and my2arm_cliff_shortcut_3_ropetrail (33188). */
        val ROPE = listOf(33187 to CoordGrid(2853, 3962, 0), 33188 to CoordGrid(2854, 3962, 0))
    }
}
