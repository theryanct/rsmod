package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.runecraft.Ourania
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Ourania Altar (Wiki "Ourania Altar"): Craft-rune turns each pure essence into one random
 * rune from the level band's table, at 1.7x the rune's base xp; Eniola
 * opens the bank for 20 runes of one type. The wall crack by the altar (agility.tsv) goes both ways.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OuraniaAltarTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Ourania::class, block = block))

    @Test
    fun GameTestState.`craft-rune turns each pure essence into one rune from the level band`() = run {
        setLevel("runecrafting", 20)
        give("blankrune_high", 10)
        var before = 0
        server("xp before") { before = it.statMap.getFineXP(stats.runecrafting) }
        // Rolls of 0 are below the 20-29 band's soul threshold (8): ten soul runes.
        pinRandom(*IntArray(10) { 0 })
        locOp("rc_zmi_dungeon_cracked_center_altar", "Craft-rune", near = ALTAR, from = ALTAR_SIDE)
        expectNotCarrying("blankrune_high")
        expectCarrying("soulrune", 10)
        server("1.7x soul xp") { p ->
            // 10 x 11 x 1.7 = 187 xp.
            assertEquals(1870, p.statMap.getFineXP(stats.runecrafting) - before)
        }
    }

    @Test
    fun GameTestState.`Eniola banks for twenty runes of one type`() = run {
        give("airrune", 25)
        npcOp("rc_zmi_banker", "Bank", from = ENIOLA_SIDE, expectDialogue = false)
        expectCarrying("airrune", 5)
    }

    /**
     * The wall crack (two diagonal locs, rsmod-backlog#1614): its agility.tsv row lands past the pair, on a tile the
     * real map walks on, and the player can step off it there (one step the real collision allows), both ways. The
     * old row landed between the locs, where no step leads out. Normal mode, the step checked on the real map: a
     * strict walk would put this class on sweeps.tsv.
     */
    @Test
    fun GameTestState.`the wall crack squeezes through both ways and the player can step off`() {
        val real = checkNotNull(realCollision()) { "no real collision" }
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Ourania::class, Agility::class) {
                standAt(CRACK_WEST, teleport = true)
                locOp("rc_zmi_dungeon_wall_crack_entrance", "Squeeze-through", near = CRACK_ENTRANCE, radius = 1, from = CRACK_WEST)
                idle(6)
                expectNear(CRACK_EAST, 0, walkable = true)
                server("a step off the east end") { assertTrue(stepsOff(real, it.coords)) { "no step leads off ${it.coords}" } }
                locOp("rc_zmi_dungeon_wall_crack_entrance_exit", "Squeeze-through", near = CRACK_EXIT, radius = 1, from = CRACK_EAST)
                idle(6)
                expectNear(CRACK_WEST, 0, walkable = true)
                server("a step off the west end") { assertTrue(stepsOff(real, it.coords)) { "no step leads off ${it.coords}" } }
            }
        )
    }

    /** Must-fail of the check above: the old row's two ends, between the locs, have no step off on the real map. */
    @Test
    fun GameTestState.`the old crack ends have no step off`() {
        val real = checkNotNull(realCollision()) { "no real collision" }
        for (old in OLD_ENDS) assertFalse(stepsOff(real, old)) { "a step leads off the old end $old" }
        for (end in listOf(CRACK_WEST, CRACK_EAST)) assertTrue(stepsOff(real, end)) { "no step leads off $end" }
    }

    /** Whether one step (of the eight) from [at] is allowed by the real map's collision. */
    private fun stepsOff(real: CollisionFlagMap, at: CoordGrid): Boolean {
        check(real.isZoneAllocated(at.x, at.z, at.level)) { "the real map has no collision at $at" }
        val steps = StepValidator(real)
        return (-1..1).any { dx -> (-1..1).any { dz -> (dx != 0 || dz != 0) && steps.canTravel(at.level, at.x, at.z, dx, dz) } }
    }

    private companion object {
        val ALTAR = CoordGrid(3059, 5578, 0)
        val ALTAR_SIDE = CoordGrid(3058, 5582, 0)
        val ENIOLA_SIDE = CoordGrid(3015, 5626, 0)
        /** The crack's two locs on the cache map (shape 9) and agility.tsv's ends (the map's walkable tiles). */
        val CRACK_ENTRANCE = CoordGrid(3053, 5587, 0)
        val CRACK_EXIT = CoordGrid(3055, 5586, 0)
        val CRACK_WEST = CoordGrid(3052, 5587, 0)
        val CRACK_EAST = CoordGrid(3056, 5586, 0)
        /** The ends agility.tsv had before #1614 (the player landed between the locs and couldn't leave). */
        val OLD_ENDS = listOf(CoordGrid(3054, 5587, 0), CoordGrid(3054, 5586, 0))
    }
}
