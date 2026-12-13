package org.rsmod.content.other.trails.stash

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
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
    @Test
    fun GameTestState.`medium stash builds from oak planks`() =
        runGameTest(StashScript::class) {
            val unit = place(CoordGrid(0, 45, 45, 10, 10), "hh_medium001")
            tools(level = 42)
            planks("plank_oak")
            build(unit, BUILT)
            assertEquals(0, player.inv.count(obj("plank_oak")))
        }

    @Test
    fun GameTestState.`master stash needs a gold leaf`() =
        runGameTest(StashScript::class) {
            val unit = place(CoordGrid(0, 45, 45, 20, 10), "hh_master001")
            tools(level = 88)
            planks("plank_mahogany")
            build(unit, NEEDS_LEAF)
            assertEquals(2, player.inv.count(obj("plank_mahogany")))
            player.inv[5] = InvObj(obj("gold_leaf"), 1)
            build(unit, BUILT)
            assertEquals(0, player.inv.count(obj("plank_mahogany")))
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

    /** Planks are not stackable: one per slot (3 and 4), or a strict delete finds none. */
    private fun GameTestScope.planks(name: String) {
        player.inv[3] = InvObj(obj(name), 1)
        player.inv[4] = InvObj(obj(name), 1)
    }

    /**
     * Op1 the unit and wait for [text]: [advance] clears captured messages every tick, and the
     * build message comes 2 ticks after the click (anim + delay).
     */
    private fun GameTestScope.build(unit: BoundLocInfo, text: String) {
        player.opLoc1(unit)
        advanceUntil(
            {
                runCatching { assertMessageSent(text) }.isSuccess
            },
            timeoutTicks = 8,
        ) {
            "no message '$text' within 8 ticks"
        }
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

private const val BUILT = "You build a STASH unit."

private const val NEEDS_LEAF =
    "You need 2 mahogany planks, a gold leaf and 10 nails of one metal to build it."
