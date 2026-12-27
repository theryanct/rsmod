package org.rsmod.content.other.teleportjewellery

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid

/**
 * [AreaBlocks]: default allow. A teleport (the mythical cape's, one of the hooked entry points)
 * works anywhere no block covers, including while some other area is blocked, and does nothing
 * inside a blocked area (Dream Mentor's arena: "You cannot use emergency teleports"). The player has completed Dragon
 * Slayer II (the cape's own gate once its release is open), so only the block decides.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AreaBlocksTest {
    @Test
    fun GameTestState.`a teleport and prayer still work outside every blocked area`() =
        runGameTest(MythicalCapeScript::class) {
            completedDs2(cacheTypes.varbits)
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
            completedDs2(cacheTypes.varbits)
            AreaBlocks.register(AreaBlocks.Block("test-elsewhere", teleport = true, prayer = true) { it.coords.x in BLOCK_X })
            player.teleport(INSIDE)
            assertTrue(AreaBlocks.prayerBlocked(player)) { "prayer not blocked inside the block" }
            capeTeleport(cape)
            assertTrue(player.coords.chebyshevDistance(INSIDE) <= 1) { "teleported out of a blocked area: at ${player.coords}" }
        }

    /**
     * Dragon Slayer II completed: once its release is open the cape's teleports are only for those who completed it
     * (content/quests QuestEquipRequirements registers MythicalCapeGate; every module's tests boot that module).
     */
    private fun GameTestScope.completedDs2(varbits: VarBitTypeList) {
        VarPlayerIntMapSetter.set(player, varbits.values.first { it.internalName == DS2 }, DS2_COMPLETE)
    }

    /**
     * Wiki "Mythical cape": a Dragon Slayer II reward. With the quest's release open (its default) and QuestGates on, the
     * held Teleport of a player who hasn't completed the quest gives its line and moves nobody (MythicalCapeGate,
     * registered by content/quests QuestEquipRequirements); with ds2 at 215 the same click goes to the Myths' Guild.
     */
    @Test
    fun GameTestState.`without dragon slayer ii the cape's teleport is refused with its line, and after it goes`() =
        runGameTest(MythicalCapeScript::class) {
            player.setFeature(Feature.QuestGates, true)
            player.teleport(OUTSIDE)
            capeTeleport(cape) { assertMessageSent(DS2_TELEPORT_REFUSED) }
            assertTrue(player.coords.chebyshevDistance(OUTSIDE) <= 1) { "refused, the player moved: at ${player.coords}" }
            completedDs2(cacheTypes.varbits)
            capeTeleport(cape)
            assertTrue(player.coords.chebyshevDistance(MythicalCapeScript.MYTHS_GUILD) <= 3) {
                "with the quest done the cape didn't teleport: at ${player.coords}"
            }
        }

    private val GameTestState.cape: UnpackedObjType
        get() = cacheTypes.objs.values.first { it.internalName == "mythical_cape" }

    /** [afterOp] runs as the click lands, before the next tick clears the messages. */
    private fun GameTestScope.capeTeleport(cape: UnpackedObjType, afterOp: () -> Unit = {}) {
        val op = cape.iop.indexOfFirst { it.equals("Teleport", ignoreCase = true) } + 1
        assertTrue(op > 0) { "mythical cape has no Teleport op: ${cape.iop.toList()}" }
        player.inv[0] = InvObj(cape)
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        afterOp()
        advance(ticks = 8)
    }

    private companion object {
        val OUTSIDE = CoordGrid(3222, 3218, 0)
        val INSIDE = CoordGrid(1824, 5150, 2)
        val BLOCK_X = 1810..1840
        /** Dragon Slayer II's quest varbit and its completed state (DragonSlayerII.COMPLETE, content/quests). */
        const val DS2 = "ds2"
        const val DS2_COMPLETE = 215
        /** QuestEquipRequirements.DS2_TELEPORT_MESSAGE (content/quests, which this module can't see). */
        const val DS2_TELEPORT_REFUSED = "You need to complete Dragon Slayer II to use this teleport."
    }
}
