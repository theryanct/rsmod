package org.rsmod.content.interfaces.ge

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.ui.ifCloseModals
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.interfaces.ge.scripts.GrandExchangeScript
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

class BankCollectTest {
    /**
     * Op-coverage C1 (2026-12-12): "Collect" on bank booths and chests away from the GE did nothing
     * (170 baseline rows). It opens the GE collection box, like Banker op4. Covers a named booth, a
     * nameless multiloc booth parent (only its "Bank" op marks it), a bank chest (the PvP-world
     * chest's shown child) and a coloured name (Bank Camel).
     */
    @Test
    fun GameTestState.`collect on any bank booth or chest opens the collection box`() =
        runGameTest(GrandExchangeScript::class) {
            val names =
                listOf(
                    "fai_varrock_bankbooth",
                    "bankbooth_multi",
                    "castlewars_bankchest",
                    "toa_bank_camel",
                )
            for ((i, name) in names.withIndex()) {
                collectAt(CoordGrid(0, 50, 50, 10 + i * 8, 10), name)
            }
        }

    private fun GameTestScope.collectAt(tile: CoordGrid, name: String) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals("Collect", ignoreCase = true) } + 1
        assertTrue(slot in 1..5, "$name has no Collect op")
        allocZoneCollision(tile)
        val loc = placeMapLoc(tile, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.ifCloseModals(eventBus)
        player.teleport(tile.translateX(-1))
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        var ticks = 0
        while (!player.ui.containsModal(interfaces.ge_collection_box) && ticks < 5) {
            advance(ticks = 1)
            ticks++
        }
        assertModalOpen(interfaces.ge_collection_box)
    }
}
