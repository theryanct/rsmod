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
import org.rsmod.content.generic.food.Eating
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KaramjaHardScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.content.skills.slayer.Slayer
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Karamja Diary, Hard tier (skilling 2026-12-07): each task through its real hook, then exactly
 * that task's cache varbit (atjun_hard_*, Quest Helper KaramjaHard) and its synthetic bit; Pirate
 * Jackie's hard claim. Ket-Zek is blocked (no Fight Caves); the deathwing has no spawns: the claim
 * test sets their varbits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KaramjaDiaryHardTest {
    private fun PlaythroughBuilder.expectHard(task: DiaryTask, varbit: String, value: Int = 1) {
        expectVarbit(varbit, value)
        server("$task synthetic bit") { p ->
            assertEquals(1L shl task.bit, AchievementDiaries().taskBits(p, DiaryRegion.Karamja), "synthetic bits")
        }
        expectVarbit("karamja_hard_count", 1)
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

    /** Stand-in (Ryan minigame rule): TzHaar-Mej-Kah, the Wiki's Deadman wording. */
    @Test
    fun GameTestState.`1 tzhaar-mej-kah at the fight pits`() = task(KaramjaHardScript::class) {
        talk("tzhaar_fightpit_master", at = MEJ_KAH)
        expectHard(DiaryTask.KaramjaFightPits, "atjun_hard_fightpits")
    }

    @Test
    fun GameTestState.`3 an oomlie wrap wrapped, cooked and eaten`() = task(Cooking::class, Eating::class) {
        setLevel("cooking", 50)
        give("raw_oomlie")
        give("palm_leaf")
        useOnHeld("palm_leaf", "raw_oomlie")
        expectCarrying("wrapped_oomlie")
        useOnLoc("wrapped_oomlie", "swan_stove", near = RANGE, radius = 6)
        idle(6)
        expectCarrying("cooked_oomlie")
        expectNoBits()
        heldOp("cooked_oomlie", "Eat")
        idle(2)
        expectHard(DiaryTask.KaramjaOomlie, "atjun_hard_oomlie")
    }

    @Test
    fun GameTestState.`a raw oomlie on a range always burns`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("raw_oomlie")
        useOnLoc("raw_oomlie", "swan_stove", near = RANGE, radius = 6)
        idle(4)
        expectCarrying("burnt_oomlie")
        expectNoBits()
    }

    @Test
    fun GameTestState.`4 crafting nature runes`() = task(Runecraft::class) {
        setLevel("runecrafting", 44)
        give("blankrune_high", 5)
        standAt(NATURE_ALTAR, teleport = true)
        locOp("nature_altar", "Craft-rune", near = NATURE_ALTAR, radius = 12)
        expectCarrying("naturerune", 5)
        expectHard(DiaryTask.KaramjaNatureRunes, "atjun_hard_nature")
    }

    @Test
    fun GameTestState.`5 a karambwan cooked thoroughly`() = task(Cooking::class) {
        setLevel("cooking", 99)
        // Tinsay's lesson (Tai Bwo Wannai Trio, tbwt_tiadeche bit 27): before it raw karambwan cooks to poison karambwan.
        setVarp("tbwt_tiadeche", 1 shl 27)
        // A karambwan can still burn at 99: a few, one at a time.
        repeat(4) {
            give("tbwt_raw_karambwan")
            useOnLoc("tbwt_raw_karambwan", "swan_stove", near = RANGE, radius = 6)
            idle(5)
        }
        expectCarrying("tbwt_cooked_karambwan")
        expectHard(DiaryTask.KaramjaCookKarambwan, "atjun_hard_karambwan")
    }

    @Test
    fun GameTestState.`7 the strong tree with a crossbow and mith grapple`() = task(KaramjaHardScript::class) {
        setLevel("agility", 53)
        setLevel("ranged", 42)
        setLevel("strength", 21)
        give("crossbow")
        wear("crossbow")
        give("xbows_grapple_tip_bolt_mithril_rope")
        wear("xbows_grapple_tip_bolt_mithril_rope")
        standAt(TREE_NORTH, teleport = true)
        locOp("xbows_jungletree_karamja_basic", "Grapple", near = STRONG_TREE, radius = 6, from = TREE_NORTH)
        idle(4)
        expectNear(TREE_SOUTH, 0)
        expectHard(DiaryTask.KaramjaStrongTree, "atjun_hard_xbow")
    }

    @Test
    fun GameTestState.`the strong tree barehanded at 78 agility sets nothing`() = task(KaramjaHardScript::class) {
        setLevel("agility", 78)
        standAt(TREE_SOUTH, teleport = true)
        locOp("xbows_jungletree_karamja_basic", "Grapple", near = STRONG_TREE, radius = 6, from = TREE_SOUTH)
        idle(8)
        expectNear(TREE_NORTH, 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`8 the fifth palm leaf picked up`() = task(KaramjaHardScript::class) {
        setVarbit("atjun_hard_palm", 4)
        relogHere()
        locOp("kharazi_bamboo_tree_base_leafy", "Shake", near = PALM, radius = 1)
        idle(2)
        pickUp("palm_leaf", near = PALM, radius = 3)
        expectCarrying("palm_leaf")
        expectVarbit("atjun_hard_palm", 5)
        expectVarbit("karamja_hard_count", 1)
    }

    @Test
    fun GameTestState.`9 a slayer task from duradel`() = task(Slayer::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "ranged", "magic", "prayer")) setLevel(stat, 99)
        setLevel("slayer", 50)
        // setLevel leaves the cached combat level alone (as RemoteSlayerTest); Duradel needs 100.
        server("combat level 126") { it.appearance.combatLevel = 126 }
        npcOp("slayer_master_5_duradel", "Assignment", at = DURADEL, expectDialogue = false)
        idle(2)
        expectHard(DiaryTask.KaramjaDuradel, "atjun_hard_duradel")
    }

    @Test
    fun GameTestState.`10 a steel dragon in brimhaven dungeon`() = task(KaramjaHardScript::class) {
        npcKilled("steel_dragon", at = STEEL_DRAGON)
        expectHard(DiaryTask.KaramjaMetalDragon, "atjun_hard_dragon")
    }

    @Test
    fun GameTestState.`pirate jackie gives karamja gloves 3 once all hard tasks are done`() =
        task(BrimhavenArena::class) {
            for (v in EASY_VARBITS) setVarbit(v, 1)
            setVarbit("atjun_easy_banana", 5)
            setVarbit("atjun_easy_seaweed", 5)
            setVarbit("atjun_easy_reward", 1)
            for (v in MEDIUM_VARBITS) setVarbit(v, 1)
            setVarbit("atjun_med_reward", 1)
            for (v in HARD_VARBITS) setVarbit(v, 1)
            setVarbit("atjun_hard_palm", 5)
            relogHere()
            talk("agilityarena_tickettrader", at = JACKIE)
            expectCarrying("atjun_gloves_hard")
            expectCarrying("atjun_hard_lamp")
            expectVarbit("atjun_hard_reward", 1)
            relog()
            expectVarbit("karamja_hard_count", 10)
            expectVarbit("atjun_hard_done", 1)
        }

    private companion object {
        /** npcs_members_infobox.toml: TzHaar-Mej-Kah at 0_37_80_32_58. */
        val MEJ_KAH = CoordGrid(37 * 64 + 32, 80 * 64 + 58, 0)
        /** Cache map: swan_stove in the Piscatoris Fishing Colony (Western Hard's range). */
        val RANGE = CoordGrid(2316, 3668, 0)
        /** RunecraftData: the nature altar. */
        val NATURE_ALTAR = CoordGrid(2399, 4840, 0)
        /** Cache map: xbows_jungletree_karamja_basic; the crossing's two ends (KaramjaHardScript). */
        val STRONG_TREE = CoordGrid(2873, 3134, 0)
        val TREE_NORTH = CoordGrid(2874, 3138, 0)
        val TREE_SOUTH = CoordGrid(2874, 3128, 0)
        /** Cache map: a kharazi_bamboo_tree_base_leafy by the Kharazi pool. */
        val PALM = CoordGrid(2810, 2932, 0)
        /** slayer.tsv: Duradel upstairs in Shilo Village. */
        val DURADEL = CoordGrid(2869, 2982, 1)
        /** npcs_members.toml: a steel dragon at 0_42_147_14_39. */
        val STEEL_DRAGON = CoordGrid(42 * 64 + 14, 147 * 64 + 39, 0)
        val JACKIE = CoordGrid(2809, 3193, 0)
        /** As KaramjaDiaryMediumTest's. */
        val EASY_VARBITS =
            listOf(
                "atjun_easy_swing", "atjun_easy_gold", "atjun_easy_boat_sarim", "atjun_easy_boat_ardy",
                "atjun_easy_cairn", "atjun_easy_fishing", "atjun_easy_tzhaar", "atjun_easy_jogre",
            )
        val MEDIUM_VARBITS =
            listOf(
                "atjun_med_agility", "atjun_med_volcano", "atjun_med_crandor", "atjun_med_cart",
                "atjun_med_cleanup", "atjun_med_spider", "atjun_med_khazard", "atjun_med_teak",
                "atjun_med_mahogany", "atjun_med_karambwan", "atjun_med_machette", "atjun_med_glider",
                "atjun_med_farming", "atjun_med_graahk", "atjun_med_shilo_vines", "atjun_med_shilo_lava",
                "atjun_med_shilo_stairs", "atjun_med_charter", "atjun_med_topaz",
            )
        val HARD_VARBITS =
            listOf(
                "atjun_hard_fightpits", "atjun_hard_fightcave", "atjun_hard_oomlie", "atjun_hard_nature",
                "atjun_hard_karambwan", "atjun_hard_deathwing", "atjun_hard_xbow", "atjun_hard_duradel",
                "atjun_hard_dragon",
            )
    }
}
