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
 * - multiloc: the map places the orb's base `fremennik_diary_elite_multi` (Teleport-less); with
 *   `fremennik_diary_elite_complete`=1 the player sees the orb child, whose row applies.
 * - item: the Troll Romance ice tunnel (`trollromance_piste_top` Enter, 2778,3869 -> 2772,10232)
 *   needs a rope (obj 954) held. (TrollRomance binds it in the full server; this checks the gate.)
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
    fun GameTestState.`the placed orb multiloc uses the visible child's row`() =
        runGameTest(TransportFallback::class) {
            val complete = cacheTypes.varbits.types.values.first { it.internalName == "fremennik_diary_elite_complete" }
            val reward = cacheTypes.varbits.types.values.first { it.internalName == "fremennik_elite_reward" }
            val base = findLocTypes { it.internalName == "fremennik_diary_elite_multi" }.first()
            setUp(ORB_FROM, ORB_TO)
            val loc = placeMapLoc(ORB_FROM.translateX(1), base, LocShape.CentrepieceStraight, LocAngle.West)
            // The orb child shows (and has Teleport) once the diary is complete; the reward is unclaimed.
            player.setVarBit(complete, 1)
            player.teleport(ORB_FROM)
            player.opLoc1(loc)
            advance(ticks = 6)
            assertEquals(ORB_FROM, player.coords, "the orb teleported before the elite reward was claimed")
            player.setVarBit(reward, 1)
            player.teleport(ORB_FROM)
            player.opLoc1(loc)
            advanceUntil({ player.coords == ORB_TO }, timeoutTicks = 10) { "orb multiloc: at ${player.coords}, not $ORB_TO" }
        }

    @Test
    fun GameTestState.`the troll romance tunnel needs a held rope`() =
        runGameTest(TransportFallback::class) {
            setUp(TUNNEL_FROM, TUNNEL_TO)
            assertRefused("trollromance_piste_top", "Enter", TUNNEL_FROM)
            player.inv[0] = InvObj(obj("rope"))
            assertMoves("trollromance_piste_top", "Enter", TUNNEL_FROM, TUNNEL_TO)
            assertEquals(1, player.inv.count(obj("rope")), "the rope is a requirement, not taken")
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

    /**
     * TransportRules (moved out of TransportFallback): a gate refuses with nothing said, as before the move. A pin on the
     * move, not a must-fail: it passes on the code before it too, and fails only if the move changed a gate refusal.
     */
    @Test
    fun GameTestState.`a gate refusal says nothing`() =
        runGameTest(TransportFallback::class) {
            setUp(TUNNEL_FROM, TUNNEL_TO)
            use("trollromance_piste_top", "Enter", TUNNEL_FROM)
            repeat(6) {
                advance()
                assertNoMessageSent()
            }
            assertEquals(TUNNEL_FROM, player.coords, "the tunnel moved the player without a rope")
        }

    /**
     * TransportRules: a skill row (loc_transports.tsv 712: the Yanille agility dungeon's Picklock gate, 50 Thieving)
     * refuses below its level with the skill line and stays put, then crosses at the level. A pin on the move as above
     * (a consonant skill: the line's article is "a" here either way).
     */
    @Test
    fun GameTestState.`a skill row refuses below its level with the skill line`() =
        runGameTest(TransportFallback::class) {
            setUp(PICKLOCK_FROM, PICKLOCK_TO)
            player.setBaseLevel(stats.thieving, 49)
            player.setCurrentLevel(stats.thieving, 49)
            use("cave_railings5", "Picklock", PICKLOCK_FROM)
            advanceUntil({ runCatching { assertMessageSent(PICKLOCK_LINE) }.isSuccess }, timeoutTicks = 6) {
                "no \"$PICKLOCK_LINE\" at Thieving 49"
            }
            advance(ticks = 4)
            assertEquals(PICKLOCK_FROM, player.coords, "the gate let a Thieving 49 player through")
            player.setBaseLevel(stats.thieving, 50)
            player.setCurrentLevel(stats.thieving, 50)
            assertMoves("cave_railings5", "Picklock", PICKLOCK_FROM, PICKLOCK_TO)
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
        val TUNNEL_FROM = CoordGrid(2778, 3869, 0)
        val TUNNEL_TO = CoordGrid(2772, 10232, 0)
        val SLEPE_FROM = CoordGrid(3671, 3544, 0)
        val SLEPE_TO = CoordGrid(3661, 3277, 0)
        const val FARE = 10000
        val PICKLOCK_FROM = CoordGrid(2379, 9619, 0)
        val PICKLOCK_TO = CoordGrid(2381, 9619, 0)
        /** The skill line as TransportFallback gave it before TransportRules (StrictWalkTwinsTest quotes it too). */
        const val PICKLOCK_LINE = "You need a Thieving level of 50 to do that."
    }
}
