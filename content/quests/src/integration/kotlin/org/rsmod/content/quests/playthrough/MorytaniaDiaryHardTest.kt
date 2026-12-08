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
import org.rsmod.content.skills.agility.Agility
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Morytania Hard (QH MorytaniaHard bits 23-30, 33-34). Driven here: the Salve bridge railing (33).
 * Not driven (one-line hooks beside tested ones): the advanced spike chain (agility.tsv, checked by
 * the agility landing / runner sweeps), mahogany on Mos Le'Harmless (the Ape Atoll part-mask
 * pattern), the cave horror kill, the Canifis bittercaps, Piety at the Altar of Nature and the
 * Abandoned Mine mithril. Blocked: the Kharyrll portal (Desert Treasure I, Ancient teleports), the
 * Harmony Island watermelon (no Harmony allotment; The Great Brain Robbery) and Temple Trekking.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MorytaniaDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Morytania task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits")
        }
        expectVarbit("morytania_hard_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`33 the railing to the Salve bridge`() = task(Agility::class) {
        setLevel("agility", 65)
        standAt(RAILING_WEST, teleport = true)
        locOp("morytania_railing_sc_fence_1", "Squeeze-through", near = RAILING, radius = 1, from = RAILING_WEST)
        expectOnlyBit(33)
    }

    private companion object {
        val RAILING = CoordGrid(3424, 3476, 0)
        val RAILING_WEST = CoordGrid(3423, 3476, 0)
    }
}
