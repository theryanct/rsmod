package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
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
import org.rsmod.plugin.scripts.PluginScript

/**
 * Lumbridge & Draynor Elite (QH LumbridgeElite bits 36-41). Driven here: the 140 water runes. Not
 * driven: the magic logs at the Mage Training Arena, the Draynor sewer platebody (smithing
 * interface) and the Wise Old Man quest cape emote (emote tab): one-line hooks beside tested
 * Medium/Hard ones. The Dorgesh-Kaan pair is blocked (Another Slice of H.A.M. backlog).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LumbridgeDiaryEliteTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Lumbridge task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
        expectVarbit("lumbridge_elite_count", 1)
    }

    private fun PlaythroughBuilder.expectBits(vararg bits: Int) {
        server("Lumbridge task varps == QH bits ${bits.toList()}") { p ->
            assertEquals(bits.fold(0L) { acc, b -> acc or (1L shl b) }, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Lumbridge task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`40 140 water runes in one craft`() = task(Runecraft::class) {
        // 76 Runecraft: five water runes per essence (a multiple every 19 levels), 28 essence = 140.
        setLevel("runecrafting", 76)
        give("blankrune_high", 28)
        standAt(WATER_ALTAR, teleport = true)
        locOp("water_altar", "Craft-rune", near = WATER_ALTAR, radius = 12)
        expectCarrying("waterrune", 140)
        // Lumbridge Easy's "Craft some water runes" (bit 4) lands with it.
        expectBits(4, 40)
        expectVarbit("lumbridge_elite_count", 1)
    }

    @Test
    fun GameTestState.`135 water runes set nothing`() = task(Runecraft::class) {
        setLevel("runecrafting", 76)
        give("blankrune_high", 27)
        standAt(WATER_ALTAR, teleport = true)
        locOp("water_altar", "Craft-rune", near = WATER_ALTAR, radius = 12)
        expectCarrying("waterrune", 135)
        expectBits(4) // only the Easy task
        expectVarbit("lumbridge_elite_count", 0)
    }

    private companion object {
        val WATER_ALTAR = CoordGrid(2726, 4832, 0)
    }
}
