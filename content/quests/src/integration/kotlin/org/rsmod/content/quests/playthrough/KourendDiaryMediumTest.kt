package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FishingCraneScript
import org.rsmod.content.other.diaries.KourendEasyScript
import org.rsmod.content.other.diaries.KourendMediumScript
import org.rsmod.content.other.diaries.TyssScript
import org.rsmod.content.quests.clientofkourend.KharedstsMemoirs
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.travel.fairyrings.FairyRingScript
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kourend & Kebos Medium (skilling 2026-12-07). Each task runs through its REAL hook; the region's
 * task varps (`kourend_achievement_diary`, Quest Helper KourendMedium bits 13-25) must then hold
 * exactly that task's bit. Not tested here: the Kourend Woodland chinchompa (Hunter's box-trap
 * catch has no playthrough driver yet). Then Elise's Medium claim and Rada's blessing 2.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KourendDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kourend task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
        expectVarbit("kourend_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Kourend task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
    }

    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, KourendEasyScript::class,
                KourendMediumScript::class, *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`25 the fairy ring south of mount karuulm`() = task(FairyRingScript::class) {
        setVarbit("fairyring_permission", 1)
        setVarbit("fairyring_use", 1)
        give("dramen_staff")
        wear("dramen_staff")
        standAt(ZANARIS_RING, teleport = true)
        locOp("fairyring_homehub", "Configure", near = ZANARIS_RING)
        setVarbit("fairyring_1", 0)
        setVarbit("fairyring_2", 0)
        // Dial 3 reads P, Q, R, S as 0-3 (FremennikDiaryMediumTest's CIP leaves it at 0).
        setVarbit("fairyring_3", 2)
        // CIR: C (dial 1 twice: A, D, C), I (dial 2 as is), R (dial 3 set above).
        ifButton("fairyrings:1_clockwise")
        ifButton("fairyrings:1_clockwise")
        ifButton("fairyrings:confirm")
        idle(8)
        expectNear(KARUULM_RING, radius = 3)
        expectOnlyBit(25)
    }

    @Test
    fun GameTestState.`13 killing a lizardman`() = task {
        npcKilled("zeah_lizardman_1_vn", at = LIZARDMAN)
        expectOnlyBit(13)
    }

    /** The other four cities are already visited; the fifth teleport completes the task. */
    @Test
    fun GameTestState.`14 the memoirs' fifth city completes the task`() = task(KharedstsMemoirs::class) {
        for (city in listOf("hos", "pisc", "shay", "lova")) setVarbit("kourend_diary_${city}_teleport", 1)
        setVarbit("arceuus_page", 1)
        setVarbit("veos_memoir_charges", 5)
        give("veos_kharedsts_memoirs")
        heldOp("veos_kharedsts_memoirs", "Reminisce", expectDialogue = false)
        idle(6)
        expectNear(ARCEUUS_LANCALLIUMS, radius = 3)
        expectVarbit("kourend_diary_arc_teleport", 1)
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`one memoirs city alone sets nothing`() = task(KharedstsMemoirs::class) {
        setVarbit("arceuus_page", 1)
        setVarbit("veos_memoir_charges", 5)
        give("veos_kharedsts_memoirs")
        heldOp("veos_kharedsts_memoirs", "Reminisce", expectDialogue = false)
        idle(6)
        expectVarbit("kourend_diary_arc_teleport", 1)
        expectNoBits()
    }

    @Test
    fun GameTestState.`21 entering the farming guild`() = task {
        setLevel("farming", 45)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("kebos_farming_guild_door_left_closed", "Open", near = GUILD_DOOR, radius = 1)
        idle(3)
        expectNear(GUILD_OUTSIDE.translate(0, 2), radius = 0)
        expectOnlyBit(21)
    }

    @Test
    fun GameTestState.`the farming guild door needs 45 farming`() = task {
        setLevel("farming", 44)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("kebos_farming_guild_door_left_closed", "Open", near = GUILD_DOOR, radius = 1)
        idle(3)
        expectNear(GUILD_OUTSIDE, radius = 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`24 mahogany north of the farming guild`() = task(Woodcutting::class) {
        setLevel("woodcutting", 99)
        give("bronze_axe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        // One free slot: the gathering auto-repeat ends after one log.
        give("bronze_bar", INV_SIZE - 2)
        standAt(MAHOGANY.translate(-1, 0), teleport = true)
        locOp("mahoganytree|mahoganytree_update", "Chop down", near = MAHOGANY, radius = 1)
        idle(80)
        expectCarrying("mahogany_logs")
        expectOnlyBit(24)
    }

    @Test
    fun GameTestState.`elise gives rada's blessing 2 after the easy claim`() = task {
        setVarp("kourend_achievement_diary", ALL_EASY_AND_MEDIUM)
        relogHere()
        talk("elise_kourend_kebos_diary", at = ELISE, options = listOf("Bye!"))
        expectCarrying("zeah_blessing_easy")
        talk("elise_kourend_kebos_diary", at = ELISE, options = listOf("Bye!"))
        expectCarrying("zeah_blessing_medium")
        expectCarrying("diary_med_lamp")
        expectVarbit("kourend_medium_reward", 1)
        relog()
        expectVarbit("kourend_med_count", 13)
        expectVarbit("kourend_diary_medium_complete", 1)
    }

    @Test
    fun GameTestState.`rada's blessing 2 teleports to the kourend woodland five times a day`() = task {
        give("zeah_blessing_medium")
        repeat(5) {
            standAt(ELISE, teleport = true)
            heldOp("zeah_blessing_medium", "Kourend Woodland", expectDialogue = false)
            idle(5)
            expectNear(WOODLAND, 4)
        }
        standAt(ELISE, teleport = true)
        heldOp("zeah_blessing_medium", "Kourend Woodland", expectDialogue = false)
        idle(5)
        expectNear(ELISE, 2)
        expectVarbit("zeah_blessing_woodland_teleport", 5)
    }

    @Test
    fun GameTestState.`16 the arceuus spellbook from tyss`() = task(TyssScript::class) {
        talk("arceuus_darkguardian", at = TYSS, options = listOf("Can I try the magicks myself?"))
        expectVarbit("spellbook", 3)
        expectOnlyBit(16)
    }

    /** Wiki "Fishing Crane": a hammer, 3 planks, 9+ nails; attempts repeat every 10 ticks until one succeeds. */
    @Test
    fun GameTestState.`17 repairing a piscarilius crane`() = task(FishingCraneScript::class) {
        setLevel("crafting", 99)
        setLevel("construction", 99)
        give("hammer")
        give("woodplank", 3)
        give("nails_bronze", 60)
        locOp("piscarilius_fishingcrane_broken", "Repair", near = CRANE, radius = 2)
        idle(300)
        expectNotCarrying("woodplank")
        expectOnlyBit(17)
    }

    @Test
    fun GameTestState.`the crane needs 30 construction`() = task(FishingCraneScript::class) {
        setLevel("crafting", 99)
        setLevel("construction", 29)
        give("hammer")
        give("woodplank", 3)
        give("nails_bronze", 60)
        locOp("piscarilius_fishingcrane_broken", "Repair", near = CRANE, radius = 2)
        idle(12)
        expectCarrying("woodplank", 3)
        expectNoBits()
    }

    /** shortest-path's transport: 1776,3884 -> 1776,3880 (one way, back to the mine). */
    @Test
    fun GameTestState.`22 the dense essence mine boulder leap`() = task(Agility::class) {
        setLevel("agility", 49)
        standAt(BOULDER_TOP, teleport = true)
        locOp("archeuus_runestone_shortcut_boulder", "Jump", near = BOULDER, radius = 2)
        idle(6)
        expectNear(BOULDER_BOTTOM, radius = 0)
        expectOnlyBit(22)
    }

    private companion object {
        const val INV_SIZE = 28
        /** QH KourendEasy bits 1-12 and KourendMedium bits 13-25. */
        const val ALL_EASY_AND_MEDIUM = 0x3FFFFFE
        val ZANARIS_RING = CoordGrid(2412, 4434, 0)
        /** Wiki "Fairy ring" CIR: south of Mount Karuulm. */
        val KARUULM_RING = CoordGrid(1302, 3762, 0)
        /** npcs_members.toml zeah_lizardman_1_vn spawn (Lizardman Canyon). */
        val LIZARDMAN = CoordGrid(0, 20, 55, 32, 33)
        /** KharedstsMemoirs' Arceuus page destination. */
        val ARCEUUS_LANCALLIUMS = CoordGrid(1681, 3747, 0)
        /** Cache: kebos_farming_guild_door_left_closed at 1248,3723; the guild lies north. */
        val GUILD_DOOR = CoordGrid(1248, 3723, 0)
        val GUILD_OUTSIDE = CoordGrid(1248, 3722, 0)
        /** Cache: mahoganytree at 1235,3772 (north of the Farming Guild). */
        val MAHOGANY = CoordGrid(1235, 3772, 0)
        /** KourendDiaryEasyTest's Elise and Woodland landing. */
        val ELISE = CoordGrid(1648, 3665, 0)
        val WOODLAND = CoordGrid(1555, 3456, 0)
        /** npcs_members_infobox.toml: Tyss (arceuus_darkguardian) at 0_26_60_50_43. */
        val TYSS = CoordGrid(26 * 64 + 50, 60 * 64 + 43, 0)
        /** Cache map: piscarilius_fishingcrane_broken at 1831,3732 (Quest Helper's crane). */
        val CRANE = CoordGrid(1831, 3732, 0)
        val BOULDER = CoordGrid(1776, 3883, 0)
        val BOULDER_TOP = CoordGrid(1776, 3884, 0)
        val BOULDER_BOTTOM = CoordGrid(1776, 3880, 0)
    }
}
