package org.rsmod.content.skills.firemaking.dorgesh.test

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.firemaking.dorgesh.DorgeshLampLocs
import org.rsmod.content.skills.firemaking.dorgesh.DorgeshLampObjs
import org.rsmod.content.skills.firemaking.dorgesh.DorgeshLampVarBits
import org.rsmod.content.skills.firemaking.dorgesh.DorgeshLampVarps
import org.rsmod.content.skills.firemaking.dorgesh.DorgeshLamps
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid

/**
 * Dorgesh-Kaan lamps (Wiki "Light orb", "Lamp (Dorgesh-Kaan)"): Fix with a light orb at 52
 * Crafting and Firemaking gives 500 xp in each, breaks another lamp, and every 50 fixed adds 2,500
 * in each with the batch message. Lamp 0 is placed in an empty square and broken by hand (mask and
 * its `loc4` bit), so the zone hooks never touch it; [DorgeshLamps.drawLamps] is tested on its own.
 */
class DorgeshLampsTest {
    class Deps @Inject constructor(val rng: GameRandom)

    @Test
    fun GameTestState.`fixing a broken lamp uses the orb, gives xp and breaks another`() =
        runInjectedGameTest(Deps::class, null, DorgeshLamps::class) { deps ->
            val lamp = brokenLamp0()
            level(stats.crafting, 52)
            level(stats.firemaking, 52)
            player.inv[0] = InvObj(DorgeshLampObjs.light_orb)
            val crafting = player.statMap.getFineXP(stats.crafting)
            val firemaking = player.statMap.getFineXP(stats.firemaking)

            player.opLoc1(lamp)
            advanceUntil({ player.count(DorgeshLampObjs.light_orb) == 0 }, timeoutTicks = 10)

            assertEquals(5000, player.statMap.getFineXP(stats.crafting) - crafting) // 500 xp.
            assertEquals(5000, player.statMap.getFineXP(stats.firemaking) - firemaking) // 500 xp.
            val mask = DorgeshLamps.brokenMask(player)
            assertEquals(0L, mask and 1L, "lamp 0 still broken")
            assertEquals(1, java.lang.Long.bitCount(mask), "exactly one other lamp breaks")
            assertEquals(1, player.vars[DorgeshLampVarps.total_fixed])

            // Drawn in Dorgesh-Kaan, lamp 0 now shows as working (multivar 0).
            player.teleport(DorgeshLamps.LAMP_COORDS[0])
            DorgeshLamps.drawLamps(player, deps.rng)
            assertEquals(0, player.vars[DorgeshLampVarBits.bulbs[0]])
        }

    @Test
    fun GameTestState.`fixing needs 52 crafting and 52 firemaking`() =
        runGameTest(DorgeshLamps::class) {
            val lamp = brokenLamp0()
            level(stats.crafting, 51)
            level(stats.firemaking, 52)
            player.inv[0] = InvObj(DorgeshLampObjs.light_orb)
            val crafting = player.statMap.getFineXP(stats.crafting)

            player.opLoc1(lamp)
            advance(ticks = 6)

            assertEquals(1, player.count(DorgeshLampObjs.light_orb), "orb used without the level")
            assertEquals(crafting, player.statMap.getFineXP(stats.crafting))
            assertEquals(1L, DorgeshLamps.brokenMask(player), "lamps changed without the level")
            assertEquals(0, player.vars[DorgeshLampVarps.total_fixed])
        }

    @Test
    fun GameTestState.`fixing without a light orb - nothing interesting happens`() =
        runGameTest(DorgeshLamps::class) {
            val lamp = brokenLamp0()
            level(stats.crafting, 52)
            level(stats.firemaking, 52)
            player.clearInv()
            val firemaking = player.statMap.getFineXP(stats.firemaking)

            player.opLoc1(lamp)
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ sent("Nothing interesting happens.") }, timeoutTicks = 10)

            assertEquals(firemaking, player.statMap.getFineXP(stats.firemaking))
            assertEquals(1L, DorgeshLamps.brokenMask(player), "lamps changed without an orb")
            assertEquals(1, player.vars[DorgeshLampVarBits.bulbs[0]], "lamp 0 no longer broken")
        }

    @Test
    fun GameTestState.`the fiftieth lamp gives the batch bonus and message`() =
        runGameTest(DorgeshLamps::class) {
            val lamp = brokenLamp0()
            level(stats.crafting, 52)
            level(stats.firemaking, 52)
            player.inv[0] = InvObj(DorgeshLampObjs.light_orb)
            VarPlayerIntMapSetter.set(player, DorgeshLampVarps.total_fixed, 49)
            val crafting = player.statMap.getFineXP(stats.crafting)
            val firemaking = player.statMap.getFineXP(stats.firemaking)

            player.opLoc1(lamp)
            advanceUntil({ sent(DorgeshLamps.BATCH_MESSAGE) }, timeoutTicks = 10)

            assertEquals(30000, player.statMap.getFineXP(stats.crafting) - crafting) // 500 + 2,500.
            assertEquals(30000, player.statMap.getFineXP(stats.firemaking) - firemaking)
            assertEquals(50, player.vars[DorgeshLampVarps.total_fixed])
        }

    @Test
    fun GameTestState.`a new player gets ten broken lamps, drawn per square and level`() =
        runInjectedGameTest(Deps::class, null, DorgeshLamps::class) { deps ->
            DorgeshLamps.setBrokenMask(player, 0L)
            player.teleport(DorgeshLamps.LAMP_COORDS[0])
            DorgeshLamps.drawLamps(player, deps.rng)
            assertEquals(10, java.lang.Long.bitCount(DorgeshLamps.brokenMask(player)))

            // Lamp 8 (level 1) shares lamp 0's loc4 bit; on level 0 only lamp 0 is drawn.
            assertEquals(DorgeshLampVarBits.bulbs[0].lsb, DorgeshLampVarBits.bulbs[8].lsb)
            assertNotEquals(DorgeshLamps.LAMP_COORDS[0].level, DorgeshLamps.LAMP_COORDS[8].level)
            DorgeshLamps.setBrokenMask(player, 1L shl 8)
            DorgeshLamps.drawLamps(player, deps.rng)
            assertEquals(0, player.vars[DorgeshLampVarBits.bulbs[0]], "lamp 8 drawn on level 0")
            DorgeshLamps.setBrokenMask(player, 1L)
            DorgeshLamps.drawLamps(player, deps.rng)
            assertEquals(1, player.vars[DorgeshLampVarBits.bulbs[0]], "lamp 0 not drawn broken")
        }

    /** Lamp 0 in an empty square with the player beside it, broken: mask bit 0 and its varbit. */
    private fun GameTestScope.brokenLamp0(): BoundLocInfo {
        allocZoneCollision(LAMP)
        val type = findLocTypes { it.internalName == "dorgesh_lamp_0" }.first()
        assertEquals(DorgeshLampLocs.lamps[0].id, type.id)
        val lamp = placeMapLoc(LAMP, type)
        player.teleport(LAMP.translateX(1))
        advance(ticks = 1)
        DorgeshLamps.setBrokenMask(player, 1L)
        VarPlayerIntMapSetter.set(player, DorgeshLampVarBits.bulbs[0], 1)
        return lamp
    }

    private fun GameTestScope.level(stat: StatType, level: Int) {
        player.setBaseLevel(stat, level)
        player.setCurrentLevel(stat, level)
    }

    private fun GameTestScope.sent(text: String): Boolean = runCatching { assertMessageSent(text) }.isSuccess

    private companion object {
        /** An empty map square, so the Dorgesh-Kaan zone hooks never redraw lamp 0. */
        val LAMP = CoordGrid(0, 50, 50, 34, 31)
    }
}
