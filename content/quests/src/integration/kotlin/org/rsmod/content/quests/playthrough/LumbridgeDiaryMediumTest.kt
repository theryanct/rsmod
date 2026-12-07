package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid

/**
 * Lumbridge & Draynor Medium (world 2026-12-07): the new hooks set exactly their Quest Helper bit
 * (LumbridgeMedium: bits 13-24 of `lumb_dray_achievement_diary`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LumbridgeDiaryMediumTest {
    private fun GameTestState.task(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, Runecraft::class, DiaryTabScript::class,
                block = block,
            )
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("Lumbridge task varps") { p ->
            assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
    }

    /** A binding necklace makes every bind succeed (no 50% roll). */
    private fun PlaythroughBuilder.lavaKit(talisman: String, rune: String) {
        setLevel("runecrafting", 23)
        give("magic_emerald_necklace")
        wear("magic_emerald_necklace")
        give(talisman)
        give("blankrune_high", 5)
        give(rune, 5)
    }

    @Test
    fun GameTestState.`24 crafting lava runes at the fire altar`() = task {
        lavaKit("earth_talisman", "earthrune")
        standAt(FIRE_ALTAR_ARRIVAL, teleport = true)
        useOnLoc("earth_talisman", "fire_altar", near = FIRE_ALTAR, radius = 4)
        idle(2)
        expectCarrying("lavarune")
        expectBits(1L shl 24)
        expectVarbit("lumbridge_med_count", 1)
    }

    @Test
    fun GameTestState.`lava runes made at the earth altar set nothing`() = task {
        lavaKit("fire_talisman", "firerune")
        standAt(EARTH_ALTAR_ARRIVAL, teleport = true)
        useOnLoc("fire_talisman", "earth_altar", near = EARTH_ALTAR, radius = 4)
        idle(2)
        expectCarrying("lavarune")
        expectBits(0L)
    }

    private companion object {
        val FIRE_ALTAR = CoordGrid(2585, 4838, 0)
        val FIRE_ALTAR_ARRIVAL = CoordGrid(2577, 4846, 0)
        val EARTH_ALTAR = CoordGrid(2658, 4839, 0)
        val EARTH_ALTAR_ARRIVAL = CoordGrid(2655, 4830, 0)
    }
}
