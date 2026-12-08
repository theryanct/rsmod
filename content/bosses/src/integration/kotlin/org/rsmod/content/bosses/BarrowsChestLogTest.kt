package org.rsmod.content.bosses

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.barrows.BarrowsScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid

/**
 * Ryan (12-07 22:23, P1): the Barrows chest gave him armour that never reached the collection log
 * (the chest added loot with plain invAddOrDrop). Every logged obj the chest gives must log.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsChestLogTest {
    class Deps @Inject constructor(val varBits: VarBitTypeList)

    @Test
    fun GameTestState.`every collection log item the chest gives is logged`() =
        runInjectedGameTest(Deps::class, null, BarrowsScript::class, CollectionLogScript::class) { deps ->
            val chestType = findLocTypes { it.internalName == "barrows_stone_chest_open" }.first()
            allocZoneCollision(CHEST)
            allocZoneCollision(STAND)
            val chest = placeMapLoc(CHEST, chestType)
            val pieces = objTypes.values.filter { PIECE.matches(it.internalName ?: "") }.map { it.id }.toSet()
            val log = player.collectionLog.obtained
            log.clear()
            var piecesSeen = 0
            for (run in 1..RUNS) {
                for (i in player.inv.indices) player.inv[i] = null
                player.teleport(STAND)
                for (name in BROTHERS) varbit(deps, "barrows_killed_$name", 1)
                varbit(deps, "barrows_killed_monster", MAX_POTENTIAL)
                varbit(deps, "barrows_chest_open", 1)
                player.opLoc1(chest)
                advance(ticks = 3)
                val got = player.inv.objs.filterNotNull().map { it.id }.filter { it in pieces }
                for (id in got) assertTrue(log.containsKey(id)) { "run $run: chest gave obj $id, not logged: $log" }
                piecesSeen += got.size
                if (piecesSeen >= 2) break
            }
            assertTrue(piecesSeen > 0) { "no Barrows piece in $RUNS full-potential chests" }
        }

    private fun GameTestScope.varbit(deps: Deps, name: String, value: Int) {
        val type = deps.varBits.values.first { it.internalName == name }
        VarPlayerIntMapSetter.set(player, type, value)
    }

    private companion object {
        val CHEST = CoordGrid(3551, 9695, 0)
        val STAND = CoordGrid(3551, 9694, 0)
        val BROTHERS = listOf("ahrim", "dharok", "guthan", "karil", "torag", "verac")
        val PIECE = Regex("barrows_(ahrim|dharok|guthan|karil|torag|verac)_(head|body|legs|weapon)")
        const val MAX_POTENTIAL = 1012
        const val RUNS = 400
    }
}
