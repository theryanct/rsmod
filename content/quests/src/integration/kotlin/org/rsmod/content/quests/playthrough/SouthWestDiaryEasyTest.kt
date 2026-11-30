package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.SouthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Desert, Morytania and Western Provinces Easy, pass 1 (skilling 2026-11-30): each task through
 * its real hook; the region's task varps must then hold exactly that task's Quest Helper bit
 * (DesertEasy / MorytaniaEasy / WesternEasy: bits 1-11).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SouthWestDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(region: DiaryRegion, bit: Int) {
        server("$region task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, region), "bits")
        }
    }

    /** Combat level well over 40 (Mazchna's 20, the novice lander's 40). */
    private fun PlaythroughBuilder.combatStats() {
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "ranged", "magic", "prayer")) setLevel(stat, 99)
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

    // --- Desert ---------------------------------------------------------------------------

    @Test
    fun GameTestState.`desert five clay at the uzer mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        for (i in 1..4) {
            locOp("clayrock1", "Mine", near = UZER_CLAY, radius = 3)
            idle(20)
            server("drop the clay") { p -> p.inv.fillNulls(); }
            give("bronze_pickaxe")
            give("bronze_bar", 26)
        }
        server("4 of 5") { p ->
            assertEquals(4, AchievementDiaries().progressOf(p, DiaryTask.DesertClay), "progress")
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits")
        }
        locOp("clayrock1", "Mine", near = UZER_CLAY, radius = 3)
        idle(20)
        expectOnlyBit(DiaryRegion.Desert, 2)
    }

    // --- Morytania ------------------------------------------------------------------------

    @Test
    fun GameTestState.`morytania sbott tans a hide`() =
        task(org.rsmod.content.skills.crafting.Tanning::class) {
            give("cow_hide")
            give("coins", 10)
            npcOp("werewolftanner", "Trade", at = SBOTT, expectDialogue = false)
            ifButton("tanner:tanning_a_1")
            expectCarrying("leather")
            expectOnlyBit(DiaryRegion.Morytania, 5)
        }

    @Test
    fun GameTestState.`morytania a task from mazchna`() =
        task(org.rsmod.content.skills.slayer.Slayer::class) {
            combatStats()
            npcOp("slayer_master_2_mazchna", "Assignment", at = MAZCHNA)
            expectOnlyBit(DiaryRegion.Morytania, 3)
        }

    @Test
    fun GameTestState.`morytania entering mort myre`() =
        task(org.rsmod.content.quests.naturespirit.NatureSpirit::class) {
            standAt(MORT_MYRE_NORTH, teleport = true)
            locOp("mortmyre_metalgateclosed_l", "Open", near = MORT_MYRE_GATE, radius = 2, options = listOf("Enter the swamp."))
            expectOnlyBit(DiaryRegion.Morytania, 6)
        }

    @Test
    fun GameTestState.`morytania kills`() = task(SouthWestEasyScript::class) {
        npcKilled("ghoul", at = GHOUL)
        npcKilled("slayer_banshee_1", at = BANSHEE)
        give("dagger_wolfbane")
        wear("dagger_wolfbane")
        npcKilled("canafis_man1", at = CANIFIS)
        server("ghoul, banshee, werewolf (bits 7, 4, 10)") { p ->
            assertEquals((1L shl 7) or (1L shl 4) or (1L shl 10), AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits")
        }
    }

    @Test
    fun GameTestState.`a canifis citizen killed without the wolfbane sets nothing`() =
        task(SouthWestEasyScript::class) {
            npcKilled("canafis_man1", at = CANIFIS)
            server("no Morytania bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits") }
        }

    @Test
    fun GameTestState.`le-sabre gives morytania legs 1 once all easy tasks are done`() =
        task(SouthWestEasyScript::class) {
            // QH MorytaniaEasy bits 1-11.
            setVarp("morytania_achievement_diary", 0xFFE)
            relogHere()
            talk("lesabre_mort_diary", at = LE_SABRE, options = listOf("Bye!"))
            expectCarrying("morytania_legs_easy")
            expectCarrying("diary_easy_lamp")
            expectVarbit("morytania_easy_reward", 1)
            relog()
            expectVarbit("morytania_easy_count", 11)
            expectVarbit("morytania_diary_easy_complete", 1)
        }

    // --- Western Provinces ----------------------------------------------------------------

    @Test
    fun GameTestState.`western iron near piscatoris`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        locOp("ironrock1", "Mine", near = PISCATORIS_IRON, radius = 3)
        idle(40)
        expectCarrying("iron_ore")
        expectOnlyBit(DiaryRegion.Western, 3)
    }

    @Test
    fun GameTestState.`western brimstail's essence mine teleport`() =
        task(org.rsmod.content.skills.runecraft.EssenceMine::class) {
            completeOtherQuest(RUNE_MYSTERIES)
            npcOp("gnome_brimstail", "Teleport", at = BRIMSTAIL, expectDialogue = false)
            idle(6)
            expectOnlyBit(DiaryRegion.Western, 9)
        }

    @Test
    fun GameTestState.`western terrorbird and swamp toad`() = task(SouthWestEasyScript::class) {
        npcKilled("terrorbird", at = TERRORBIRDS)
        pickUp("swamp_toad", near = SWAMP_PEN, radius = 8)
        server("terrorbird + toad (bits 11, 8)") { p ->
            assertEquals((1L shl 11) or (1L shl 8), AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
    }

    @Test
    fun GameTestState.`western boarding the novice pest control lander`() = task(SouthWestEasyScript::class) {
        combatStats()
        locOp("pest_lander_gangplank", "Cross", near = NOVICE_GANGPLANK, radius = 3)
        expectOnlyBit(DiaryRegion.Western, 2)
    }

    @Test
    fun GameTestState.`jarr gives desert amulet 1 once all easy tasks are done`() =
        task(SouthWestEasyScript::class) {
            setVarp("desert_achievement_diary", 0xFFE)
            relogHere()
            talk("jarr_desert_diary", at = JARR, options = listOf("Bye!"))
            expectCarrying("desert_amulet_easy")
            expectVarbit("desert_easy_reward", 1)
        }

    @Test
    fun GameTestState.`the elder gnome child gives western banner 1 once all easy tasks are done`() =
        task(SouthWestEasyScript::class) {
            setVarp("western_achievement_diary", 0xFFE)
            relogHere()
            talk("western_gnome_child_diary", at = ELDER, options = listOf("Bye!"))
            expectCarrying("western_banner_easy")
            expectVarbit("western_easy_reward", 1)
        }

    private companion object {
        val UZER_CLAY = CoordGrid(3419, 3166, 0)
        val SBOTT = CoordGrid(3488, 3500, 0)
        val MAZCHNA = CoordGrid(3511, 3509, 0)
        /** mortmyre_metalgateclosed_l (3444,3458); the Canifis side is north. */
        val MORT_MYRE_GATE = CoordGrid(3444, 3458, 0)
        val MORT_MYRE_NORTH = CoordGrid(3444, 3460, 0)
        val GHOUL = CoordGrid(3412, 3512, 0)
        val BANSHEE = CoordGrid(3436, 3559, 0)
        val CANIFIS = CoordGrid(3489, 3490, 0)
        val LE_SABRE = CoordGrid(3465, 3478, 0)
        val PISCATORIS_IRON = CoordGrid(2339, 3640, 0)
        val BRIMSTAIL = CoordGrid(2409, 9817, 0)
        val TERRORBIRDS = CoordGrid(2378, 3431, 0)
        val SWAMP_PEN = CoordGrid(2412, 3514, 0)
        val NOVICE_GANGPLANK = CoordGrid(2658, 2639, 1)
        val JARR = CoordGrid(3302, 3122, 0)
        val ELDER = CoordGrid(2467, 3459, 0)
    }
}
