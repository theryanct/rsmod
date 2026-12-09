package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.CrystalChestScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Falador Medium (world 2026-12-07): each new hook runs through its real handler and the task varp
 * must then hold exactly that Quest Helper bit (FaladorMedium: bits 11-18, 20-25 of
 * `falador_achievement_diary`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FaladorDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Falador task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Falador task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, FaladorEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`13 the crystal chest takes a key and gives a dragonstone`() = task(CrystalChestScript::class) {
        give("keyhalf1")
        give("keyhalf2")
        useOnHeld("keyhalf2", "keyhalf1")
        expectCarrying("crystal_key")
        standAt(CRYSTAL_CHEST.translateZ(1), teleport = true)
        locOp("crystal_chestclosed", "Open", near = CRYSTAL_CHEST, radius = 2)
        idle(3)
        expectNotCarrying("crystal_key")
        expectCarrying("uncut_dragonstone")
        expectOnlyBit(13)
    }

    @Test
    fun GameTestState.`the crystal chest without a key stays shut`() = task(CrystalChestScript::class) {
        standAt(CRYSTAL_CHEST.translateZ(1), teleport = true)
        locOp("crystal_chestclosed", "Open", near = CRYSTAL_CHEST, radius = 2)
        idle(2)
        expectNotCarrying("uncut_dragonstone")
        expectNoBits()
    }

    @Test
    fun GameTestState.`11 lighting a bullseye lantern at the chemist's`() = task(TearsOfGuthix::class) {
        setLevel("firemaking", 49)
        give("tinderbox")
        give("bullseye_lantern_unlit")
        standAt(CHEMIST, teleport = true)
        useOnHeld("tinderbox", "bullseye_lantern_unlit")
        expectCarrying("bullseye_lantern_lit")
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`a bullseye lantern lit elsewhere sets nothing`() = task(TearsOfGuthix::class) {
        setLevel("firemaking", 49)
        give("tinderbox")
        give("bullseye_lantern_unlit")
        standAt(CoordGrid(2960, 3380, 0), teleport = true)
        useOnHeld("tinderbox", "bullseye_lantern_unlit")
        expectCarrying("bullseye_lantern_lit")
        expectNoBits()
    }

    @Test
    fun GameTestState.`22 squeezing through the dwarven mine crevice`() = task(Agility::class) {
        setLevel("agility", 42)
        standAt(CREVICE_WEST, teleport = true)
        locOp("dwarf_mines_sc_wall_crack", "Squeeze-through", near = CoordGrid(3029, 9806, 0), radius = 1, from = CREVICE_WEST)
        idle(6)
        expectNear(CREVICE_EAST, 0)
        expectOnlyBit(22)
    }

    @Test
    fun GameTestState.`20 praying at the guthix altar in full initiate`() = task(AltarPraying::class) {
        // Initiate armour's wear requirements (Wiki): 20 Defence, 10 Prayer, Recruitment Drive.
        setLevel("defence", 20)
        setLevel("prayer", 10)
        completeOtherQuest(RECRUITMENT_DRIVE)
        give("basic_tk_helm")
        give("basic_tk_body")
        give("basic_tk_legs")
        wear("basic_tk_helm")
        wear("basic_tk_body")
        wear("basic_tk_legs")
        locOp("guthix_altar", "Pray-at", near = GUTHIX_ALTAR, radius = 2)
        idle(2)
        expectOnlyBit(20)
    }

    @Test
    fun GameTestState.`the guthix altar without initiate sets nothing`() = task(AltarPraying::class) {
        // The helm really is worn (its wear requirements met); only the full set counts.
        setLevel("defence", 20)
        setLevel("prayer", 10)
        completeOtherQuest(RECRUITMENT_DRIVE)
        give("basic_tk_helm")
        wear("basic_tk_helm")
        locOp("guthix_altar", "Pray-at", near = GUTHIX_ALTAR, radius = 2)
        idle(2)
        expectNoBits()
    }

    @Test
    fun GameTestState.`15 killing a mogre at mudskipper point`() = task {
        npcKilled("mudskipper_ogre", at = MOGRE, scripted = true)
        expectOnlyBit(15)
    }

    private companion object {
        val CRYSTAL_CHEST = CoordGrid(2914, 3452, 0)
        val CHEMIST = CoordGrid(2932, 3210, 0)
        val CREVICE_WEST = CoordGrid(3028, 9806, 0)
        val CREVICE_EAST = CoordGrid(3035, 9806, 0)
        val GUTHIX_ALTAR = CoordGrid(2925, 3483, 0)
        val MOGRE = CoordGrid(2982, 3113, 0)
    }
}
