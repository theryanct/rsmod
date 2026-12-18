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
 * Al Kharid Palace window shortcut (theryanct/rsmod-backlog#1043; Wiki "Big window" / "Broken wall
 * (Al Kharid)": 70 Agility, Prince Ali Rescue; sides from Shortest Path 3295,3157 <-> 3295,3159):
 * the broken wall is climbed in from the south and the big window entered out from the north; it is
 * refused without the quest or below 70 Agility; the western big window (Wiki pin 3290,3158) only
 * gives its line and never moves the player. Locs are placed at an angle whose force-approach flags
 * leave the player's side open (as AgilityCrossingTest), on a cleared floor.
 */
class PalaceWindowShortcutTest {
    @Test
    fun GameTestState.`palace window shortcut crosses both ways with the requirements met`() {
        val map = collision
        val prince = princeVarp()
        runGameTest(Agility::class) {
            setUp(map, prince, agility = 70, questDone = true)
            player.teleport(OUTSIDE)
            advance()
            val wall = place("kharid_poshwall_topless", EAST_WINDOW, approach = SOUTH)
            opAgility(wall)
            val inMessages = waitUntil { player.coords == INSIDE && isIdle() }
            check(player.coords == INSIDE) { "Broken wall: ended on ${player.coords}, not $INSIDE ($inMessages)" }
        }
        // Back out through the window in a fresh world (CI 49346124406: a window placed on the
        // deleted wall's tile in the same run never received the op). Placed as the real map has
        // it (ShortcutBindingsTest log: 3295,3158 shape 0 angle 1).
        runGameTest(Agility::class) {
            setUp(map, prince, agility = 70, questDone = true)
            player.teleport(INSIDE)
            advance()
            val type = locTypes[AgilityLocs.byName.getValue("kharid_bigwindow")]
            val window = placeMapLoc(EAST_WINDOW, type, LocShape.WallStraight, LocAngle.North)
            opAgility(window)
            val outMessages = waitUntil { player.coords == OUTSIDE && isIdle() }
            check(player.coords == OUTSIDE) { "Big window: ended on ${player.coords}, not $OUTSIDE ($outMessages)" }
        }
    }

    @Test
    fun GameTestState.`palace window shortcut is refused without prince ali rescue`() {
        val map = collision
        val prince = princeVarp()
        runGameTest(Agility::class) {
            setUp(map, prince, agility = 99, questDone = false)
            player.teleport(OUTSIDE)
            advance()
            opAgility(place("kharid_poshwall_topless", EAST_WINDOW, approach = SOUTH))
            val messages = waitUntil { false }
            check(messages.any { it == "You need to complete Prince Ali Rescue to use this shortcut." }) {
                "No quest refusal: $messages"
            }
            check(player.coords == OUTSIDE) { "Moved to ${player.coords} without the quest" }
        }
    }

    @Test
    fun GameTestState.`palace window shortcut is refused below 70 agility`() {
        val map = collision
        val prince = princeVarp()
        runGameTest(Agility::class) {
            setUp(map, prince, agility = 69, questDone = true)
            player.teleport(INSIDE)
            advance()
            opAgility(place("kharid_bigwindow", EAST_WINDOW, approach = NORTH))
            val messages = waitUntil { false }
            check(messages.any { it == "You need an Agility level of 70 to use this shortcut." }) {
                "No level refusal: $messages"
            }
            check(player.coords == INSIDE) { "Moved to ${player.coords} at 69 Agility" }
        }
    }

    @Test
    fun GameTestState.`western palace window gives the broken wall line and does not move the player`() {
        val map = collision
        val prince = princeVarp()
        runGameTest(Agility::class) {
            setUp(map, prince, agility = 99, questDone = true)
            val start = CoordGrid(3290, 3159, 0)
            player.teleport(start)
            advance()
            opAgility(place("kharid_bigwindow", WEST_WINDOW, approach = NORTH))
            val messages = waitUntil { false }
            check(messages.any { it == "The broken wall beyond the other window would be easier to climb." }) {
                "No western window line: $messages"
            }
            check(player.coords == start) { "The western window moved the player to ${player.coords}" }
        }
    }

    /**
     * Prince Ali Rescue's varp by name from the cache (the quests module isn't on this source set's
     * classpath; AgilityQuestVarps only holds the varps agility.tsv gates on).
     */
    private fun GameTestState.princeVarp(): VarpType =
        cacheTypes.varps.values.first { it.internalName == "princequest" }

    private fun GameTestScope.setUp(map: CollisionFlagMap, prince: VarpType, agility: Int, questDone: Boolean) {
        // The real palace wall flags would decide the approach; these tests are about the shortcut.
        for (x in 3285..3300) {
            for (z in 3154..3162) {
                map.allocateIfAbsent(x, z, 0)
                map[x, z, 0] = 0
            }
        }
        player.stats[stats.agility] = agility
        player.setVarp(prince, if (questDone) PRINCE_ALI_COMPLETE else 0)
    }

    /** Places [name] on [at] at the first angle whose force-approach flags leave [approach] open. */
    private fun GameTestScope.place(name: String, at: CoordGrid, approach: Int): BoundLocInfo {
        val type = locTypes[AgilityLocs.byName.getValue(name)]
        val angle = LocAngle.entries.first { (rotate(it.id, type.forceApproachFlags) and approach) == 0 }
        println("PALACE place $name ${type.width}x${type.length} approach=${type.forceApproachFlags} angle=$angle at $at")
        return placeMapLoc(at, type, angle = angle)
    }

    /** Same as routefinder Rotations.rotate(angle, blockAccessFlags). */
    private fun rotate(angle: Int, blockAccessFlags: Int): Int {
        val flags = blockAccessFlags and 0xF
        return if (angle == 0) flags else ((flags shl angle) and 0xF) or (flags shr (4 - angle))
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
            println("PALACE tick $tick ${player.coords} mes=$messages")
            if (done()) break
        }
        return messages
    }

    private fun GameTestScope.isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private companion object {
        const val MAX_TICKS = 12
        /** PrinceAliRescue.COMPLETE (the princequest varp's end state). */
        const val PRINCE_ALI_COMPLETE = 110
        /** Shortest Path agility_shortcuts.tsv: Climb Broken wall from here, Enter Big window to here. */
        val OUTSIDE = CoordGrid(3295, 3157, 0)
        val INSIDE = CoordGrid(3295, 3159, 0)
        /** Wiki "Big window" map pins. */
        val EAST_WINDOW = CoordGrid(3295, 3158, 0)
        val WEST_WINDOW = CoordGrid(3290, 3158, 0)
        /** BlockAccessFlag bits. */
        const val NORTH = 0x1
        const val SOUTH = 0x4
    }
}
