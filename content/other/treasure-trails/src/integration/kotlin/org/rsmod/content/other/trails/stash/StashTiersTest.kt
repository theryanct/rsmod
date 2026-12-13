package org.rsmod.content.other.trails.stash

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.trails.StashScript
import org.rsmod.content.other.trails.TrailObjs
import org.rsmod.content.other.trails.TrailVarps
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
    @Test
    fun GameTestState.`medium stash builds from oak planks`() =
        runGameTest(StashScript::class) {
            val unit = place(CoordGrid(0, 50, 50, 10, 10), "hh_medium001")
            tools(level = 42)
            player.inv[3] = InvObj(TrailObjs.oak_plank, 2)
            player.opLoc1(unit)
            advance(ticks = 4)
            assertMessageSent("You build a STASH unit.")
            assertEquals(0, player.inv.count(objTypes[TrailObjs.oak_plank]))
        }

    @Test
    fun GameTestState.`master stash needs a gold leaf`() =
        runGameTest(StashScript::class) {
            val unit = place(CoordGrid(0, 50, 50, 20, 10), "hh_master001")
            tools(level = 88)
            player.inv[3] = InvObj(TrailObjs.mahogany_plank, 2)
            player.opLoc1(unit)
            advance(ticks = 4)
            assertMessageNotSent("You build a STASH unit.")
            player.inv[4] = InvObj(TrailObjs.gold_leaf, 1)
            player.opLoc1(unit)
            advance(ticks = 4)
            assertMessageSent("You build a STASH unit.")
            assertEquals(0, player.inv.count(objTypes[TrailObjs.gold_leaf]))
        }

    /**
     * The four new varps are saved: a stored outfit (bits) survives a logout/login, and a save made
     * before they existed (this fresh character never wrote them) loads them as empty.
     */
    @Test
    fun GameTestState.`stash tiers survive a relog and old saves load empty`() =
        runGameTest(StashScript::class) {
            val varps =
                listOf(
                    TrailVarps.stash_medium,
                    TrailVarps.stash_hard,
                    TrailVarps.stash_elite,
                    TrailVarps.stash_master,
                )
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
        player.inv[0] = InvObj(TrailObjs.hammer)
        player.inv[1] = InvObj(TrailObjs.saw)
        player.inv[2] = InvObj(TrailObjs.nails.first(), 10)
    }

    private fun GameTestScope.place(tile: CoordGrid, name: String): BoundLocInfo {
        val type = findLocTypes { it.internalName == name }.first()
        allocZoneCollision(tile)
        val loc = placeMapLoc(tile, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(tile.translateX(-1))
        return loc
    }
}
