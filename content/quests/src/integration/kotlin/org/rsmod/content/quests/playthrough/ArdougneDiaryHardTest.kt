package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.smithing.scripts.Smithing
import org.rsmod.content.skills.thieving.ThievingChests
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ardougne Hard (world 2026-12-07): each hook runs through its real handler and the task varps must
 * then hold exactly that Quest Helper bit (ArdougneHard: bits 26-31, then 32-37 in the second varp).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArdougneDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Ardougne task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Ardougne), "bits")
        }
        expectVarbit("ardougne_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Ardougne task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Ardougne), "bits")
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
    fun GameTestState.`27 entering the magic guild`() = task(TransportFallback::class) {
        setLevel("magic", 66)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("magicguild_door_r", "Open", near = GUILD_OUTSIDE, radius = 1, from = GUILD_OUTSIDE)
        idle(3)
        expectNear(GUILD_INSIDE, 0)
        expectOnlyBit(27)
    }

    @Test
    fun GameTestState.`leaving the magic guild is not entering it`() = task(TransportFallback::class) {
        setLevel("magic", 66)
        standAt(GUILD_INSIDE, teleport = true)
        locOp("magicguild_door_r", "Open", near = GUILD_INSIDE, radius = 1, from = GUILD_INSIDE)
        idle(3)
        expectNear(GUILD_OUTSIDE, 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`28 stealing from an ardougne castle chest`() = task(ThievingChests::class) {
        setLevel("thieving", 72)
        standAt(CASTLE_CHEST.translateX(-1), teleport = true)
        locOp("trapchest5", "Search for traps", near = CASTLE_CHEST, radius = 2)
        idle(4)
        expectOnlyBit(28)
    }

    @Test
    fun GameTestState.`36 a dragon sq shield on a west ardougne anvil`() = task(Smithing::class) {
        setLevel("smithing", 60)
        give("hammer")
        give("dragonshield_a")
        give("dragonshield_b")
        standAt(WEST_ARDY_ANVIL.translateZ(-1), teleport = true)
        useOnLoc("dragonshield_a", "anvil", near = WEST_ARDY_ANVIL, radius = 2)
        idle(8)
        expectCarrying("dragon_sq_shield")
        expectNotCarrying("dragonshield_a")
        expectOnlyBit(36)
    }

    @Test
    fun GameTestState.`a dragon sq shield needs 60 smithing`() = task(Smithing::class) {
        setLevel("smithing", 59)
        give("hammer")
        give("dragonshield_a")
        give("dragonshield_b")
        standAt(WEST_ARDY_ANVIL.translateZ(-1), teleport = true)
        useOnLoc("dragonshield_a", "anvil", near = WEST_ARDY_ANVIL, radius = 2, expectDialogue = true)
        idle(3)
        expectCarrying("dragonshield_a")
        expectNoBits()
    }

    private companion object {
        /** The Magic Guild doors (loc_transports.tsv 1732/1733: 2584 outside, 2585 inside). */
        val GUILD_OUTSIDE = CoordGrid(2584, 3087, 0)
        val GUILD_INSIDE = CoordGrid(2585, 3087, 0)
        /** An Ardougne Castle chest (Wiki map 2588,3291 plane 1). */
        val CASTLE_CHEST = CoordGrid(2588, 3291, 1)
        /** A West Ardougne anvil (cache map). */
        val WEST_ARDY_ANVIL = CoordGrid(2499, 3332, 0)
    }
}
