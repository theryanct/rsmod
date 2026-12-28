package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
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

/**
 * The Ourania Altar (Wiki "Ourania Altar"): Craft-rune turns each pure essence into one random
 * rune from the level band's table, at 1.7x the rune's base xp; Eniola
 * opens the bank for 20 runes of one type. The wall crack by the altar (agility.tsv) goes both ways.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OuraniaAltarTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Ourania::class, block = block))

    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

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
     * The wall crack (two diagonal locs, rsmod-backlog#1614): its agility.tsv row lands past the pair, on a
     * tile the real map walks on, and the player walks off it (strict: a real walk), both ways.
     */
    @Test
    fun GameTestState.`the wall crack squeezes through both ways and the player walks on`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Ourania::class, Agility::class) {
                standAt(CRACK_WEST, teleport = true)
                locOp("rc_zmi_dungeon_wall_crack_entrance", "Squeeze-through", near = CRACK_ENTRANCE, radius = 1, from = CRACK_WEST)
                idle(6)
                expectNear(CRACK_EAST, 0, walkable = true)
                standAt(ALTAR_SIDE)
                standAt(CRACK_EAST)
                locOp("rc_zmi_dungeon_wall_crack_entrance_exit", "Squeeze-through", near = CRACK_EXIT, radius = 1, from = CRACK_EAST)
                idle(6)
                expectNear(CRACK_WEST, 0, walkable = true)
                standAt(WEST_STEP)
            }
        )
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
        /** A walkable tile by the west end (CI probe 52326338630). */
        val WEST_STEP = CoordGrid(3052, 5588, 0)
    }
}
