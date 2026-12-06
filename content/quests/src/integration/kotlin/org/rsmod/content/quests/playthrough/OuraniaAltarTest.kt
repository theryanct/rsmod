package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.runecraft.Ourania
import org.rsmod.map.CoordGrid

/**
 * The Ourania Altar (Wiki "Ourania Altar"): Craft-rune turns each pure essence into one random
 * rune from the level band's table, at 1.7x the rune's base xp; the crack leads to the altar; Eniola
 * opens the bank for 20 runes of one type.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OuraniaAltarTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Ourania::class, block = block))

    @Test
    fun GameTestState.`craft-rune turns each pure essence into one rune from the level band`() = run {
        setLevel("runecraft", 20)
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
    fun GameTestState.`the crack leads to the altar and Eniola banks for twenty runes`() = run {
        locOp("rc_zmi_dungeon_wall_crack_entrance", "Squeeze-through", near = CRACK, from = CRACK_PATH_SIDE)
        expectNear(CoordGrid(3056, 5586, 0), radius = 4)
        give("airrune", 25)
        npcOp("rc_zmi_banker", "Bank", from = ENIOLA_SIDE, expectDialogue = false)
        expectCarrying("airrune", 5)
    }

    private companion object {
        val ALTAR = CoordGrid(3059, 5578, 0)
        val ALTAR_SIDE = CoordGrid(3058, 5582, 0)
        val CRACK = CoordGrid(3053, 5587, 0)
        val CRACK_PATH_SIDE = CoordGrid(3051, 5587, 0)
        val ENIOLA_SIDE = CoordGrid(3015, 5626, 0)
    }
}
