package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyBook
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ghosts Ahoy's stepping rocks out to the island's chest (strict run 52079445491: step 51 failed TRANSPORT_BROKEN, the
 * walker at 3604,3550 clicked "Jump-To" on the rock under itself, the one nearest the row's origin). The walker now clicks
 * the rock jumped to when one stands under it ([edgeLocAnchor]). A fall lands on the rock, hurt (Wiki "Rock (wrecked
 * ghost ship)"). The walking player has the quest's hitpoints ([GhostsAhoyPlaythroughTest.HITPOINTS]): the test player
 * starts at 1, and one fall killed it (runs 52144698530, 52148036967).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkGhostsAhoyRocksTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /** The row from the failure: 16115 'Jump-To' 3604,3550 -> 3602,3550, a rock on each tile. */
    @Test
    fun `a jump row with a loc under the player looks for the one jumped to`() {
        assertEquals(TO, edgeLocAnchor(FROM, TO, "Jump-To", onOrigin = true), "the rock jumped to")
        // Twin: no loc on the origin (one rock across a gap), and every other op: the loc at hand, as before.
        assertEquals(FROM, edgeLocAnchor(FROM, TO, "Jump-To", onOrigin = false), "no rock under the player")
        assertEquals(FROM, edgeLocAnchor(FROM, TO, "Climb-over", onOrigin = true), "not a jump")
        assertEquals(FROM, edgeLocAnchor(FROM, TO.copy(level = 1), "Jump-To", onOrigin = true), "another level")
    }

    /** Off the gangplank's lower end, strict walking to the island's chest over the rocks, as step 51 does. */
    @Test
    fun GameTestState.`strict - over the stepping rocks to the island's chest`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                setLevel("hitpoints", GhostsAhoyPlaythroughTest.HITPOINTS)
                standAt(ROCKS_SIDE, teleport = true)
                standAt(ISLAND_CHEST_SIDE)
                expectNear(ISLAND_CHEST_SIDE, radius = 1)
            }
        )
    }

    /**
     * Every jump a fall (each roll 1: the fall's 1 in 5, then a 1 hit). Wiki "Rock (wrecked ghost ship)": the player
     * "will fall on their face on the other side, and take a small amount of damage", so the walker still gets across,
     * hurt. Before, a fall left the player where they stood.
     */
    @Test
    fun GameTestState.`strict - a fall on the stepping rocks lands on the rock and hurts`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                setLevel("hitpoints", GhostsAhoyPlaythroughTest.HITPOINTS)
                standAt(ROCKS_SIDE, teleport = true)
                fillRandom(1)
                standAt(ISLAND_CHEST_SIDE)
                clearPins()
                expectNear(ISLAND_CHEST_SIDE, radius = 1)
                server("hurt by the falls, alive") { player ->
                    check(player.hitpoints in 1 until player.baseHitpointsLvl) { "hitpoints ${player.hitpoints}/${player.baseHitpointsLvl}" }
                }
            }
        )
    }

    /**
     * Jump-To on the rock the player stands on: the click's reach steps them off it first (as any loc op), and the jump
     * lands them back on it. Never left off the rocks. Each roll 2: no fall.
     */
    @Test
    fun GameTestState.`jump-to on the rock stood on lands back on it`() {
        var world: org.rsmod.api.testing.scope.GameTestScope? = null
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                setLevel("hitpoints", GhostsAhoyPlaythroughTest.HITPOINTS)
                standAt(ROCKS_SIDE, teleport = true)
                server("onto the rock, as a jump lands") { player -> with(checkNotNull(world)) { player.telejump(FROM) } }
                expectNear(FROM, radius = 0)
                fillRandom(2)
                locOp(ROCK, "Jump-To", near = FROM, radius = 0)
                clearPins()
                expectNear(FROM, radius = 0)
            }
        ) {
            world = this
        }
    }

    private companion object {
        val SCRIPTS = arrayOf<KClass<out PluginScript>>(GhostsAhoy::class, GhostsAhoyBook::class)
        const val ROCK = "ahoy_rock_invisible"
        val FROM = CoordGrid(3604, 3550, 0)
        val TO = CoordGrid(3602, 3550, 0)
        /** GhostsAhoyBook.ROCKS_SIDE and GhostsAhoyPlaythroughTest's ISLAND_CHEST_SIDE. */
        val ROCKS_SIDE = CoordGrid(3605, 3548, 0)
        val ISLAND_CHEST_SIDE = CoordGrid(3606, 3563, 0)
    }
}
