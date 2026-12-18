package org.rsmod.content.skills.agility.test

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.agility.AgilityLocs
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * agility.tsv item-gated rows (cluster 6), on the Catherby grapple rocks (Wiki "Rocks (Catherby)":
 * 32 Agility, 35 Strength, 35 Ranged with a crossbow and a mith grapple, 0 xp, id 17042; Wiki "Mith
 * grapple": "Both items must be equipped"):
 * - with the kit and the levels the grapple lands on the far tile (Shortest Path
 *   agility_shortcuts.tsv 2866,3428 -> 2869,3428) and gives no xp;
 * - without the grapple it refuses silently (no source gives the line): no move, no xp;
 * - below 32 Agility the shortcut gate's usual line refuses;
 * - below 35 Strength it refuses silently.
 * No failure columns (the page gives none). advance() clears captured messages before each tick,
 * so refusals are waited for with advanceUntil.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Cluster6ShortcutsTest {
    @Test
    fun GameTestState.`catherby grapple rocks cross with the kit and give no xp`() =
        runGameTest(Agility::class) {
            setLevels(agility = 32, strength = 35, ranged = 35)
            wearKit(grapple = true)
            player.placeAt(BOTTOM)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            advanceUntil({ player.coords == TOP }, timeoutTicks = 16) { "at ${player.coords}" }
            advance(2)
            assertEquals(TOP, player.coords, "not on the far side")
            assertEquals(0, player.statMap.getFineXP(stats.agility) - xp, "Wiki: 0 xp")
        }

    @Test
    fun GameTestState.`catherby grapple rocks refuse without the grapple`() =
        runGameTest(Agility::class) {
            setLevels(agility = 99, strength = 99, ranged = 99)
            wearKit(grapple = false)
            player.placeAt(BOTTOM)
            val xp = player.statMap.getFineXP(stats.agility)
            player.opLoc1(placeRocks())
            advance(8)
            assertEquals(BOTTOM, player.coords, "crossed without the grapple")
            assertEquals(0, player.statMap.getFineXP(stats.agility) - xp, "xp without the grapple")
        }

    @Test
    fun GameTestState.`catherby grapple rocks refuse below 32 agility`() =
        runGameTest(Agility::class) {
            setLevels(agility = 31, strength = 35, ranged = 35)
            wearKit(grapple = true)
            player.placeAt(BOTTOM)
            player.opLoc1(placeRocks())
            advanceUntil({ LEVEL_REFUSAL in messages() }, timeoutTicks = 8)
            advance(4)
            assertEquals(BOTTOM, player.coords, "crossed without the level")
        }

    @Test
    fun GameTestState.`catherby grapple rocks refuse below 35 strength`() =
        runGameTest(Agility::class) {
            setLevels(agility = 32, strength = 34, ranged = 35)
            wearKit(grapple = true)
            player.placeAt(BOTTOM)
            player.opLoc1(placeRocks())
            advance(8)
            assertEquals(BOTTOM, player.coords, "crossed without the Strength level")
        }

    private fun GameTestScope.setLevels(agility: Int, strength: Int, ranged: Int) {
        player.stats[stats.agility] = agility
        player.stats[stats.strength] = strength
        player.stats[stats.ranged] = ranged
    }

    /** A mithril crossbow in the weapon slot and, if [grapple], the mith grapple as ammo. */
    private fun GameTestScope.wearKit(grapple: Boolean) {
        val crossbow = firstObjType { it.internalName == "xbows_crossbow_mithril" }
        player.worn[Wearpos.RightHand.slot] = InvObj(crossbow, 1)
        if (grapple) {
            val tip = firstObjType { it.internalName == "xbows_grapple_tip_bolt_mithril_rope" }
            player.worn[Wearpos.Quiver.slot] = InvObj(tip, 1)
        }
    }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    /** xbows_rock_hilltop_basic at 2869,3429 (cache map: centrepiece, angle 0). */
    private fun GameTestScope.placeRocks(): BoundLocInfo =
        placeMapLoc(
            ROCKS,
            locTypes[AgilityLocs.byName.getValue("xbows_rock_hilltop_basic")],
            shape = LocShape.CentrepieceStraight,
            angle = LocAngle.West,
        )

    private companion object {
        /** Shortest Path agility_shortcuts.tsv: 17042 2866,3428 -> 2869,3428. */
        val BOTTOM = CoordGrid(2866, 3428, 0)
        val TOP = CoordGrid(2869, 3428, 0)
        val ROCKS = CoordGrid(2869, 3429, 0)
        const val LEVEL_REFUSAL = "You need an Agility level of 32 to use this shortcut."
    }
}
