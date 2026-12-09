package org.rsmod.content.other.teleportjewellery

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * [AreaBlocks]: default allow. A teleport (the mythical cape's, one of the hooked entry points)
 * works anywhere no block covers, including while some other area is blocked, and does nothing
 * inside a blocked area (Dream Mentor's arena: "You cannot use emergency teleports").
 */
@Execution(ExecutionMode.SAME_THREAD)
class AreaBlocksTest {
    @Test
    fun GameTestState.`a teleport and prayer still work outside every blocked area`() =
        runGameTest(MythicalCapeScript::class) {
            AreaBlocks.register(AreaBlocks.Block("test-elsewhere", teleport = true, prayer = true) { it.coords.x in BLOCK_X })
            player.teleport(OUTSIDE)
            assertFalse(AreaBlocks.prayerBlocked(player)) { "prayer blocked outside the block at ${player.coords}" }
            capeTeleport(cape)
            assertTrue(player.coords.chebyshevDistance(MythicalCapeScript.MYTHS_GUILD) <= 3) {
                "the cape didn't teleport outside the block: at ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`inside a blocked area the teleport does nothing`() =
        runGameTest(MythicalCapeScript::class) {
            AreaBlocks.register(AreaBlocks.Block("test-elsewhere", teleport = true, prayer = true) { it.coords.x in BLOCK_X })
            player.teleport(INSIDE)
            assertTrue(AreaBlocks.prayerBlocked(player)) { "prayer not blocked inside the block" }
            capeTeleport(cape)
            assertTrue(player.coords.chebyshevDistance(INSIDE) <= 1) { "teleported out of a blocked area: at ${player.coords}" }
        }

    private val GameTestState.cape: UnpackedObjType
        get() = cacheTypes.objs.values.first { it.internalName == "mythical_cape" }

    private fun GameTestScope.capeTeleport(cape: UnpackedObjType) {
        val op = cape.iop.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
        assertTrue(op > 0) { "mythical cape has no Teleport op: ${cape.iop.toList()}" }
        player.inv[0] = InvObj(cape.id)
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        advance(ticks = 8)
    }

    private companion object {
        val OUTSIDE = CoordGrid(3222, 3218, 0)
        val INSIDE = CoordGrid(1824, 5150, 2)
        val BLOCK_X = 1810..1840
    }
}
