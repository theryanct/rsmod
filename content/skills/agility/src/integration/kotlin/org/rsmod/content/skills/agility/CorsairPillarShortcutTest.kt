package org.rsmod.content.skills.agility

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Corsair Cove Dungeon pillar (Wiki "Pillar (Corsair Cove Dungeon)": loc 31809 "Jump-to", 15 Agility, 1.5 xp, Dragon
 * Slayer I; at 1981,8996,1): jumped both ways with 15 Agility and Dragon Slayer I done, refused one stage before the
 * quest's end and refused at 14 Agility. The Wiki's talk with Haris isn't required: Haris isn't built (rsmod-backlog
 * #1577). The pillar is placed as the cache map has it (shape 10, angle West) on a cleared floor; each direction runs in
 * its own world. AgilityShortcutRunnerTest crosses it on the real map.
 */
class CorsairPillarShortcutTest {
    @Test
    fun GameTestState.`the corsair cove pillar is jumped both ways with 15 agility and dragon slayer i`() {
        val map = collision
        val ds1 = ds1Varp()
        for ((from, to) in listOf(SOUTH_SIDE to NORTH_SIDE, NORTH_SIDE to SOUTH_SIDE)) {
            runGameTest(Agility::class) {
                setUp(map, ds1, agility = 15, state = DS1_COMPLETE)
                player.teleport(from)
                advance()
                opAgility(placePillar())
                val messages = waitUntil { player.coords == to && isIdle() }
                check(player.coords == to) { "Pillar from $from: ended on ${player.coords}, not $to ($messages)" }
            }
        }
    }

    @Test
    fun GameTestState.`the corsair cove pillar is refused before dragon slayer i is done`() {
        val map = collision
        val ds1 = ds1Varp()
        runGameTest(Agility::class) {
            setUp(map, ds1, agility = 99, state = DS1_COMPLETE - 1)
            player.teleport(SOUTH_SIDE)
            advance()
            opAgility(placePillar())
            val messages = waitUntil { false }
            check(messages.any { it == "You need to complete Dragon Slayer I to use this shortcut." }) {
                "No quest refusal: $messages"
            }
            check(player.coords == SOUTH_SIDE) { "Moved to ${player.coords} without Dragon Slayer I" }
        }
    }

    @Test
    fun GameTestState.`the corsair cove pillar is refused below 15 agility`() {
        val map = collision
        val ds1 = ds1Varp()
        runGameTest(Agility::class) {
            setUp(map, ds1, agility = 14, state = DS1_COMPLETE)
            player.teleport(NORTH_SIDE)
            advance()
            opAgility(placePillar())
            val messages = waitUntil { false }
            check(messages.any { it == "You need an Agility level of 15 to use this shortcut." }) {
                "No level refusal: $messages"
            }
            check(player.coords == NORTH_SIDE) { "Moved to ${player.coords} at 14 Agility" }
        }
    }

    /** Dragon Slayer I's varp by name from the cache (the quests module isn't on this source set's classpath). */
    private fun GameTestState.ds1Varp(): VarpType = cacheTypes.varps.values.first { it.internalName == "dragonquest" }

    private fun GameTestScope.setUp(map: CollisionFlagMap, ds1: VarpType, agility: Int, state: Int) {
        // The real chasm's flags would decide the approach; these tests are about the shortcut's rules.
        for (x in 1976..1986) {
            for (z in 8990..9003) {
                map.allocateIfAbsent(x, z, 1)
                map[x, z, 1] = 0
            }
        }
        player.stats[stats.agility] = agility
        player.setVarp(ds1, state)
    }

    /** The pillar as the cache map places it: loc 31809, shape 10, angle West. */
    private fun GameTestScope.placePillar(): BoundLocInfo {
        val type = locTypes[AgilityLocs.byName.getValue("ds2_ogre_corsair_dungeon_shortcut")]
        return placeMapLoc(PILLAR, type, LocShape.CentrepieceStraight, LocAngle.West)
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
            println("CORSAIRPILLAR tick $tick ${player.coords} mes=$messages")
            if (done()) break
        }
        return messages
    }

    private fun GameTestScope.isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private companion object {
        const val MAX_TICKS = 12
        /** DragonSlayer.COMPLETE (cache db end state 10). */
        const val DS1_COMPLETE = 10
        /** agility.tsv's sides: the open tiles south and north of the pillar (CI probe 52193643521). */
        val SOUTH_SIDE = CoordGrid(1981, 8994, 1)
        val NORTH_SIDE = CoordGrid(1981, 8999, 1)
        /** Cache map placement of ds2_ogre_corsair_dungeon_shortcut (31809). */
        val PILLAR = CoordGrid(1981, 8996, 1)
    }
}
