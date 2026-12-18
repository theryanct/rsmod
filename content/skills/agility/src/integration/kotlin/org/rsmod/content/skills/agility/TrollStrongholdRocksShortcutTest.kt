package org.rsmod.content.skills.agility

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Troll Stronghold rocks (theryanct/rsmod-backlog#1042; Wiki "Rocks (Troll Stronghold)": 73 Agility,
 * loc 16464 "Climb", My Arm's Big Adventure "up to receiving Burntmeat's reward of burnt meat" per
 * Mod Ash; sides from Shortest Path 2838,3693 <-> 2844,3693): the rocks are climbed both ways once
 * Burntmeat has handed over the burnt meat (myarm 310), refused one stage earlier (300) and refused
 * below 73 Agility. Both rocks are placed as the cache map has them (2839 and 2843,3693, shape 10
 * angle 0) on a cleared floor; each direction runs in its own world.
 */
class TrollStrongholdRocksShortcutTest {
    @Test
    fun GameTestState.`troll stronghold rocks cross both ways once burntmeat has given the burnt meat`() {
        val map = collision
        val myarm = myarmVarBit()
        runGameTest(Agility::class) {
            setUp(map, myarm, agility = 73, state = MABA_REWARDED)
            player.teleport(WEST_SIDE)
            advance()
            val (west, _) = placeRocks()
            opAgility(west)
            val messages = waitUntil { player.coords == EAST_SIDE && isIdle() }
            check(player.coords == EAST_SIDE) { "West rocks: ended on ${player.coords}, not $EAST_SIDE ($messages)" }
        }
        runGameTest(Agility::class) {
            setUp(map, myarm, agility = 73, state = MABA_REWARDED)
            player.teleport(EAST_SIDE)
            advance()
            val (_, east) = placeRocks()
            opAgility(east)
            val messages = waitUntil { player.coords == WEST_SIDE && isIdle() }
            check(player.coords == WEST_SIDE) { "East rocks: ended on ${player.coords}, not $WEST_SIDE ($messages)" }
        }
    }

    @Test
    fun GameTestState.`troll stronghold rocks are refused before burntmeat's reward`() {
        val map = collision
        val myarm = myarmVarBit()
        runGameTest(Agility::class) {
            setUp(map, myarm, agility = 99, state = MABA_TOLD)
            player.teleport(WEST_SIDE)
            advance()
            val (west, _) = placeRocks()
            opAgility(west)
            val messages = waitUntil { false }
            check(messages.any { it == "You need to complete My Arm's Big Adventure to use this shortcut." }) {
                "No quest refusal: $messages"
            }
            check(player.coords == WEST_SIDE) { "Moved to ${player.coords} at myarm $MABA_TOLD" }
        }
    }

    @Test
    fun GameTestState.`troll stronghold rocks are refused below 73 agility`() {
        val map = collision
        val myarm = myarmVarBit()
        runGameTest(Agility::class) {
            setUp(map, myarm, agility = 72, state = MABA_REWARDED)
            player.teleport(EAST_SIDE)
            advance()
            val (_, east) = placeRocks()
            opAgility(east)
            val messages = waitUntil { false }
            check(messages.any { it == "You need an Agility level of 73 to use this shortcut." }) {
                "No level refusal: $messages"
            }
            check(player.coords == EAST_SIDE) { "Moved to ${player.coords} at 72 Agility" }
        }
    }

    /**
     * My Arm's Big Adventure's varbit by name from the cache (the quests module isn't on this
     * source set's classpath, and AgilityQuestVarBits only holds what agility.tsv gates on).
     */
    private fun GameTestState.myarmVarBit(): VarBitType =
        cacheTypes.varbits.types.values.first { it.internalName == "myarm" }

    private fun GameTestScope.setUp(map: CollisionFlagMap, myarm: VarBitType, agility: Int, state: Int) {
        // The real hillside flags would decide the approach; these tests are about the shortcut.
        for (x in 2834..2848) {
            for (z in 3688..3698) {
                map.allocateIfAbsent(x, z, 0)
                map[x, z, 0] = 0
            }
        }
        player.stats[stats.agility] = agility
        player.setVarBit(myarm, state)
    }

    /** Both rocks as the cache map places them: loc 16464, shape 10, angle 0 (west, east). */
    private fun GameTestScope.placeRocks(): Pair<BoundLocInfo, BoundLocInfo> {
        val type = locTypes[AgilityLocs.byName.getValue("diary_troll_climbingrocks")]
        val west = placeMapLoc(WEST_ROCKS, type, LocShape.CentrepieceStraight, LocAngle.West)
        val east = placeMapLoc(EAST_ROCKS, type, LocShape.CentrepieceStraight, LocAngle.West)
        return west to east
    }

    /** The op Agility binds: the loc type's first non-Examine op. */
    private fun GameTestScope.opAgility(loc: BoundLocInfo) {
        val ops = locTypes[loc].op
        when (ops.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("No op on ${loc.id}: ${ops.toList()}")
        }
    }

    /** Advances up to [MAX_TICKS] ticks (stopping once [done]) and returns every game message. */
    private fun GameTestScope.waitUntil(done: () -> Boolean): List<String> {
        val messages = ArrayList<String>()
        for (tick in 1..MAX_TICKS) {
            advance()
            messages += client.filterIsInstance<MessageGame>().map { it.message }
            println("TROLLROCKS tick $tick ${player.coords} mes=$messages")
            if (done()) break
        }
        return messages
    }

    private fun GameTestScope.isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private companion object {
        const val MAX_TICKS = 12
        /** MyArmsBigAdventure.TOLD (QH 300): Burntmeat has heard the news, no burnt meat yet. */
        const val MABA_TOLD = 300
        /** MyArmsBigAdventure.REWARDED (QH 310): Burntmeat has given his reward of burnt meat. */
        const val MABA_REWARDED = 310
        /** Shortest Path agility_shortcuts.tsv: Climb Rocks 16464 between these tiles. */
        val WEST_SIDE = CoordGrid(2838, 3693, 0)
        val EAST_SIDE = CoordGrid(2844, 3693, 0)
        /** Cache map placements of diary_troll_climbingrocks (16464). */
        val WEST_ROCKS = CoordGrid(2839, 3693, 0)
        val EAST_ROCKS = CoordGrid(2843, 3693, 0)
    }
}
