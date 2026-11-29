package org.rsmod.content.skills.runecraft

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/** Smoke test: mined rune essence is noted with "Noted gathering" on and unnoted with it off. */
class RunecraftNotedGatheringTest {
    @Test
    fun GameTestState.`essence is noted with noted gathering on`() =
        runGameTest(Runecraft::class) { mineOnce(on = true) }

    @Test
    fun GameTestState.`essence is unnoted with noted gathering off`() =
        runGameTest(Runecraft::class) { mineOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps mining essence onto a note stack with noted gathering on`() =
        runGameTest(Runecraft::class) {
            player.setFeature(Feature.NotedGathering, true)
            val (rock, op) = setUp()
            val note = objTypes.cert(essence())
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            opRock(rock, op)
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 30) {
                "ON + full inv + note stack: no essence after 30 ticks; inv=${invDump()}"
            }
        }

    @Test
    fun GameTestState.`full inventory stops mining essence with noted gathering off`() =
        runGameTest(Runecraft::class) {
            player.setFeature(Feature.NotedGathering, false)
            val (rock, op) = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(essence()), 5)
            opRock(rock, op)
            advance(ticks = 1)
            assertMessageSent("Your inventory is too full to hold any more essence.")
        }

    /** Rune essence (below the pure essence Mining level). */
    private fun GameTestScope.essence(): UnpackedObjType =
        firstObjType { it.internalName == "blankrune" }

    private fun GameTestScope.setUp(): Pair<BoundLocInfo, Int> {
        val type = findLocTypes { it.internalName == "blankrunestone" }.first()
        val op = type.op.indexOfFirst { it == "Mine" } + 1
        assertTrue(op in 1..4) { "blankrunestone: Mine op slot $op" }
        val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(rock.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = 1
        val essence = essence()
        assertTrue(objTypes.cert(essence).id != essence.id) { "blankrune has no noted form" }
        return rock to op
    }

    private fun GameTestScope.opRock(rock: BoundLocInfo, op: Int) {
        when (op) {
            1 -> player.opLoc1(rock)
            2 -> player.opLoc2(rock)
            3 -> player.opLoc3(rock)
            else -> player.opLoc4(rock)
        }
    }

    private fun GameTestScope.mineOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val (rock, op) = setUp()
        val essence = essence()
        val note = objTypes.cert(essence)
        opRock(rock, op)
        advanceUntil({ player.inv.count(essence) + player.inv.count(note) > 0 }, timeoutTicks = 30) {
            "on=$on: no essence after 30 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(essence) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} essence; inv=${invDump()}"
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
