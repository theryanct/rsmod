package org.rsmod.content.generic.locs.transports.test

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * `loc_transports_gated.tsv` rows (tools/travel/transports_to_tsv.py from the Shortest Path
 * plugin's transports.tsv / boats.tsv): each gate kind refuses the move until it holds.
 * - varbit: Lunar Isle's Return Orb (`fremennik_diary_elite_teleport`, 2101,3918 -> 2631,3678)
 *   needs `fremennik_diary_elite_complete`=1 and `fremennik_elite_reward`=1 (both).
 * - item: the Wilderness magic axe hut door (`toollock2` Pick-lock, 3190,3957 -> 3190,3958) needs
 *   a lockpick (obj 1523) held, and 23 Thieving.
 * - fare: Andras's row boat (`slepe_boat` Travel, 3671,3544 -> 3661,3277) takes 10,000 coins
 *   (OSRS Wiki "Andras"); with fewer it stays put and takes nothing.
 * The quest gates are content/quests' QuestGatedTransportsTest (they need its quest registry).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GatedTransportsTest {
    @Test
    fun GameTestState.`the return orb needs both fremennik elite varbits`() =
        runGameTest(TransportFallback::class) {
            val complete = cacheTypes.varbits.types.values.first { it.internalName == "fremennik_diary_elite_complete" }
            val reward = cacheTypes.varbits.types.values.first { it.internalName == "fremennik_elite_reward" }
            setUp(ORB_FROM, ORB_TO)
            player.setVarBit(complete, 1)
            assertRefused("fremennik_diary_elite_teleport", "Teleport", ORB_FROM)
            player.setVarBit(reward, 1)
            assertMoves("fremennik_diary_elite_teleport", "Teleport", ORB_FROM, ORB_TO)
        }

    @Test
    fun GameTestState.`the axe hut door needs a held lockpick`() =
        runGameTest(TransportFallback::class) {
            setUp(HUT_FROM, HUT_TO)
            player.setBaseLevel(stats.thieving, 23)
            player.setCurrentLevel(stats.thieving, 23)
            assertRefused("toollock2", "Pick-lock", HUT_FROM)
            player.inv[0] = InvObj(obj("lockpick"))
            assertMoves("toollock2", "Pick-lock", HUT_FROM, HUT_TO)
            assertEquals(1, player.inv.count(obj("lockpick")), "the lockpick is a requirement, not taken")
        }

    @Test
    fun GameTestState.`the slepe row boat takes its 10000 coin fare`() =
        runGameTest(TransportFallback::class) {
            val coins = obj("coins")
            setUp(SLEPE_FROM, SLEPE_TO)
            player.inv[0] = InvObj(coins, FARE - 1)
            assertRefused("slepe_boat", "Travel", SLEPE_FROM)
            assertEquals(FARE - 1, player.inv.count(coins), "a refused trip takes no coins")
            player.inv[0] = InvObj(coins, FARE + 5)
            assertMoves("slepe_boat", "Travel", SLEPE_FROM, SLEPE_TO)
            assertEquals(5, player.inv.count(coins), "the fare is taken")
        }

    private fun GameTestScope.setUp(from: CoordGrid, to: CoordGrid) {
        allocZoneCollision(from)
        allocZoneCollision(from.translateX(1))
        allocZoneCollision(to)
        player.clearInv()
    }

    /** Places [name] one tile east of [from] (the row's origin) and uses [op] from [from]. */
    private fun GameTestScope.use(name: String, op: String, from: CoordGrid) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..3) { "$name has no '$op' op (ops=${type.op.toList()})" }
        val at = from.translateX(1)
        val loc = findLocs(at).firstOrNull { it.id == type.id }?.let { BoundLocInfo(it, type) }
            ?: placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(from)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
    }

    private fun GameTestScope.assertMoves(name: String, op: String, from: CoordGrid, to: CoordGrid) {
        use(name, op, from)
        advanceUntil({ player.coords == to }, timeoutTicks = 10) { "$name '$op' from $from: at ${player.coords}, not $to" }
    }

    private fun GameTestScope.assertRefused(name: String, op: String, from: CoordGrid) {
        use(name, op, from)
        advance(ticks = 6)
        assertEquals(from, player.coords, "$name '$op' moved the player before its gate held")
    }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private companion object {
        val ORB_FROM = CoordGrid(2101, 3918, 0)
        val ORB_TO = CoordGrid(2631, 3678, 0)
        val HUT_FROM = CoordGrid(3190, 3957, 0)
        val HUT_TO = CoordGrid(3190, 3958, 0)
        val SLEPE_FROM = CoordGrid(3671, 3544, 0)
        val SLEPE_TO = CoordGrid(3661, 3277, 0)
        const val FARE = 10000
    }
}
