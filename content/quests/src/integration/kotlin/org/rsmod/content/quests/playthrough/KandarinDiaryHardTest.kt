package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.other.diaries.KandarinMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kandarin Hard (skilling 2026-12-07): the tasks KandarinHardScript owns run through their real
 * hooks; the region's task varps (Quest Helper KandarinHard: `kandarin_achievement_diary` bits
 * 26-31, `kandarin_achievement_diary2` bits 0-4 = 32-36) must then hold exactly that task's bit.
 * The granite body's purchase (Connad's shop, ShopBoughtEvent) is preset as its step 1; the
 * claim tests set the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KandarinDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kandarin task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
        expectVarbit("kandarin_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Kandarin task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`29 entering the seers' courthouse with piety on`() = task(KandarinHardScript::class) {
        setLevel("prayer", 70)
        setLevel("defence", 70)
        setVarbit("prayer_piety", 1)
        standAt(COURTHOUSE_OUTSIDE, teleport = true)
        locOp("kr_courthouse_double_door_r", "Open", near = COURTHOUSE_DOOR, radius = 2, from = COURTHOUSE_OUTSIDE)
        idle(3)
        expectNear(COURTHOUSE_INSIDE, radius = 0)
        expectOnlyBit(29)
    }

    @Test
    fun GameTestState.`the courthouse without piety lets you in without the task`() = task(KandarinHardScript::class) {
        standAt(COURTHOUSE_OUTSIDE, teleport = true)
        locOp("kr_courthouse_double_door_r", "Open", near = COURTHOUSE_DOOR, radius = 2, from = COURTHOUSE_OUTSIDE)
        idle(3)
        expectNear(COURTHOUSE_INSIDE, radius = 0)
        locOp("kr_courthouse_double_door_r", "Open", near = COURTHOUSE_DOOR, radius = 2, from = COURTHOUSE_INSIDE)
        idle(3)
        expectNear(COURTHOUSE_OUTSIDE, radius = 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`32 the shadow dungeon with a ring of visibility and a shadow hound`() =
        task(KandarinHardScript::class) {
            give("fd_ring_visibility")
            wear("fd_ring_visibility")
            expectVarbit("shadow_realm_visibility", 1)
            standAt(KandarinHardScript.SHADOW_SURFACE_LANDING, teleport = true)
            locOp("fd_shadow_ladder_there", "Climb-down", near = SHADOW_LADDER, radius = 2)
            idle(4)
            expectNear(KandarinHardScript.SHADOW_DUNGEON_LANDING, radius = 0)
            npcKilled("shadow_dog_wild", at = SHADOW_HOUND)
            expectOnlyBit(32)
            locOp("fd_shadowladder", "Climb-up", near = SHADOW_DUNGEON_LADDER, radius = 2)
            idle(4)
            expectNear(KandarinHardScript.SHADOW_SURFACE_LANDING, radius = 0)
        }

    @Test
    fun GameTestState.`the shadow dungeon ladder hides without the ring`() = task(KandarinHardScript::class) {
        expectVarbit("shadow_realm_visibility", 0)
        give("fd_ring_visibility")
        wear("fd_ring_visibility")
        expectVarbit("shadow_realm_visibility", 1)
        unequip("fd_ring_visibility")
        expectVarbit("shadow_realm_visibility", 0)
    }

    @Test
    fun GameTestState.`33 a mithril dragon`() = task(KandarinHardScript::class) {
        npcKilled("brut_mithril_dragon", at = MITHRIL_DRAGON)
        expectOnlyBit(33)
    }

    @Test
    fun GameTestState.`34 a granite body bought from connad then equipped`() = task(KandarinHardScript::class) {
        setLevel("strength", 50)
        setLevel("defence", 50)
        // Step 1 (bought from Connad's shop): counted slot 13 = diary_counts2 bits 20-23.
        setVarp("diary_counts2", 1 shl GRANITE_SHIFT)
        relogHere()
        give("granite_body")
        wear("granite_body")
        expectOnlyBit(34)
    }

    @Test
    fun GameTestState.`a granite body equipped without the purchase sets nothing`() = task(KandarinHardScript::class) {
        setLevel("strength", 50)
        setLevel("defence", 50)
        give("granite_body")
        wear("granite_body")
        server("no granite step") { p ->
            assertEquals(0, AchievementDiaries().progressOf(p, DiaryTask.KandarinGraniteBody), "steps")
        }
        expectNoBits()
    }

    @Test
    fun GameTestState.`the wedge gives kandarin headgear 3 after the medium claim`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class, KandarinHardScript::class) {
            setVarp("kandarin_achievement_diary", ALL_EASY_MEDIUM_HARD1)
            setVarp("kandarin_achievement_diary2", ALL_HARD2)
            setVarbit("kandarin_easy_reward", 1)
            setVarbit("kandarin_medium_reward", 1)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectCarrying("seers_headband_hard")
            expectCarrying("diary_hard_lamp")
            expectVarbit("kandarin_hard_reward", 1)
            relog()
            expectVarbit("kandarin_hard_count", 11)
            expectVarbit("kandarin_diary_hard_complete", 1)
        }

    @Test
    fun GameTestState.`the wedge refuses the hard claim before the medium one`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class, KandarinHardScript::class) {
            setVarp("kandarin_achievement_diary", HARD1)
            setVarp("kandarin_achievement_diary2", ALL_HARD2)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectNotCarrying("seers_headband_hard")
            expectVarbit("kandarin_hard_reward", 0)
        }

    private companion object {
        /** Cache map: kr_courthouse_double_door_l/_r at 2736/2735,3472; the courthouse is south. */
        val COURTHOUSE_DOOR = CoordGrid(2735, 3472, 0)
        val COURTHOUSE_OUTSIDE = CoordGrid(2735, 3472, 0)
        val COURTHOUSE_INSIDE = CoordGrid(2735, 3471, 0)
        /** Cache map: fd_shadowladder1 (surface) and fd_shadowladder (dungeon). */
        val SHADOW_LADDER = CoordGrid(2547, 3421, 0)
        val SHADOW_DUNGEON_LADDER = CoordGrid(2629, 5072, 0)
        /** Wiki "Shadow Hound" LocLine, the first point (kandarin_hard_npcs.toml). */
        val SHADOW_HOUND = CoordGrid(2717, 5081, 0)
        /** npcs_members.toml's first brut_mithril_dragon (0_28_84_27_14). */
        val MITHRIL_DRAGON = CoordGrid(28 * 64 + 27, 84 * 64 + 14, 0)
        val WEDGE = CoordGrid(2759, 3476, 0)
        /** Counted slot 13 = diary_counts2 slot 5 = bits 20-23. */
        const val GRANITE_SHIFT = 20
        /** QH KandarinEasy bits 1-11, Medium 12-25, Hard 26-31 (varp 1) and 0-4 (varp 2). */
        const val HARD1 = (0x3F shl 26)
        const val ALL_EASY_MEDIUM_HARD1 = 0xFFE or 0x3FFF000 or HARD1
        const val ALL_HARD2 = 0x1F
    }
}
