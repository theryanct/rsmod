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
import org.rsmod.content.other.diaries.KaramjaEliteScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.content.skills.herblore.HerbloreMixes
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Karamja Diary, Elite tier (skilling 2026-12-08): each task through its real hook, then exactly
 * that task's varbit (atjun_elite_*, our custom varbits over varp atjun_tasks_4 bits 1-5, Quest
 * Helper KaramjaElite) and its synthetic bit; Pirate Jackie's elite claim. The palm hook is the
 * Ardougne palm check's twin (Farming.checkHealth); the Calquat patch is not built yet.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KaramjaDiaryEliteTest {
    private fun PlaythroughBuilder.expectElite(task: DiaryTask, varbit: String) {
        expectVarbit(varbit, 1)
        server("$task synthetic bit") { p ->
            assertEquals(1L shl task.bit, AchievementDiaries().taskBits(p, DiaryRegion.Karamja), "synthetic bits")
        }
        expectVarbit("karamja_elite_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Karamja task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Karamja), "bits")
        }
    }

    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`1 fifty-six nature runes in one craft`() = task(Runecraft::class) {
        // 91 Runecraft: two nature runes per essence (RunecraftData), 28 essence -> 56.
        setLevel("runecrafting", 91)
        give("blankrune_high", 28)
        standAt(NATURE_ALTAR, teleport = true)
        locOp("nature_altar", "Craft-rune", near = NATURE_ALTAR, radius = 12)
        expectCarrying("naturerune", 56)
        expectVarbit("atjun_elite_nature", 1)
        expectVarbit("karamja_elite_count", 1)
    }

    @Test
    fun GameTestState.`fewer than 56 nature runes is not the elite task`() = task(Runecraft::class) {
        setLevel("runecrafting", 91)
        give("blankrune_high", 27)
        standAt(NATURE_ALTAR, teleport = true)
        locOp("nature_altar", "Craft-rune", near = NATURE_ALTAR, radius = 12)
        expectCarrying("naturerune", 54)
        expectVarbit("atjun_elite_nature", 0)
    }

    @Test
    fun GameTestState.`2 a fire cape equipped in mor ul rek`() = task(KaramjaEliteScript::class) {
        give("tzhaar_cape_fire")
        wear("tzhaar_cape_fire")
        idle(1)
        expectNoBits()
        unequip("tzhaar_cape_fire")
        standAt(MOR_UL_REK, teleport = true)
        wear("tzhaar_cape_fire")
        idle(1)
        expectElite(DiaryTask.KaramjaFireCapeMorUlRek, "atjun_elite_cape")
    }

    @Test
    fun GameTestState.`4 anti-venom made in the horse shoe mine`() = task(HerbloreMixes::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual (QuestGates default on)
        setLevel("herblore", 87)
        give("antidote++4")
        give("snakeboss_scale", 40)
        useOnHeld("snakeboss_scale", "antidote++4")
        expectCarrying("antivenom4")
        expectNoBits()
        give("antidote++4")
        standAt(HORSESHOE_MINE, teleport = true)
        useOnHeld("snakeboss_scale", "antidote++4")
        expectCarrying("antivenom4", 2)
        expectElite(DiaryTask.KaramjaAntivenom, "atjun_elite_antivenom")
    }

    @Test
    fun GameTestState.`pirate jackie gives karamja gloves 4 once all elite tasks are done`() =
        task(BrimhavenArena::class) {
            setVarbit("atjun_easy_reward", 1)
            setVarbit("atjun_med_reward", 1)
            setVarbit("atjun_hard_reward", 1)
            for (v in ELITE_VARBITS) setVarbit(v, 1)
            relogHere()
            // The task flags are the real varp's bits 1-5 (Quest Helper KaramjaElite).
            server("atjun_tasks_4 holds bits 1-5") { p ->
                val varp = PlaythroughTypes.varps[PlaythroughNames.varp("atjun_tasks_4")]!!
                // Bit 7 is the cache's karamja_diary_elite_complete, set once all five are done.
                assertEquals(0b111110, p.vars[varp] and 0b111110, "atjun_tasks_4 bits 1-5")
                assertEquals(1, (p.vars[varp] shr 7) and 1, "karamja_diary_elite_complete")
            }
            talk("agilityarena_tickettrader", at = JACKIE)
            expectCarrying("atjun_gloves_elite")
            expectCarrying("diary_elite_lamp")
            expectVarbit("karamja_elite_reward", 1)
            relog()
            expectVarbit("karamja_elite_count", 5)
            expectVarbit("karamja_diary_elite_complete", 1)
        }

    private companion object {
        /** RunecraftData: the nature altar. */
        val NATURE_ALTAR = CoordGrid(2399, 4840, 0)
        /** npcs_members_infobox.toml: TzHaar-Ket-Keh (the Inferno's guard) at 0_39_79_0_59, a step east. */
        val MOR_UL_REK = CoordGrid(39 * 64 + 2, 79 * 64 + 59, 0)
        /** Quest Helper KaramjaElite's horse shoe mine zone (2731,3222 - 2736,3227). */
        val HORSESHOE_MINE = CoordGrid(2733, 3224, 0)
        val JACKIE = CoordGrid(2809, 3193, 0)
        val ELITE_VARBITS =
            listOf("atjun_elite_nature", "atjun_elite_cape", "atjun_elite_palm", "atjun_elite_antivenom", "atjun_elite_calquat")
    }
}
