package org.rsmod.content.other.teleportjewellery

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Construction P2a utilities (Wiki "Jewellery box"): every box variant's "Teleport Menu" is bound
 * and opens the jewellery menu (the chatmenu), and each tier offers its own jewellery.
 */
@Execution(ExecutionMode.SAME_THREAD)
class JewelleryBoxTest {
    @Test
    fun GameTestState.`every jewellery box variant's Teleport Menu is bound`() =
        runGameTest(JewelleryBoxScript::class) {
            val problems = mutableListOf<String>()
            for (name in BOXES) {
                val box = loc(name)
                val variants = listOf(box.id) + box.multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }
                for (id in variants.distinct()) {
                    val type = cacheTypes.locs.types[id] ?: continue
                    val op = type.op.indexOfFirst { it.equals("Teleport Menu", ignoreCase = true) } + 1
                    if (op == 0) continue
                    if (!eventBus.contains(locOp(op), type.id.toLong())) problems += "${type.internalName} op$op"
                }
            }
            assertTrue(problems.isEmpty()) { "Unbound jewellery box Teleport Menu ops: $problems" }
        }

    /** The mounted glory's four destination ops and every amulet mount variant's op 1 are bound. */
    @Test
    fun GameTestState.`mounted glory and amulet mounts teleport`() =
        runGameTest(JewelleryBoxScript::class) {
            val problems = mutableListOf<String>()
            val glory = loc("poh_trophy_amuletofglory_4")
            for (op in 1..4) if (!eventBus.contains(locOp(op), glory.id.toLong())) problems += "glory op$op"
            for (name in MOUNT_VARIANTS) {
                if (!eventBus.contains(locOp(1), loc(name).id.toLong())) problems += "$name op1"
            }
            assertTrue(problems.isEmpty()) { "Unbound mount ops: $problems" }
        }

    @Test
    fun GameTestState.`an ornate jewellery box opens the jewellery menu`() =
        runGameTest(JewelleryBoxScript::class) {
            allocZoneCollision(TILE)
            player.teleport(TILE)
            advance(ticks = 1)
            val box = placeMapLoc(TILE.translate(1, 0), loc("poh_jewellery_box_3"))
            player.opLoc2(box)
            advance(ticks = 4)
            val modal = player.ui.getModalOrNull(components.chatbox_chatmodal)
            assertTrue(modal?.packed == CHATMENU) { "Teleport Menu should open the menu: ${modal?.packed}" }
        }

    private fun GameTestState.loc(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private fun locOp(op: Int): Class<out LocEvents.Op> =
        when (op) {
            1 -> LocEvents.Op1::class.java
            2 -> LocEvents.Op2::class.java
            3 -> LocEvents.Op3::class.java
            4 -> LocEvents.Op4::class.java
            else -> LocEvents.Op5::class.java
        }

    private companion object {
        val BOXES = listOf("poh_jewellery_box_1", "poh_jewellery_box_2", "poh_jewellery_box_3")
        val MOUNT_VARIANTS =
            listOf(
                "poh_amulet_xeric_lookout",
                "poh_amulet_xeric_glade",
                "poh_amulet_xeric_inferno",
                "poh_amulet_xeric_heart",
                "poh_amulet_xeric_honour",
                "poh_amulet_dig_digsite",
                "poh_amulet_dig_fossil",
                "poh_amulet_dig_lithkren",
            )
        const val CHATMENU = 219
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
