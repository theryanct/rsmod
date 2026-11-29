package org.rsmod.content.skills.farming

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
 * Smoke test: weeds raked from a fresh (fully weedy) allotment are noted with "Noted gathering" on
 * and unnoted with it off. Raking has no "too full" stop: with a full inventory and the feature
 * off it keeps raking (xp) but gives no weeds.
 */
class FarmingNotedGatheringTest {
    @Test
    fun GameTestState.`weeds are noted with noted gathering on`() =
        runGameTest(Farming::class) { rakeOnce(on = true) }

    @Test
    fun GameTestState.`weeds are unnoted with noted gathering off`() =
        runGameTest(Farming::class) { rakeOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps raking onto a note stack with noted gathering on`() =
        runGameTest(Farming::class) {
            player.setFeature(Feature.NotedGathering, true)
            val (patch, op) = setUp()
            val note = objTypes.cert(weeds())
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            player.inv[1] = InvObj(rake())
            opPatch(patch, op)
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 30) {
                "ON + full inv + note stack: no weeds after 30 ticks; inv=${invDump()}"
            }
        }

    @Test
    fun GameTestState.`full inventory rakes without weeds with noted gathering off`() =
        runGameTest(Farming::class) {
            player.setFeature(Feature.NotedGathering, false)
            val (patch, op) = setUp()
            val note = objTypes.cert(weeds())
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            player.inv[1] = InvObj(rake())
            val xp = player.statMap.getFineXP(stats.farming)
            opPatch(patch, op)
            advanceUntil({ player.statMap.getFineXP(stats.farming) > xp }, timeoutTicks = 30) {
                "OFF + full inv: no rake xp after 30 ticks; inv=${invDump()}"
            }
            assertTrue(player.inv.count(note) == 5 && player.inv.count(weeds()) == 0) {
                "OFF + full inv: weeds should not be added; inv=${invDump()}"
            }
        }

    private fun GameTestScope.weeds(): UnpackedObjType = firstObjType { it.internalName == "weeds" }

    private fun GameTestScope.rake(): UnpackedObjType = firstObjType { it.internalName == "rake" }

    /** Falador's west allotment, unplanted (state varp 0 = fully weedy). */
    private fun GameTestScope.setUp(): Pair<BoundLocInfo, Int> {
        val base = findLocTypes { it.internalName == "farming_veg_patch_1" }.first()
        // Transmit varbit 0 (no area refresh in the test) shows the first stage loc.
        val child = base.multiLoc.firstOrNull()?.let { locTypes[it.toInt() and 0xFFFF] }
        checkNotNull(child) { "farming_veg_patch_1: no stage loc for transmit 0" }
        val op = child.op.indexOfFirst { it.equals("Rake", ignoreCase = true) } + 1
        assertTrue(op in 1..4) { "${child.internalName}: rake op slot $op" }
        val patch = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), base)
        player.teleport(patch.coords.translateX(-1))
        player.clearInv()
        player.inv[27] = InvObj(rake())
        player.stats[stats.farming] = 1
        val weeds = weeds()
        assertTrue(objTypes.cert(weeds).id != weeds.id) { "weeds has no noted form" }
        return patch to op
    }

    private fun GameTestScope.opPatch(patch: BoundLocInfo, op: Int) {
        when (op) {
            1 -> player.opLoc1(patch)
            2 -> player.opLoc2(patch)
            3 -> player.opLoc3(patch)
            else -> player.opLoc4(patch)
        }
    }

    private fun GameTestScope.rakeOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val (patch, op) = setUp()
        val weeds = weeds()
        val note = objTypes.cert(weeds)
        opPatch(patch, op)
        advanceUntil({ player.inv.count(weeds) + player.inv.count(note) > 0 }, timeoutTicks = 30) {
            "on=$on: no weeds after 30 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(weeds) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} weeds; inv=${invDump()}"
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
