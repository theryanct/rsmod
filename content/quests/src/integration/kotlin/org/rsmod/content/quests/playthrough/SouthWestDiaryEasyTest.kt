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
import org.rsmod.api.player.stat.statSub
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
        // setLevel doesn't refresh the appearance's cached combat level (the login script does).
        server("combat level from the stats") { p ->
            p.appearance.combatLevel = org.rsmod.api.player.stat.PlayerSkillXP.calculateCombatLevel(p)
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

    @Test
    fun GameTestState.`desert kalphite hive by rope and five potato cacti`() =
        task(org.rsmod.content.other.diaries.KalphiteLairScript::class, org.rsmod.content.generic.locs.transports.TransportFallback::class) {
            give("rope")
            useOnLoc("rope", "kalphite_burrow_entrance", near = KALPHITE_ENTRANCE, radius = 3)
            expectNotCarrying("rope")
            expectVarbit("kalphite_rope_1", 1)
            locOp("kalphite_burrow_entrance", "Climb-down", near = KALPHITE_ENTRANCE, radius = 3)
            expectNear(KALPHITE_LANDING, radius = 3)
            expectOnlyBit(DiaryRegion.Desert, 3)
            for (pin in QUEEN_CACTI) pickUp("cactus_potato", near = pin, radius = 1)
            server("hive + 5 cacti (bits 3, 7)") { p ->
                assertEquals((1L shl 3) or (1L shl 7), AchievementDiaries().taskBits(p, DiaryRegion.Desert), "bits")
            }
        }

    @Test
    fun GameTestState.`desert robes through the shantay pass with a bought pass`() =
        task(org.rsmod.content.other.diaries.ShantayPassScript::class) {
            for (robe in listOf("desert_shirt", "desert_robe", "desert_boots")) {
                give(robe)
                wear(robe)
            }
            standAt(SHANTAY_GATE_NORTH, teleport = true)
            locOp("shantay_pass_henge_doorway", "Go-through", near = SHANTAY_GATE, radius = 3)
            expectHeard("You'll need a Shantay pass to go through the gate into the desert.")
            expectNear(SHANTAY_GATE_NORTH, radius = 1)
            give("coins", 5)
            npcOp("shantay", "Buy-pass", at = SHANTAY)
            expectCarrying("shantay_pass")
            standAt(SHANTAY_GATE_NORTH, teleport = true)
            locOp("shantay_pass_henge_doorway", "Go-through", near = SHANTAY_GATE, radius = 3)
            expectHeard("You hand your Shantay pass to the guard and go through the gate.")
            expectNotCarrying("shantay_pass")
            expectNear(CoordGrid(3304, 3115, 0), radius = 1)
            expectOnlyBit(DiaryRegion.Desert, 4)
        }

    @Test
    fun GameTestState.`desert cactus fills a waterskin`() =
        task(org.rsmod.content.skills.woodcutting.scripts.CactusCutting::class) {
            setLevel("woodcutting", 99)
            give("knife")
            give("water_skin0")
            locOpUntil("desert_cactus_full", "Cut", near = DESERT_CACTUS, obj = "water_skin1", count = 1, radius = 2)
            expectOnlyBit(DiaryRegion.Desert, 10)
        }

    @Test
    fun GameTestState.`desert vulture kill`() = task(SouthWestEasyScript::class) {
        npcKilled("rag_vulture", at = VULTURES)
        expectOnlyBit(DiaryRegion.Desert, 5)
    }

    @Test
    fun GameTestState.`desert zahur cleans a herb`() = task(org.rsmod.content.skills.herblore.Zahur::class) {
        give("unidentified_guam")
        give("coins", 200)
        talk("elid_herbalist", at = ZAHUR, options = listOf("Please clean all my herbs."))
        expectCarrying("guam_leaf")
        expectNotCarrying("coins")
        expectOnlyBit(DiaryRegion.Desert, 6)
    }

    @Test
    fun GameTestState.`desert simon templeton buys artefacts`() =
        task(org.rsmod.content.skills.agility.pyramid.Pyramid::class) {
            give("ntk_ivory_comb")
            give("ntk_seal_gold")
            talk("agility_pyramid_simon", at = SIMON, options = listOf("Yes, show me the money."))
            expectNotCarrying("ntk_ivory_comb")
            expectCarrying("coins", 800)
            expectOnlyBit(DiaryRegion.Desert, 8)
        }

    @Test
    fun GameTestState.`desert magic carpet from the shantay pass to pollnivneach`() =
        task(org.rsmod.content.travel.carpets.MagicCarpets::class) {
            give("coins", 200)
            talk("magic_carpet_seller1", at = SHANTAY_RUGS, options = listOf("Yes please.", "I want to travel to Pollnivneach."))
            idle(8)
            expectNear(POLLNIVNEACH_NORTH, radius = 5)
            expectNotCarrying("coins")
            expectOnlyBit(DiaryRegion.Desert, 11)
        }

    // --- Morytania ------------------------------------------------------------------------

    @Test
    fun GameTestState.`morytania thin snail on the port phasmatys range`() =
        task(org.rsmod.content.skills.cooking.scripts.Cooking::class) {
            setLevel("cooking", 99)
            give("snail_corpse1")
            standAt(PHASMATYS_KITCHEN, teleport = true)
            useOnLoc("snail_corpse1", "ahoy_range", near = PHASMATYS_RANGE, radius = 4)
            idle(10)
            expectCarrying("snail_corpse_cooked1")
            expectOnlyBit(DiaryRegion.Morytania, 2)
        }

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
            setLevel("slayer", 99)
            npcOp("slayer_master_2_mazchna", "Assignment", at = MAZCHNA)
            expectOnlyBit(DiaryRegion.Morytania, 3)
        }

    @Test
    fun GameTestState.`morytania entering mort myre`() =
        task(org.rsmod.content.quests.naturespirit.NatureSpirit::class) {
            locOp(
                "mortmyre_metalgateclosed_l",
                "Open",
                near = MORT_MYRE_GATE,
                radius = 1,
                options = listOf("Enter the swamp."),
                expectDialogue = true,
                side = Side.North,
            )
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
    fun GameTestState.`morytania bonemeal offered at the ectofuntus`() =
        task(org.rsmod.content.skills.prayer.scripts.Ectofuntus::class) {
            give("pot_bonemeal")
            give("bucket_ectoplasm")
            locOp("ahoy_ectofuntus", "Worship", near = ECTOFUNTUS, radius = 3)
            idle(6)
            expectCarrying("pot_empty")
            expectOnlyBit(DiaryRegion.Morytania, 9)
        }

    @Test
    fun GameTestState.`morytania a snelm chiselled in canifis`() =
        task(org.rsmod.content.skills.crafting.Crafting::class) {
            setLevel("crafting", 99)
            give("chisel")
            give("shellpoint_blue")
            standAt(CANIFIS, teleport = true)
            useOnHeld("chisel", "shellpoint_blue")
            idle(6)
            expectCarrying("snelm_point_blue")
            expectOnlyBit(DiaryRegion.Morytania, 1)
        }

    @Test
    fun GameTestState.`morytania prayer restored at the nature altar`() =
        task(org.rsmod.content.skills.prayer.scripts.AltarPraying::class) {
            setLevel("prayer", 50)
            server("drain prayer") {
                it.statSub(org.rsmod.api.config.refs.stats.prayer, constant = 40, percent = 0)
            }
            locOp("druidic_spirit_grotto_naturealtar", "Pray-at", near = NATURE_ALTAR, radius = 3)
            idle(3)
            expectOnlyBit(DiaryRegion.Morytania, 11)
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
    fun GameTestState.`western an oak shortbow strung in the gnome stronghold`() =
        task(org.rsmod.content.skills.fletching.Fletching::class) {
            setLevel("fletching", 99)
            give("bow_string")
            give("unstrung_oak_shortbow")
            standAt(STRONGHOLD, teleport = true)
            useOnHeld("bow_string", "unstrung_oak_shortbow")
            idle(6)
            expectCarrying("oak_shortbow")
            expectOnlyBit(DiaryRegion.Western, 10)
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
        val KALPHITE_ENTRANCE = CoordGrid(3227, 3108, 0)
        val KALPHITE_LANDING = CoordGrid(3483, 9510, 2)
        /** Wiki "Potato cactus" spawns in the Kalphite Queen's chamber. */
        val QUEEN_CACTI =
            listOf(
                CoordGrid(3179, 9421, 0), CoordGrid(3182, 9428, 0), CoordGrid(3186, 9437, 0),
                CoordGrid(3191, 9411, 0), CoordGrid(3198, 9445, 0),
            )
        val ZAHUR = CoordGrid(3425, 2908, 0)
        val NATURE_ALTAR = CoordGrid(3441, 9740, 1)
        val STRONGHOLD = CoordGrid(2465, 3495, 0)
        val VULTURES = CoordGrid(3217, 2845, 0)
        val ECTOFUNTUS = CoordGrid(3658, 3518, 0)
        val DESERT_CACTUS = CoordGrid(3290, 3103, 0)
        val SHANTAY = CoordGrid(3304, 3124, 0)
        val SHANTAY_GATE = CoordGrid(3303, 3116, 0)
        val SHANTAY_GATE_NORTH = CoordGrid(3304, 3118, 0)
        val SIMON = CoordGrid(3344, 2828, 0)
        val SHANTAY_RUGS = CoordGrid(3311, 3109, 0)
        val POLLNIVNEACH_NORTH = CoordGrid(3352, 3002, 0)
        val PHASMATYS_KITCHEN = CoordGrid(3675, 3466, 0)
        val PHASMATYS_RANGE = CoordGrid(3676, 3467, 0)
        val SBOTT = CoordGrid(3488, 3500, 0)
        val MAZCHNA = CoordGrid(3511, 3509, 0)
        /** mortmyre_metalgateclosed_l (3444,3458); the Canifis side is north. */
        val MORT_MYRE_GATE = CoordGrid(3444, 3458, 0)
        val GHOUL = CoordGrid(3412, 3512, 0)
        val BANSHEE = CoordGrid(3436, 3559, 0)
        val CANIFIS = CoordGrid(3489, 3490, 0)
        val LE_SABRE = CoordGrid(3465, 3478, 0)
        val PISCATORIS_IRON = CoordGrid(2339, 3640, 0)
        val BRIMSTAIL = CoordGrid(2409, 9817, 0)
        val TERRORBIRDS = CoordGrid(2378, 3431, 0)
        val SWAMP_PEN = CoordGrid(2412, 3514, 0)
        val NOVICE_GANGPLANK = CoordGrid(2658, 2639, 0)
        val JARR = CoordGrid(3302, 3122, 0)
        val ELDER = CoordGrid(2467, 3459, 0)
    }
}
