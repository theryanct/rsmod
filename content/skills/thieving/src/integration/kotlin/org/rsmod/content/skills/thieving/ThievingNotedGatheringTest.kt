package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Smoke test: stall loot (the Food Stall always gives a banana, no random rolls) is noted with
 * "Noted gathering" on and unnoted with it off.
 */
class ThievingNotedGatheringTest {
    @Test
    fun GameTestState.`stall loot is noted with noted gathering on`() =
        runGameTest(Thieving::class) { stealOnce(on = true) }

    @Test
    fun GameTestState.`stall loot is unnoted with noted gathering off`() =
        runGameTest(Thieving::class) { stealOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps stealing onto a note stack with noted gathering on`() =
        runGameTest(Thieving::class) {
            player.setFeature(Feature.NotedGathering, true)
            val stall = setUp()
            val note = objTypes.cert(banana())
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            opStall(stall)
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 10) {
                "ON + full inv + note stack: no banana after 10 ticks; inv=${invDump()}"
            }
            assertEquals(6, player.inv.count(note))
        }

    @Test
    fun GameTestState.`full inventory stops stealing with noted gathering off`() =
        runGameTest(Thieving::class) {
            player.setFeature(Feature.NotedGathering, false)
            val stall = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(banana()), 5)
            opStall(stall)
            advance(ticks = 1)
            assertMessageSent("You don't have enough inventory space.")
        }

    private class Stall(val loc: BoundLocInfo, val op: Int)

    private fun GameTestScope.banana(): UnpackedObjType = firstObjType { it.internalName == "banana" }

    private fun GameTestScope.setUp(): Stall {
        player.setFeature(Feature.AutoRepeatThieving, false)
        val type = findLocTypes { it.internalName == "mm_stall_food" }.first()
        val op =
            type.op.indexOfFirst { it?.lowercase()?.replace('-', ' ')?.trim() == "steal from" } + 1
        assertTrue(op in 1..5) { "mm_stall_food: steal op slot $op" }
        val loc = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(loc.coords.translateX(-1))
        player.clearInv()
        player.stats[stats.thieving] = 99
        val banana = banana()
        assertTrue(objTypes.cert(banana).id != banana.id) { "banana has no noted form" }
        return Stall(loc, op)
    }

    private fun GameTestScope.opStall(stall: Stall) {
        when (stall.op) {
            1 -> player.opLoc1(stall.loc)
            2 -> player.opLoc2(stall.loc)
            3 -> player.opLoc3(stall.loc)
            4 -> player.opLoc4(stall.loc)
            else -> player.opLoc5(stall.loc)
        }
    }

    private fun GameTestScope.stealOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val stall = setUp()
        val banana = banana()
        val note = objTypes.cert(banana)
        opStall(stall)
        advanceUntil({ player.inv.count(banana) + player.inv.count(note) > 0 }, timeoutTicks = 10) {
            "on=$on: no banana after 10 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(banana) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} banana; inv=${invDump()}"
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
