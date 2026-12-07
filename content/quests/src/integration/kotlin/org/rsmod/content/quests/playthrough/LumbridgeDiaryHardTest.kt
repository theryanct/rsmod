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
import org.rsmod.content.other.diaries.MiningHelmetScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Lumbridge & Draynor Hard (world 2026-12-07): each hook runs through its real handler and the
 * task varps must then hold exactly that Quest Helper bit (LumbridgeHard: bits 25-31, then 32-35
 * in the second varp).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LumbridgeDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Lumbridge task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
        expectVarbit("lumbridge_hard_count", 1)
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
    fun GameTestState.`26 squeezing past the zanaris jutting wall`() = task(Agility::class) {
        setLevel("agility", 46)
        setVarp("zanaris", 6)
        standAt(JUTTING_SOUTH, teleport = true)
        locOp("fairy_sc_juttingwall", "Squeeze-past", near = JUTTING_WALL, radius = 1)
        idle(5)
        expectNear(JUTTING_NORTH, 0)
        expectOnlyBit(26)
    }

    @Test
    fun GameTestState.`the jutting wall needs lost city`() = task(Agility::class) {
        setLevel("agility", 46)
        standAt(JUTTING_SOUTH, teleport = true)
        locOp("fairy_sc_juttingwall", "Squeeze-past", near = JUTTING_WALL, radius = 1)
        idle(3)
        expectNear(JUTTING_SOUTH, 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`33 lighting a mining helmet in the castle cellar`() = task(MiningHelmetScript::class) {
        setLevel("firemaking", 65)
        give("tinderbox")
        give("cave_goblin_mining_helmet_unlit")
        standAt(CELLAR, teleport = true)
        useOnHeld("tinderbox", "cave_goblin_mining_helmet_unlit")
        idle(1)
        expectCarrying("cave_goblin_mining_helmet_lit")
        expectOnlyBit(33)
    }

    @Test
    fun GameTestState.`a mining helmet lit above ground sets nothing`() = task(MiningHelmetScript::class) {
        setLevel("firemaking", 65)
        give("tinderbox")
        give("cave_goblin_mining_helmet_unlit")
        standAt(CELLAR_ABOVE, teleport = true)
        useOnHeld("tinderbox", "cave_goblin_mining_helmet_unlit")
        idle(1)
        expectCarrying("cave_goblin_mining_helmet_lit")
        expectNoBits()
    }

    @Test
    fun GameTestState.`34 praying at emir's arena with smite on`() = task(AltarPraying::class) {
        setLevel("prayer", 52)
        setVarbit("prayer_smite", 1)
        standAt(EMIRS_ALTAR.translateZ(-2), teleport = true)
        locOp("altar", "Pray-at", near = EMIRS_ALTAR, radius = 2)
        idle(2)
        expectOnlyBit(34)
    }

    private companion object {
        /** The medium jutting wall (cache map 2400,4403) and its path tiles (agility.tsv). */
        val JUTTING_WALL = CoordGrid(2400, 4403, 0)
        val JUTTING_SOUTH = CoordGrid(2400, 4402, 0)
        val JUTTING_NORTH = CoordGrid(2400, 4404, 0)
        /** Lumbridge Castle cellar (Quest Helper basement zone 3206-3221 x 9613-9626). */
        val CELLAR = CoordGrid(3214, 9620, 0)
        val CELLAR_ABOVE = CoordGrid(3214, 3220, 0)
        /** Emir's Arena altar (cache map). */
        val EMIRS_ALTAR = CoordGrid(3376, 3285, 0)
    }
}
