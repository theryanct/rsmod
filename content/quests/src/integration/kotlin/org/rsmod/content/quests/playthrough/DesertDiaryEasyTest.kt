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
import org.rsmod.content.bosses.kq.KalphiteQueenScript
import org.rsmod.content.other.diaries.DesertEasyScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.pyramid.Pyramid
import org.rsmod.content.skills.herblore.Zahur
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.woodcutting.scripts.CactusCutting
import org.rsmod.content.travel.desert.MagicCarpets
import org.rsmod.content.travel.desert.ShantayPass
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Achievement Diaries: Desert Easy. Each task runs through its REAL hook and the task varp must then
 * hold exactly that Quest Helper bit (DesertEasy: bits 1-11 of `desert_achievement_diary`). Then
 * Jarr's claim (+ relog). The golden warbler (a random snare roll) and Pyramid Plunder's
 * sarcophagus (a full minigame run) are covered by their hooks only.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Desert task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits")
        }
        expectVarbit("desert_easy_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Desert task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DesertEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`2 mining 5 clay at the uzer mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        // 5 free slots: the auto-repeat stops after the 5th clay.
        give("bronze_bar", 22)
        standAt(UZER_CLAY.translate(0, -1), teleport = true)
        locOp("clayrock1", "Mine", near = UZER_CLAY, radius = 1)
        idle(200)
        expectCarrying("clay", 5)
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`3 entering the kalphite hive`() = task(KalphiteQueenScript::class) {
        setVarbit("kalphite_rope_1", 1)
        standAt(BURROW.translate(0, 2), teleport = true)
        locOp("kalphite_burrow_entrance", "Climb-down", near = BURROW, radius = 2)
        expectNear(LAIR_TOP, radius = 1)
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`4 through the shantay pass in desert robes`() = task(ShantayPass::class) {
        give("shantay_pass")
        for (piece in listOf("desert_shirt", "desert_robe", "desert_boots")) {
            give(piece)
            wear(piece)
        }
        standAt(PASS_NORTH, teleport = true)
        locOp("shantay_pass_henge_doorway", "Go-through", near = PASS, radius = 2, side = Side.North)
        expectNear(PASS_SOUTH, radius = 1)
        expectNotCarrying("shantay_pass")
        expectOnlyBit(4)
        // Back north is free.
        locOp("shantay_pass_henge_doorway", "Go-through", near = PASS, radius = 2, side = Side.South)
        expectNear(PASS_NORTH, radius = 1)
    }

    @Test
    fun GameTestState.`the shantay pass without robes sets nothing, without a pass stays shut`() =
        task(ShantayPass::class) {
            standAt(PASS_NORTH, teleport = true)
            locOp("shantay_pass_henge_doorway", "Go-through", near = PASS, radius = 2, side = Side.North)
            expectNear(PASS_NORTH, radius = 1)
            give("shantay_pass")
            locOp("shantay_pass_henge_doorway", "Go-through", near = PASS, radius = 2, side = Side.North)
            expectNear(PASS_SOUTH, radius = 1)
            expectNoBits()
        }

    @Test
    fun GameTestState.`5 killing a vulture`() = task {
        npcKilled("rag_vulture", at = VULTURES)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 zahur cleans a herb`() = task(Zahur::class) {
        give("unidentified_guam")
        give("coins", 200)
        npcOp("elid_herbalist", "Clean", at = ZAHUR)
        expectCarrying("guam_leaf")
        expectNotCarrying("coins")
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 five potato cacti from the kalphite hive`() = task {
        for (i in 1..3) pickUp("cactus_potato", near = HIVE_CACTI, radius = 6)
        expectCarrying("cactus_potato", 3)
        expectNoBits()
        // Wiki "Potato cactus": respawn 100 ticks.
        idle(110)
        for (i in 1..2) pickUp("cactus_potato", near = HIVE_CACTI, radius = 6)
        expectCarrying("cactus_potato", 5)
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`8 selling an artefact to simon templeton`() = task(Pyramid::class) {
        give("ntk_ivory_comb")
        talk("agility_pyramid_simon", at = SIMON, options = listOf("Yes, show me the money."))
        expectNotCarrying("ntk_ivory_comb")
        expectCarrying("coins", 50)
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`10 cutting a desert cactus into a waterskin`() = task(CactusCutting::class) {
        setLevel("woodcutting", 99)
        give("knife")
        give("water_skin0")
        standAt(CACTUS.translate(0, -1), teleport = true)
        locOp("desert_cactus_full", "Cut", near = CACTUS, radius = 1)
        idle(10)
        expectCarrying("water_skin1")
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`11 a magic carpet from the shantay pass to pollnivneach`() = task(MagicCarpets::class) {
        give("coins", 200)
        npcOp("magic_carpet_seller1", "Travel", options = listOf("I want to travel to Pollnivneach."), at = SHANTAY_CARPET)
        idle(70)
        expectNear(POLLNIVNEACH_NORTH, radius = 3)
        expectNotCarrying("coins")
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`jarr gives desert amulet 1 once all easy tasks are done`() = task {
        // QH DesertEasy bits 1-11.
        setVarp("desert_achievement_diary", 0xFFE)
        relogHere()
        talk("jarr_desert_diary", at = JARR, options = listOf("Bye!"))
        expectCarrying("desert_amulet_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("desert_easy_reward", 1)
        relog()
        expectVarbit("desert_easy_count", 11)
        expectVarbit("desert_diary_easy_complete", 1)
        expectVarbit("desert_easy_reward", 1)
    }

    private companion object {
        /** A clay rock at the Uzer mine (Quest Helper's 3420,3163). */
        val UZER_CLAY = CoordGrid(3420, 3163, 0)
        /** kalphite_burrow_entrance's map placement. */
        val BURROW = CoordGrid(3227, 3108, 0)
        val LAIR_TOP = CoordGrid(3483, 9510, 2)
        /** shantay_pass_henge_doorway (4 wide at 3302-3305,3116). */
        val PASS = CoordGrid(3302, 3116, 0)
        val PASS_NORTH = CoordGrid(3303, 3117, 0)
        val PASS_SOUTH = CoordGrid(3303, 3115, 0)
        /** rag_vulture's map spawn 0_50_44_15_25. */
        val VULTURES = CoordGrid(3215, 2841, 0)
        val ZAHUR = CoordGrid(3425, 2908, 0)
        /** The hive's three potato cactus spawns (Wiki mapID 42 -> plane 2). */
        val HIVE_CACTI = CoordGrid(3462, 9480, 2)
        /** Simon Templeton's spawn 0_52_44_16_12. */
        val SIMON = CoordGrid(3344, 2828, 0)
        val CACTUS = CoordGrid(3290, 3103, 0)
        /** magic_carpet_seller1's spawn (Shantay Pass station). */
        val SHANTAY_CARPET = CoordGrid(3311, 3109, 0)
        val POLLNIVNEACH_NORTH = CoordGrid(3351, 3002, 0)
        /** Jarr's spawn 0_51_48_38_50. */
        val JARR = CoordGrid(3302, 3122, 0)
    }
}
