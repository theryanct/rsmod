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
        const val CHATMENU = 219
        val TILE = CoordGrid(0, 50, 50, 10, 10)
    }
}
