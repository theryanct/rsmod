package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid

/**
 * Wiki "Wooden crate" / "Treasure space": the treasure room chest opens, and Search on the open
 * chest hands the stored coins back to the owner.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohTreasureChestTest {
    class Deps @Inject constructor(val resume: ResumePauseButtonHandler)

    @Test
    fun GameTestState.`a treasure chest opens and gives its treasure back`() =
        runInjectedGameTest(Deps::class, null, PohTreasureChest::class) { deps ->
            allocZoneCollision(TILE)
            player.teleport(TILE)
            player.clearInv()
            val coinsVarp = cacheTypes.varps.getValue(TREASURE_COINS_VARP)
            VarPlayerIntMapSetter.set(player, coinsVarp, 1_000)
            advance(ticks = 1)
            val crate = placeMapLoc(TILE.translate(1, 0), loc("poh_treasure_woodencrate"))
            player.opLoc1(crate)
            advance(ticks = 3)
            val open =
                findLoc(crate.coords, loc("poh_treasure_openwoodencrate"))
                    ?: error("the crate didn't open: ${findLocs(crate.coords).toList()}")
            player.opLoc1(BoundLocInfo(open, locTypes[open]))
            advance(ticks = 3)
            // Menu: "Take the treasure (1000 coins).", "Add treasure.", "Close the chest."
            val list = components.menu_list
            client.queue(
                deps.resume,
                ResumePauseButton(CombinedId(list.interfaceId, list.component), 0),
            )
            advance(ticks = 2)
            val coins = cacheTypes.objs.values.first { it.internalName == "coins" }
            assertEquals(1_000, player.inv.count(coins)) {
                "coins taken: ${player.inv.count(coins)}"
            }
            assertTrue(player.vars[coinsVarp] == 0) {
                "chest still holds ${player.vars[coinsVarp]}"
            }
        }

    private fun GameTestState.loc(name: String) =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private companion object {
        val TILE = CoordGrid(0, 50, 50, 10, 10)
        /** poh_treasure_coins (skilling custom varp). */
        const val TREASURE_COINS_VARP = 65596
    }
}
