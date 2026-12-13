package org.rsmod.content.other.trails.stash

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import jakarta.inject.Inject
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.trails.StashScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * Op-coverage C1 (2026-12-12): medium to master STASH units' Build and Search did nothing (176
 * baseline rows); only beginner and easy were scripted. Wiki, STASH: medium takes Construction 42
 * and 2 oak planks; master 88, 2 mahogany planks and a gold leaf (plus 10 nails, hammer, saw).
 */
class StashTiersTest {
    class Deps @Inject constructor(val li: LocInteractions, val lt: LocTypeList)

    @Test
    fun GameTestState.`medium stash builds from oak planks`() =
        runInjectedGameTest(Deps::class, null, StashScript::class) { deps ->
            val unit = place(CoordGrid(0, 45, 45, 10, 10), "hh_medium001")
            tools(level = 42)
            player.inv[3] = InvObj(obj("plank_oak"), 2)
            val li = deps.li
            val t = deps.lt[unit]
            val m = li.multiLoc(unit, t, player.vars)
            println("DIAG2 base=" + unit.id + " w=" + t.width + " l=" + t.length + " multi=" + m?.id + " hasOp=" + li.hasOp(unit, t, player.vars, InteractionOp.Op1) + " opTrig=" + li.opTrigger(player, unit, InteractionOp.Op1) + " busy=" + player.isDelayed + " at=" + player.coords + " loc=" + unit.coords)
            player.opLoc1(unit)
            for (i in 1..4) {
                advance(ticks = 1)
                println("DIAG3 t=" + i + " planks=" + player.inv.count(obj("plank_oak")) + " nails=" + player.inv.count(obj("nails_bronze")) + " xp=" + player.statMap.getXP(stats.construction) + " anim=" + player.pendingSequence + " ev=" + (li.opTrigger(player, unit, InteractionOp.Op1) as org.rsmod.events.SuspendEvent<*>).id)
            }
            assertMessageSent("You build a STASH unit.")
            assertEquals(0, player.inv.count(obj("plank_oak")))
        }

    @Test
    fun GameTestState.`master stash needs a gold leaf`() =
        runGameTest(StashScript::class) {
            val unit = place(CoordGrid(0, 45, 45, 20, 10), "hh_master001")
            tools(level = 88)
            player.inv[3] = InvObj(obj("plank_mahogany"), 2)
            player.opLoc1(unit)
            advance(ticks = 4)
            assertMessageNotSent("You build a STASH unit.")
            player.inv[4] = InvObj(obj("gold_leaf"), 1)
            player.opLoc1(unit)
            advance(ticks = 4)
            assertMessageSent("You build a STASH unit.")
            assertEquals(0, player.inv.count(obj("gold_leaf")))
        }

    /**
     * The four new varps are saved: a stored outfit (bits) survives a logout/login, and a save made
     * before they existed (this fresh character never wrote them) loads them as empty.
     */
    @Test
    fun GameTestState.`stash tiers survive a relog and old saves load empty`() =
        runGameTest(StashScript::class) {
            val varps =
                listOf("medium", "hard", "elite", "master").map { tier ->
                    cacheTypes.varps.values.first { it.internalName == "trail_stash_$tier" }
                }
            relog()
            for (varp in varps) {
                assertEquals(0, player.vars[varp])
            }
            for ((i, varp) in varps.withIndex()) {
                VarPlayerIntMapSetter.set(player, varp, 0b101 shl i)
            }
            relog()
            for ((i, varp) in varps.withIndex()) {
                assertEquals(0b101 shl i, player.vars[varp])
            }
        }

    private fun GameTestScope.tools(level: Int) {
        player.clearInv()
        player.setBaseLevel(stats.construction, level)
        player.setCurrentLevel(stats.construction, level)
        player.inv[0] = InvObj(obj("hammer"))
        player.inv[1] = InvObj(obj("poh_saw"))
        player.inv[2] = InvObj(obj("nails_bronze"), 10)
    }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private fun GameTestScope.place(tile: CoordGrid, name: String): BoundLocInfo {
        val type = findLocTypes { it.internalName == name }.first()
        allocZoneCollision(tile)
        val loc = placeMapLoc(tile, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(tile.translateX(-1))
        return loc
    }
}
