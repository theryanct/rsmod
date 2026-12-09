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
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.generic.locs.pickables.Pickable
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.piratestreasure.PiratesTreasure
import org.rsmod.content.quests.trollstronghold.TrollStronghold
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.content.skills.firemaking.scripts.Firemaking
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries, pass 1: Karamja, Kandarin and Fremennik Easy (skilling 2026-11-30).
 * Each task runs through its REAL hook. Kandarin / Fremennik keep task-varp bits (Quest Helper
 * KandarinEasy / FremennikEasy: bits 1-11 / 1-10), so the varps must hold exactly that bit.
 * Karamja's tasks are one cache varbit each (atjun_easy_*): those tests assert the varbit's real
 * value; [AchievementDiaries.taskBits] is synthetic for Karamja and is checked as well.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NorthWestDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(region: DiaryRegion, bit: Int, count: String) {
        server("$region task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, region), "bits")
        }
        expectVarbit(count, 1)
    }

    /** Karamja: [varbit] (the task's own cache varbit) holds [value]; done once it's the target. */
    private fun PlaythroughBuilder.expectKaramja(task: DiaryTask, varbit: String, value: Int = task.target) {
        expectVarbit(varbit, value)
        server("$task synthetic bit") { p ->
            val expected = if (value >= task.target) 1L shl task.bit else 0L
            assertEquals(expected, AchievementDiaries().taskBits(p, DiaryRegion.Karamja), "synthetic bits")
        }
        expectVarbit("karamja_easy_count", if (value >= task.target) 1 else 0)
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

    // --- Karamja ---------------------------------------------------------------------------

    @Test
    fun GameTestState.`karamja rope swing to the moss giant island`() = task(TransportFallback::class) {
        setLevel("agility", 10)
        standAt(SWING_STAND, teleport = true)
        locOp("tree_ropeswing1", "Swing-on", near = SWING, radius = 3)
        idle(8)
        expectKaramja(DiaryTask.KaramjaRopeSwing, "atjun_easy_swing")
    }

    @Test
    fun GameTestState.`karamja gold from the north-west rocks`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(GOLD_STAND, teleport = true)
        locOp("goldrock1", "Mine", near = GOLD, radius = 3)
        idle(60)
        expectCarrying("gold_ore")
        expectKaramja(DiaryTask.KaramjaGold, "atjun_easy_gold")
    }

    @Test
    fun GameTestState.`karamja musa point fishing`() = task(Fishing::class) {
        setLevel("fishing", 40)
        give("lobster_pot")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        npcOp("0_45_49_rarefish", "Cage", at = MUSA_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_lobster")
        expectKaramja(DiaryTask.KaramjaFishing, "atjun_easy_fishing")
    }

    @Test
    fun GameTestState.`karamja boat to port sarim`() = task(PiratesTreasure::class) {
        give("coins", 30)
        npcOp("customs_officer", "Travel", at = CUSTOMS, expectDialogue = false)
        idle(10)
        expectKaramja(DiaryTask.KaramjaBoatSarim, "atjun_easy_boat_sarim")
    }

    @Test
    fun GameTestState.`karamja seaweed counts to 5`() = task(NorthWestEasyScript::class) {
        repeat(4) { pickUp("seaweed", near = SEAWEED, radius = 3) }
        expectKaramja(DiaryTask.KaramjaSeaweed, "atjun_easy_seaweed", value = 4)
        pickUp("seaweed", near = SEAWEED, radius = 3)
        expectKaramja(DiaryTask.KaramjaSeaweed, "atjun_easy_seaweed")
    }

    @Test
    fun GameTestState.`karamja jogre in the pothole`() = task(NorthWestEasyScript::class) {
        npcKilled("jogre", at = POTHOLE_JOGRE)
        expectKaramja(DiaryTask.KaramjaJogre, "atjun_easy_jogre")
    }

    @Test
    fun GameTestState.`a jogre outside the pothole sets nothing`() = task(NorthWestEasyScript::class) {
        npcKilled("jogre", at = SURFACE_JOGRE)
        expectVarbit("atjun_easy_jogre", 0)
    }

    @Test
    fun GameTestState.`pirate jackie gives karamja gloves 1 once all easy tasks are done`() =
        task(BrimhavenArena::class) {
            for (v in KARAMJA_VARBITS) setVarbit(v, 1)
            setVarbit("atjun_easy_banana", 5)
            setVarbit("atjun_easy_seaweed", 5)
            relogHere()
            talk("agilityarena_tickettrader", at = JACKIE)
            expectCarrying("atjun_gloves_easy")
            expectCarrying("atjun_easy_lamp")
            expectVarbit("atjun_easy_reward", 1)
            relog()
            expectVarbit("karamja_easy_count", 10)
            expectVarbit("atjun_easy_done", 1)
        }

    // --- Kandarin --------------------------------------------------------------------------

    @Test
    fun GameTestState.`kandarin mackerel at catherby`() = task(Fishing::class) {
        // 22: big net can't roll cod (23) yet.
        setLevel("fishing", 22)
        give("big_net")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        npcOp("0_44_53_memberfish", "Big Net", at = CATHERBY_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_mackerel")
        expectOnlyBit(DiaryRegion.Kandarin, 1, "kandarin_easy_count")
    }

    @Test
    fun GameTestState.`kandarin candle from the catherby candle maker`() = task(GenericShopsScript::class, org.rsmod.api.shops.ShopScript::class) {
        give("coins", 100)
        npcOp("candle_maker", "Trade", at = CANDLE_MAKER, expectDialogue = false)
        ifButton("shopmain:items", sub = 1, op = 2, obj = "unlit_candle")
        expectCarrying("unlit_candle")
        expectOnlyBit(DiaryRegion.Kandarin, 2, "kandarin_easy_count")
    }

    @Test
    fun GameTestState.`kandarin flax counts to 5`() = task(Pickable::class) {
        repeat(4) {
            locOp("flax", "Pick", near = FLAX, radius = 6)
            idle(8)
        }
        server("4 of 5") { p ->
            assertEquals(4, AchievementDiaries().progressOf(p, DiaryTask.KandarinFlax), "progress")
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
        locOp("flax", "Pick", near = FLAX, radius = 6)
        idle(8)
        expectOnlyBit(DiaryRegion.Kandarin, 3, "kandarin_easy_count")
    }

    @Test
    fun GameTestState.`kandarin coal truck log`() = task(Agility::class) {
        setLevel("agility", 20)
        standAt(LOG_WEST, teleport = true)
        locOp("mine_log_balance1", "Walk-across", near = LOG, radius = 3)
        idle(10)
        expectOnlyBit(DiaryRegion.Kandarin, 11, "kandarin_easy_count")
    }

    @Test
    fun GameTestState.`the wedge gives kandarin headgear 1 once all easy tasks are done`() =
        task(NorthWestEasyScript::class) {
            // QH KandarinEasy bits 1-11.
            setVarp("kandarin_achievement_diary", 0xFFE)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectCarrying("seers_headband_easy")
            expectCarrying("diary_easy_lamp")
            expectVarbit("kandarin_easy_reward", 1)
            relog()
            expectVarbit("kandarin_easy_count", 11)
            expectVarbit("kandarin_diary_easy_complete", 1)
        }

    // --- Fremennik -------------------------------------------------------------------------

    @Test
    fun GameTestState.`fremennik rock crabs count to 5`() = task(NorthWestEasyScript::class) {
        repeat(4) { npcKilled("horror_rockcrab", at = ROCK_CRABS) }
        server("4 of 5") { p ->
            assertEquals(4, AchievementDiaries().progressOf(p, DiaryTask.FremennikRockCrabs), "progress")
        }
        npcKilled("horror_rockcrab_small", at = ROCK_CRABS)
        expectOnlyBit(DiaryRegion.Fremennik, 3, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik browsing the stonemason`() = task(GenericShopsScript::class) {
        npcOp("poh_stonemason", "Trade", at = STONEMASON, expectDialogue = false)
        server("the shop is open") { check(it.openedShop != null) { "Trade opened no shop" } }
        expectOnlyBit(DiaryRegion.Fremennik, 5, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik snape grass on waterbirth counts to 5`() = task(NorthWestEasyScript::class) {
        repeat(5) { pickUp("snape_grass", near = SNAPE_GRASS, radius = 6) }
        expectOnlyBit(DiaryRegion.Fremennik, 6, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik keldagrim bakery stall`() = task(Thieving::class) {
        setLevel("thieving", 99)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        locOp("dwarf_market_bakery", "Steal-from", near = BAKERY, radius = 3)
        idle(5)
        expectOnlyBit(DiaryRegion.Fremennik, 7, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik bucket at the rellekka well`() = task(WaterSources::class) {
        give("bucket_empty")
        useOnLoc("bucket_empty", "rellekka_well", near = WELL, radius = 3)
        idle(5)
        expectCarrying("bucket_water")
        expectOnlyBit(DiaryRegion.Fremennik, 8, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik entering the troll stronghold`() = task(TrollStronghold::class) {
        standAt(STRONGHOLD_OUTSIDE, teleport = true)
        locOp("troll_stronghold_door", "Enter", near = STRONGHOLD_DOOR, radius = 2)
        idle(4)
        expectOnlyBit(DiaryRegion.Fremennik, 9, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`fremennik burning oak logs in the province`() = task(Firemaking::class) {
        standAt(RELLEKKA_OPEN, teleport = true)
        give("tinderbox")
        give("oak_logs")
        setLevel("firemaking", 15)
        useOnHeld("tinderbox", "oak_logs")
        idle(20)
        expectNotCarrying("oak_logs")
        expectOnlyBit(DiaryRegion.Fremennik, 10, "fremennik_easy_count")
    }

    @Test
    fun GameTestState.`thorodin gives fremennik sea boots 1 once all easy tasks are done`() =
        task(NorthWestEasyScript::class) {
            // QH FremennikEasy bits 1-10.
            setVarp("fremennik_achievement_diary", 0x7FE)
            relogHere()
            talk("viking_frem_diary", at = THORODIN, options = listOf("Bye!"))
            expectCarrying("fremennik_boots_easy")
            expectCarrying("diary_easy_lamp")
            expectVarbit("fremennik_easy_reward", 1)
            relog()
            expectVarbit("fremennik_easy_count", 10)
            expectVarbit("fremennik_diary_easy_complete", 1)
        }

    private companion object {
        val KARAMJA_VARBITS =
            listOf(
                "atjun_easy_swing", "atjun_easy_gold", "atjun_easy_boat_sarim", "atjun_easy_boat_ardy",
                "atjun_easy_cairn", "atjun_easy_fishing", "atjun_easy_tzhaar", "atjun_easy_jogre",
            )

        /** tree_ropeswing1 (2705,3209; loc_transports 2709,3209 -> 2704,3209). */
        val SWING = CoordGrid(2705, 3209, 0)
        val SWING_STAND = CoordGrid(2709, 3209, 0)
        /** goldrock1 (2731-2734, 3223-3227). */
        val GOLD = CoordGrid(2731, 3225, 0)
        val GOLD_STAND = CoordGrid(2732, 3225, 0)
        /** Musa Point's cage/harpoon spot (0_45_49_rarefish world spawn). */
        val MUSA_SPOT = CoordGrid(2923, 3180, 0)
        /** Musa Point's customs officer, the Port Sarim boat. */
        val CUSTOMS = CoordGrid(2950, 3151, 0)
        val SEAWEED = CoordGrid(2755, 3049, 0)
        val POTHOLE_JOGRE = CoordGrid(2831, 9515, 0)
        /** A Karamja jungle jogre's world spawn (outside the Pothole). */
        val SURFACE_JOGRE = CoordGrid(2916, 3062, 0)
        /** Pirate Jackie the Fruit, Brimhaven Agility Arena (Wiki 2809,3193). */
        val JACKIE = CoordGrid(2809, 3193, 0)

        val CATHERBY_SPOT = CoordGrid(2846, 3429, 0)
        val CANDLE_MAKER = CoordGrid(2799, 3440, 0)
        /** Seers' Village flax field (2737-2750 x 3437-3451). */
        val FLAX = CoordGrid(2742, 3444, 0)
        /** mine_log_balance1 (agility.tsv: 2598,3477 <-> 2603,3477). */
        val LOG = CoordGrid(2599, 3477, 0)
        val LOG_WEST = CoordGrid(2598, 3477, 0)
        val WEDGE = CoordGrid(2759, 3476, 0)

        val ROCK_CRABS = CoordGrid(2663, 3716, 0)
        val STONEMASON = CoordGrid(2849, 10185, 0)
        /** Waterbirth Island's west shore snape grass spawns. */
        val SNAPE_GRASS = CoordGrid(2501, 3729, 0)
        /** dwarf_market_bakery (2891,10210). */
        val BAKERY = CoordGrid(2891, 10210, 0)
        /** rellekka_well (2668,3660). */
        val WELL = CoordGrid(2668, 3660, 0)
        val STRONGHOLD_DOOR = CoordGrid(2839, 3689, 0)
        val STRONGHOLD_OUTSIDE = CoordGrid(2840, 3690, 0)
        /** Rellekka's open ground south of the market (the Fremennik Province). */
        val RELLEKKA_OPEN = CoordGrid(2660, 3640, 0)
        val THORODIN = CoordGrid(2659, 3627, 0)
    }
}

/** Diaries pass 2: the tasks hooked in other content (bananas, Cairn Isle, organ, jute, tea, Sherlock, stew). */
@Execution(ExecutionMode.SAME_THREAD)
class NorthWestDiaryEasy2Test {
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

    private fun PlaythroughBuilder.expectKandarinBit(bit: Int) {
        server("Kandarin task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
    }

    @Test
    fun GameTestState.`karamja bananas count to 5`() = task(PiratesTreasure::class) {
        // One tree picked bare: full, four, three, two, one bananas left (each pick swaps the loc).
        for (tree in listOf("bananatreefull", "bananatreefour", "bananatreethree", "bananatreetwo")) {
            locOp(tree, "Pick", near = PLANTATION, radius = 8)
            idle(3)
        }
        expectVarbit("atjun_easy_banana", 4)
        expectVarbit("karamja_easy_count", 0)
        locOp("bananatreeone", "Pick", near = PLANTATION, radius = 8)
        idle(3)
        expectVarbit("atjun_easy_banana", 5)
        expectVarbit("karamja_easy_count", 1)
    }

    @Test
    fun GameTestState.`karamja cairn isle over the rocks`() =
        task(org.rsmod.content.quests.shilovillage.ShiloDungeons::class) {
            setLevel("agility", 99)
            standAt(CAIRN_EAST, teleport = true)
            // From the Karamja side (east of the rocks): a 5% slip at 99 Agility, so retried.
            repeat(3) {
                locOp("zqclimbingrocks", "Climb", near = CAIRN_ROCKS, radius = 3, from = CoordGrid(2793, 2979, 0))
                idle(3)
                server("where the climb left the player") { p -> println("CAIRN after climb: ${p.coords}") }
            }
            expectVarbit("atjun_easy_cairn", 1)
        }

    @Test
    fun GameTestState.`karamja entering the fight pit waiting room`() = task(NorthWestEasyScript::class) {
        standAt(FIGHT_PIT_OUTSIDE, teleport = true)
        locOp("tzhaar_fightpit_door_entrance", "Pass", near = FIGHT_PIT_DOOR, radius = 2)
        idle(2)
        expectVarbit("atjun_easy_tzhaar", 1)
        expectVarbit("karamja_easy_count", 1)
    }

    @Test
    fun GameTestState.`karamja barnaby's ship from brimhaven to ardougne`() =
        task(org.rsmod.content.quests.travel.BarnabyShips::class) {
            give("coins", 30)
            talk("captain_barnaby_karamja", at = BRIMHAVEN_BARNABY, options = listOf("I'd like to go to Ardougne."))
            idle(10)
            expectNotCarrying("coins")
            expectNear(CoordGrid(2683, 3268, 0), radius = 4)
            expectVarbit("atjun_easy_boat_ardy", 1)
        }

    @Test
    fun GameTestState.`kandarin seers' church organ`() = task(NorthWestEasyScript::class) {
        locOp("kr_churchorgan", "Play", near = ORGAN, radius = 3)
        idle(6)
        expectKandarinBit(4)
    }

    @Test
    fun GameTestState.`kandarin jute in the mcgrubor's hops patch`() =
        task(org.rsmod.content.skills.farming.Farming::class) {
            setLevel("farming", 13)
            give("rake")
            give("dibber")
            give("jute_seed", 3)
            locOp("farming_hops_patch_4", "Rake", near = HOPS_PATCH, radius = 3)
            idle(40)
            useOnLoc("jute_seed", "farming_hops_patch_4", near = HOPS_PATCH, radius = 3)
            idle(4)
            expectNotCarrying("jute_seed")
            expectKandarinBit(5)
        }

    @Test
    fun GameTestState.`kandarin galahad's tea`() = task(NorthWestEasyScript::class) {
        talk("brother_galahad", at = GALAHAD, options = listOf("Are you any relation to Sir Galahad?"))
        expectCarrying("cup_of_tea")
        expectKandarinBit(6)
    }

    @Test
    fun GameTestState.`kandarin forester's arms stew`() = task(NorthWestEasyScript::class) {
        give("coins", 20)
        talk("foresters_bartender", at = BARTENDER, options = listOf("What do you have?", "Could I have some stew please?"))
        expectCarrying("stew")
        expectNotCarrying("coins")
        expectKandarinBit(9)
    }

    @Test
    fun GameTestState.`kandarin a pet fish from harry's aquarium`() =
        task(GenericShopsScript::class, org.rsmod.content.skills.fishing.scripts.PetFish::class) {
            setLevel("fishing", 10)
            give("fishbowl_water")
            give("seaweed")
            give("coins", 10)
            useOnHeld("seaweed", "fishbowl_water")
            expectCarrying("fishbowl_water_weed")
            talk("harry", at = HARRY, options = listOf("Can I get a fish for this bowl?", "I'll take it!"))
            expectCarrying("tiny_net")
            expectNotCarrying("coins")
            locOp("aquarium", "Fish-in", near = AQUARIUM, radius = 3)
            idle(6)
            expectNotCarrying("fishbowl_water_weed")
            expectKandarinBit(8)
        }

    @Test
    fun GameTestState.`fremennik changing boots at yrsa's`() = task(GenericShopsScript::class) {
        completeOtherQuest(org.rsmod.content.quests.fremenniktrials.FremennikTrials.FREMENNIK_TRIALS)
        talk("viking_clothing_shopkeeper", at = YRSA, options = listOf("I'd like to change my shoes"))
        server("Fremennik task varps == QH bit 2 only") { p ->
            assertEquals(1L shl 2, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
        }
    }

    @Test
    fun GameTestState.`yrsa serves no outerlander`() = task(GenericShopsScript::class) {
        talk("viking_clothing_shopkeeper", at = YRSA)
        server("no Fremennik bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits") }
    }

    @Test
    fun GameTestState.`fremennik a tiara at the rellekka furnace`() =
        task(org.rsmod.content.skills.crafting.Crafting::class) {
            setLevel("crafting", 23)
            give("tiara_mould")
            give("silver_bar")
            // Used on the furnace with only the tiara mould: the menu lists the tiara alone.
            useOnLoc("silver_bar", "viking_furnace", near = RELLEKKA_FURNACE, radius = 3)
            idle(10)
            expectCarrying("tiara")
            server("Fremennik task varps == QH bit 4 only") { p ->
                assertEquals(1L shl 4, AchievementDiaries().taskBits(p, DiaryRegion.Fremennik), "bits")
            }
        }

    @Test
    fun GameTestState.`kandarin speaking to sherlock`() = task(NorthWestEasyScript::class) {
        talk("sherlock", at = SHERLOCK)
        expectKandarinBit(10)
    }

    private companion object {
        /** The Karamja banana plantation's trees (2906-2930 x 3155-3175). */
        val PLANTATION = CoordGrid(2915, 3163, 0)
        /** zqclimbingrocks (2792, 2978-2980); the Karamja side. */
        val CAIRN_ROCKS = CoordGrid(2792, 2979, 0)
        val CAIRN_EAST = CoordGrid(2795, 2979, 0)
        val ORGAN = CoordGrid(2691, 3461, 0)
        val BRIMHAVEN_BARNABY = CoordGrid(2768, 3227, 0)
        /** tzhaar_fightpit_door_entrance (2399,5176); its north side. */
        val FIGHT_PIT_DOOR = CoordGrid(2399, 5176, 0)
        val FIGHT_PIT_OUTSIDE = CoordGrid(2399, 5178, 0)
        /** farming_hops_patch_4, north of McGrubor's Wood. */
        val HOPS_PATCH = CoordGrid(2664, 3523, 0)
        val GALAHAD = CoordGrid(2613, 3477, 0)
        val BARTENDER = CoordGrid(2692, 3496, 0)
        val SHERLOCK = CoordGrid(2733, 3413, 0)
        val HARRY = CoordGrid(2833, 3444, 0)
        /** viking_furnace (2616,3666), Rellekka. */
        val RELLEKKA_FURNACE = CoordGrid(2616, 3666, 0)
        val YRSA = CoordGrid(2624, 3674, 0)
        /** aquarium (2830-2831 x 3442-3446) in Harry's Fishing Shop. */
        val AQUARIUM = CoordGrid(2831, 3443, 0)
    }
}

/** Diaries pass 2b: one of each workshop elemental (a 4-part mask). */
@Execution(ExecutionMode.SAME_THREAD)
class NorthWestDiaryElementalsTest {
    @Test
    fun GameTestState.`kandarin one of each workshop elemental`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, NorthWestEasyScript::class) {
                npcKilled("elemental_fire", at = FIRE)
                npcKilled("elemental_fire", at = FIRE)
                npcKilled("elemental_earth", at = EARTH)
                npcKilled("elemental_air", at = AIR)
                server("3 of 4 parts") { p ->
                    assertEquals(0b0111, AchievementDiaries().progressOf(p, DiaryTask.KandarinElementals), "mask")
                    assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
                }
                npcKilled("elemental_water", at = WATER)
                server("Kandarin task varps == QH bit 7 only") { p ->
                    assertEquals(1L shl 7, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
                }
            }
        )

    private companion object {
        val FIRE = CoordGrid(2716, 9878, 0)
        val EARTH = CoordGrid(2700, 9875, 0)
        val AIR = CoordGrid(2735, 9891, 0)
        val WATER = CoordGrid(2718, 9904, 0)
    }
}
