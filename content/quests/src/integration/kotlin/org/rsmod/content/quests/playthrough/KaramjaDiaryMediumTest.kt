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
import org.rsmod.content.areas.misc.brimhavendungeon.BrimhavenDungeon
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KaramjaMediumScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.shilovillage.LadyOfTheWaves
import org.rsmod.content.quests.shilovillage.ShiloAccess
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.taibwowannai.SaftaDoc
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio.Companion.TAI_BWO_WANNAI_TRIO
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.myarmsbigadventure.MyArmsBigAdventure
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingClock
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.hunter.Pitfalls
import org.rsmod.content.skills.mining.scripts.SpecialRocks
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.travel.charter.Charter
import org.rsmod.content.travel.gliders.GnomeGliders
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Karamja Diary, Medium tier: each task through the real client action, then exactly that task's
 * cache varbit (atjun_med_*, Quest Helper KaramjaMedium) and its synthetic bit; Pirate Jackie's
 * claim; the underground Shilo mine ladder (the medium perk).
 */
@Execution(ExecutionMode.SAME_THREAD) // the fruit tree test skews the shared farming clock
class KaramjaDiaryMediumTest {
    /** [task]'s own varbit is set, the synthetic bits hold only it, and the medium count is 1. */
    private fun PlaythroughBuilder.expectMedium(task: DiaryTask, varbit: String) {
        expectVarbit(varbit, 1)
        server("$task synthetic bit") { p ->
            assertEquals(1L shl task.bit, AchievementDiaries().taskBits(p, DiaryRegion.Karamja), "synthetic bits")
        }
        expectVarbit("karamja_med_count", 1)
    }

    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    /**
     * One free slot ends a gathering auto-repeat after one product (noted gathering off); [held]
     * is how many slots the test already filled.
     */
    private fun PlaythroughBuilder.oneSlotFree(held: Int = 1) {
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", INV_SIZE - 1 - held)
    }

    @Test
    fun GameTestState.`1 a ticket from the agility arena`() = task(BrimhavenArena::class) {
        give("coins", 200)
        npcOp("agilityarena_clerk", "Pay", at = IZZY, expectDialogue = false)
        // The ladder picks the active dispenser at random: the one by the arrival (2805,9579).
        pinRandom(PILLAR_INDEX)
        locOp("agilityarena_ladderdown", "Climb-down", near = ARENA_LADDER, radius = 1)
        idle(3)
        standAt(PILLAR_STAND, teleport = true)
        locOp("agility_ticketpillar", "Tag", near = PILLAR, radius = 1)
        idle(2)
        expectCarrying("agilityarena_ticket_new")
        expectMedium(DiaryTask.KaramjaArenaTicket, "atjun_med_agility")
    }

    @Test
    fun GameTestState.`2 3 the hidden wall from karamja then the rope to crandor`() = task(DragonSlayer::class) {
        setVarp("dragonquest", WRECKED)
        standAt(WALL_SOUTH, teleport = true)
        locOp("dragonsecretdoor", "Open", near = WALL, radius = 1, from = WALL_SOUTH)
        idle(3)
        expectNear(WALL, 0)
        expectVarbit("dragonslayer_crandor_found_secret_door", 1)
        expectMedium(DiaryTask.KaramjaHiddenWall, "atjun_med_volcano")
        // Past the lesser demons (walked in OSRS) to the rope up to Crandor.
        standAt(ROPE_STAND, teleport = true)
        locOp("dragon_slayer_qip_climbing_rope", "Climb", near = ROPE, radius = 1)
        idle(3)
        expectVarbit("atjun_med_crandor", 1)
        expectVarbit("karamja_med_count", 2)
    }

    @Test
    fun GameTestState.`the crandor rope without the wall sets nothing`() = task(DragonSlayer::class) {
        setVarp("dragonquest", WRECKED)
        standAt(ROPE_STAND, teleport = true)
        locOp("dragon_slayer_qip_climbing_rope", "Climb", near = ROPE, radius = 1)
        idle(3)
        expectVarbit("atjun_med_crandor", 0)
    }

    @Test
    fun GameTestState.`the hidden wall stays shut before the wreck`() = task(DragonSlayer::class) {
        setVarp("dragonquest", 7)
        standAt(WALL_SOUTH, teleport = true)
        locOp("dragonsecretdoor", "Open", near = WALL, radius = 1, from = WALL_SOUTH)
        idle(2)
        expectNear(WALL_SOUTH, 0)
        expectVarbit("atjun_med_volcano", 0)
    }

    @Test
    fun GameTestState.`4 hajedy's cart to shilo village`() = task(ShiloAccess::class) {
        setVarp("zombiequeen", SHILO_DONE)
        give("coins", 200)
        npcOp("brimhavencartdriver", "Pay-fare", at = HAJEDY, expectDialogue = false)
        idle(3)
        expectNear(SHILO_CART, 3)
        expectMedium(DiaryTask.KaramjaCart, "atjun_med_cart")
    }

    @Test
    fun GameTestState.`6 cooking a spider on a stick`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("tbw_skewer_stick")
        give("village_spider_carcass")
        useOnHeld("tbw_skewer_stick", "village_spider_carcass")
        idle(3)
        expectCarrying("tbw_spider_on_stick_raw")
        // Wiki: only players who have completed Cook's Assistant may use the Cook's range.
        setVarp("cookquest", 2)
        standAt(LUMBRIDGE_KITCHEN, teleport = true)
        useOnLoc("tbw_spider_on_stick_raw", "cooksquestrange", near = LUMBRIDGE_KITCHEN, radius = 10)
        idle(10)
        expectCarrying("tbw_spider_on_stick_cooked")
        expectMedium(DiaryTask.KaramjaSpider, "atjun_med_spider")
    }

    @Test
    fun GameTestState.`8 a teak log in the hardwood grove`() = task(Woodcutting::class) {
        setLevel("woodcutting", 99)
        give("bronze_axe")
        oneSlotFree()
        standAt(GROVE, teleport = true)
        // Rev 243 has the updated teak (teaktree_update) where the older cache had teaktree (the
        // runner looks the first name up in the real map).
        locOp("teaktree_update|teaktree", "Chop down", near = TEAK, radius = 1)
        idle(60)
        expectCarrying("teak_logs")
        expectMedium(DiaryTask.KaramjaTeak, "atjun_med_teak")
    }

    @Test
    fun GameTestState.`9 a mahogany log in the hardwood grove`() = task(Woodcutting::class) {
        setLevel("woodcutting", 99)
        give("bronze_axe")
        oneSlotFree()
        standAt(GROVE, teleport = true)
        locOp("mahoganytree|mahoganytree_update", "Chop down", near = MAHOGANY, radius = 1)
        idle(80)
        expectCarrying("mahogany_logs")
        expectMedium(DiaryTask.KaramjaMahogany, "atjun_med_mahogany")
    }

    @Test
    fun GameTestState.`10 catching a karambwan`() = task(Fishing::class) {
        setLevel("fishing", 99)
        // Wiki "Karambwan": catching one needs Tai Bwo Wannai Trio (Lubufu's lesson).
        completeOtherQuest(TAI_BWO_WANNAI_TRIO)
        give("tbwt_karambwan_vessel_loaded_with_karambwanji")
        give("tbwt_raw_karambwanji", 10)
        oneSlotFree(held = 2)
        npcOp("0_45_48_karambwan", "Fish", at = KARAMBWAN_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("tbwt_raw_karambwan")
        expectMedium(DiaryTask.KaramjaKarambwan, "atjun_med_karambwan")
    }

    /** Stand-in (manager 2026-12-06): helping Murcaily earns the favour task (no Cleanup minigame). */
    @Test
    fun GameTestState.`5 tai bwo wannai favour from murcaily`() = task(MyArmsBigAdventure::class) {
        completeOtherQuest(JUNGLE_POTION)
        setVarbit("chat_murc", 2) // TaiBwoWannaiVillagers sets it on login.
        talk("tbwcu_murcaily_multinpc", options = listOf("I'd like to help clean up the village."), at = MURCAILY)
        expectMedium(DiaryTask.KaramjaCleanup, "atjun_med_cleanup")
        // Stand-in (manager 2026-12-07): the Cleanup's gout tuber comes with the favour.
        expectCarrying("village_rare_tuber")
    }

    @Test
    fun GameTestState.`20 safta doc makes a jade machete`() = task(SaftaDoc::class) {
        give("village_trade_sticks", 600)
        give("uncut_jade", 2)
        give("jade")
        give("village_rare_tuber")
        setVarbit("chat_safta", 2) // TaiBwoWannaiVillagers sets it on login.
        talk(
            "tbwcu_safta_doc_multinpc",
            at = SAFTA,
            options = listOf("What do you do here?", "Yes, I'd like to get a machete.", "Jade machete.", "Order the Jade machete."),
        )
        expectCarrying("machette_jade")
        expectNotCarrying("village_trade_sticks")
        expectNotCarrying("village_rare_tuber")
        expectNotCarrying("uncut_jade")
        expectNotCarrying("jade")
        expectMedium(DiaryTask.KaramjaMachete, "atjun_med_machette")
    }

    @Test
    fun GameTestState.`safta doc needs the gout tuber`() = task(SaftaDoc::class) {
        give("village_trade_sticks", 300)
        give("uncut_opal", 3)
        setVarbit("chat_safta", 2) // TaiBwoWannaiVillagers sets it on login.
        talk(
            "tbwcu_safta_doc_multinpc",
            at = SAFTA,
            options = listOf("What do you do here?", "Yes, I'd like to get a machete.", "Opal machete.", "Order the Opal machete."),
        )
        expectNotCarrying("machette_opal")
        expectCarrying("village_trade_sticks", 300)
        expectVarbit("atjun_med_machette", 0)
    }

    @Test
    fun GameTestState.`12 the gnome glider to karamja`() = task(GnomeGliders::class) {
        setVarp("grandtree", GRAND_TREE_DONE)
        npcOp("pilot_al_kharid", "Glider", at = AL_KHARID_PILOT, expectDialogue = false)
        ifButton("glidermap:karamja_button")
        idle(10)
        expectNear(GANDIUS, 6)
        expectMedium(DiaryTask.KaramjaGlider, "atjun_med_glider")
    }

    @Test
    fun GameTestState.`13 a healthy fruit tree near brimhaven`() =
        try {
            task(Farming::class) {
                setLevel("farming", 99)
                give("rake")
                give("spade")
                give("plantpot_apple_sapling")
                standAt(FRUIT_STAND, teleport = true)
                server("farming refresh") { player -> FarmingHooks.refresh(player) }
                locOp("farming_fruit_tree_patch_3", "Rake", near = FRUIT_PATCH, radius = 2)
                idle(20)
                useOnLoc("plantpot_apple_sapling", "farming_fruit_tree_patch_3", near = FRUIT_PATCH, radius = 2)
                idle(5)
                // Disease (Wiki "Disease (Farming)", fruit trees 18/128 in 4 cycles): the four
                // end-of-cycle rolls read 127, so the apple tree stays healthy.
                pinRandom(127, 127, 127, 127)
                server("farming clock +1000 min (apple: 6 stages x 160)") { player ->
                    FarmingClock.skewMinutes += 1000
                    FarmingHooks.refresh(player)
                }
                locOp("farming_fruit_tree_patch_3", "Check-health", near = FRUIT_PATCH, radius = 2)
                idle(4)
                expectMedium(DiaryTask.KaramjaFruitTree, "atjun_med_farming")
            }
        } finally {
            FarmingClock.skewMinutes = 0
        }

    @Test
    fun GameTestState.`14 trapping a horned graahk`() = task(Pitfalls::class) {
        setLevel("hunter", 99)
        give("knife")
        give("logs")
        give("hunting_teasing_stick")
        standAt(PIT_WEST, teleport = true)
        locOp("hunting_pitfall_14", "Trap", near = PIT, radius = 1)
        idle(3)
        npcOp("hunting_leopard", "Tease", at = GRAAHK, expectDialogue = false)
        standAt(PIT_WEST, teleport = true)
        locOp("hunting_pitfall_14", "Jump", near = PIT, radius = 1, from = PIT_WEST)
        idle(6)
        locOp("hunting_pitfall_14", "Dismantle", near = PIT, radius = 2)
        idle(3)
        expectCarrying("hunting_graahk_meat")
        expectMedium(DiaryTask.KaramjaGraahk, "atjun_med_graahk")
    }

    @Test
    fun GameTestState.`18 a charter from the karamja shipyard`() = task(Charter::class) {
        give("coins", 200)
        npcOp(
            "sailing_transport_trader_stan_crew_woman2_base",
            "Charter",
            at = SHIPYARD_CREW,
            options = listOf("Musa Point (200 coins)"),
        )
        idle(10)
        expectMedium(DiaryTask.KaramjaShipyardCharter, "atjun_med_charter")
    }

    @Test
    fun GameTestState.`19 a red topaz from a shilo gem rock`() = task(SpecialRocks::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        // One free slot: the gem fills it and the mining loop stops (else it never settles).
        oneSlotFree()
        standAt(GEM_STAND, teleport = true)
        // The first swing's rolls: the success chart (randomDouble 0.0), then the weighted gem
        // (1..128: opal 1-60, jade 61-90, red topaz 91-105).
        pinRandom(0, RED_TOPAZ_ROLL)
        locOpUntil("gemrock", "Mine", near = GEM_ROCK, obj = "uncut_red_topaz", count = 1, radius = 1, attempts = 200)
        expectVarbit("atjun_med_topaz", 1)
    }

    @Test
    fun GameTestState.`pirate jackie gives karamja gloves 2 once all medium tasks are done`() =
        task(BrimhavenArena::class) {
            for (v in EASY_VARBITS) setVarbit(v, 1)
            setVarbit("atjun_easy_banana", 5)
            setVarbit("atjun_easy_seaweed", 5)
            setVarbit("atjun_easy_reward", 1)
            for (v in MEDIUM_VARBITS) setVarbit(v, 1)
            relogHere()
            talk("agilityarena_tickettrader", at = JACKIE)
            expectCarrying("atjun_gloves_med")
            expectCarrying("atjun_med_lamp")
            expectVarbit("atjun_med_reward", 1)
            relog()
            expectVarbit("karamja_med_count", 19)
            expectVarbit("atjun_med_done", 1)
        }

    @Test
    fun GameTestState.`the medium reward opens the underground shilo mine`() = task(KaramjaMediumScript::class) {
        setVarbit("atjun_med_reward", 1)
        standAt(MINE_SURFACE, teleport = true)
        locOp("atjun_ladder_multi", "Climb-down", near = MINE_HOLE, radius = 1)
        idle(3)
        expectNear(MINE_LADDER, 3)
        locOp("atjun_mine_ladder", "Climb-up", near = MINE_LADDER, radius = 1)
        idle(3)
        expectNear(MINE_HOLE, 3)
    }

    @Test
    fun GameTestState.`saniboch takes 875 coins for one visit`() = task(BrimhavenDungeon::class) {
        give("coins", 875)
        npcOp("tribesman_doorman", "Pay", options = listOf("Yes"), at = SANIBOCH)
        expectVarbit("karam_dungeon_entryfee", 1)
        expectNotCarrying("coins")
    }

    @Test
    fun GameTestState.`24 chopping a vine deeper into brimhaven dungeon`() = task(BrimhavenDungeon::class) {
        setLevel("woodcutting", 10)
        give("bronze_axe")
        standAt(VINE1_OUTER, teleport = true)
        // From the outer tile: the runner would otherwise pick the vine's free inner side.
        locOp("karam_dungeon_vineblocking1", "Chop-down", near = VINE1, radius = 1, from = VINE1_OUTER)
        idle(6)
        expectNear(VINE1_INNER, 0)
        expectMedium(DiaryTask.KaramjaVines, "atjun_med_shilo_vines")
    }

    @Test
    fun GameTestState.`the vines need an axe going in but not going out`() = task(BrimhavenDungeon::class) {
        setLevel("woodcutting", 99)
        standAt(VINE1_OUTER, teleport = true)
        locOp("karam_dungeon_vineblocking1", "Chop-down", near = VINE1, radius = 1, from = VINE1_OUTER)
        idle(6)
        expectNear(VINE1_OUTER, 0)
        standAt(VINE1_INNER, teleport = true)
        locOp("karam_dungeon_vineblocking1", "Chop-down", near = VINE1, radius = 1, from = VINE1_INNER)
        idle(4)
        expectNear(VINE1_OUTER, 0)
        expectVarbit("atjun_med_shilo_vines", 0)
    }

    @Test
    fun GameTestState.`25 crossing the lava stepping stones`() = task(BrimhavenDungeon::class) {
        setLevel("agility", 12)
        standAt(STONES_NORTH, teleport = true)
        locOp("karam_dungeon_stone1", "Jump-from", near = STONE1, radius = 1)
        idle(20)
        expectNear(STONES_SOUTH, 0)
        expectMedium(DiaryTask.KaramjaLava, "atjun_med_shilo_lava")
    }

    @Test
    fun GameTestState.`the lava stones need 12 agility from the north`() = task(BrimhavenDungeon::class) {
        setLevel("agility", 11)
        standAt(STONES_NORTH, teleport = true)
        locOp("karam_dungeon_stone1", "Jump-from", near = STONE1, radius = 1)
        idle(6)
        expectNear(STONES_NORTH, 0)
        expectVarbit("atjun_med_shilo_lava", 0)
    }

    @Test
    fun GameTestState.`26 climbing the stairs in brimhaven dungeon`() = task(TransportFallback::class) {
        standAt(STAIRS_FOOT, teleport = true)
        locOp("karam_dungeon_cavestairs", "Walk-up", near = STAIRS, radius = 2)
        idle(4)
        expectNear(STAIRS_TOP, 1)
        expectMedium(DiaryTask.KaramjaStairs, "atjun_med_shilo_stairs")
    }

    @Test
    fun GameTestState.`16 the lady of the waves to port khazard`() = task(LadyOfTheWaves::class) {
        completeOtherQuest(SHILO_VILLAGE)
        give("coins", 100)
        give("karamja_rum")
        standAt(SHANKS_DECK, teleport = true)
        talk("captain_shanks", at = SHANKS, options = listOf("Yes, I'll buy a ticket for the ship.", "Khazard Port please."))
        idle(2)
        expectNear(PORT_KHAZARD, 2)
        expectNotCarrying("shiloshipticket")
        expectNotCarrying("karamja_rum")
        expectMedium(DiaryTask.KaramjaLadyOfTheWaves, "atjun_med_khazard")
    }

    @Test
    fun GameTestState.`seravel's ticket to port sarim sets nothing`() = task(LadyOfTheWaves::class) {
        completeOtherQuest(SHILO_VILLAGE)
        give("coins", 25)
        talk("shiloshiptickets", at = SERAVEL, options = listOf("Yes, that sounds great!"))
        expectCarrying("shiloshipticket")
        expectNotCarrying("coins")
        standAt(SHANKS_DECK, teleport = true)
        talk("captain_shanks", at = SHANKS, options = listOf("Port Sarim please."))
        idle(2)
        expectNear(PORT_SARIM, 2)
        expectVarbit("atjun_med_khazard", 0)
    }

    private companion object {
        /** World spawns (npcs_members_infobox.toml) tribesman_doorman. */
        val SANIBOCH = CoordGrid(2744, 3152, 0)
        /** Cache karam_dungeon_vineblocking1; its loc_transports.tsv row 2689 -> 2691 (out). */
        val VINE1 = CoordGrid(2690, 9564, 0)
        val VINE1_INNER = CoordGrid(2689, 9564, 0)
        val VINE1_OUTER = CoordGrid(2691, 9564, 0)
        /** Cache karam_dungeon_stone1 (north); BrimhavenDungeon.STONE_PATH's ends. */
        val STONE1 = CoordGrid(2649, 9561, 0)
        val STONES_NORTH = CoordGrid(2649, 9562, 0)
        val STONES_SOUTH = CoordGrid(2647, 9557, 0)
        /** Cache karam_dungeon_cavestairs at 2648,9592; loc_transports.tsv 2649,9591 -> 2643,9595,2. */
        val STAIRS = CoordGrid(2648, 9592, 0)
        val STAIRS_FOOT = CoordGrid(2649, 9591, 0)
        val STAIRS_TOP = CoordGrid(2643, 9595, 2)
        /** Captain Shanks's spawn (the ship's deck, plane 1) and a deck tile beside him. */
        val SHANKS = CoordGrid(2763, 2961, 1)
        val SHANKS_DECK = CoordGrid(2763, 2960, 1)
        /** Seravel's spawn (Shilo Village, plane 1). */
        val SERAVEL = CoordGrid(2870, 2973, 1)
        /** charter.tsv berths. */
        val PORT_KHAZARD = CoordGrid(2674, 3143, 0)
        val PORT_SARIM = CoordGrid(3038, 3191, 0)
        /** World spawns (npcs_members_infobox.toml) tbwcu_safta_doc_multinpc. */
        val SAFTA = CoordGrid(0, 43, 48, 39, 30)
        /** MyArmsBigAdventurePlaythroughTest's Murcaily spawn (toml). */
        val MURCAILY = CoordGrid(0, 44, 48, 0, 12)
        const val WRECKED = 8
        const val SHILO_DONE = 15
        const val GRAND_TREE_DONE = 160
        /** Dispensers sorted by z then x (BrimhavenArena): 2805,9579 is index 19. */
        const val PILLAR_INDEX = 19
        const val RED_TOPAZ_ROLL = 95
        const val INV_SIZE = 28

        /** Cap'n Izzy No-Beard and the hut ladder (0_43_49_57_57). */
        val IZZY = CoordGrid(2809, 3193, 0)
        val ARENA_LADDER = CoordGrid(2809, 3194, 0)
        val PILLAR = CoordGrid(2805, 9579, 3)
        /** On the pillar's 5x5 platform (agility_wall ring 2803-2807 x 9577-9581). */
        val PILLAR_STAND = CoordGrid(2804, 9580, 3)

        /** dragonsecretdoor (wall on the south edge of 2836,9600); Karamja side to the south. */
        val WALL = CoordGrid(2836, 9600, 0)
        val WALL_SOUTH = CoordGrid(2836, 9599, 0)
        val ROPE = CoordGrid(2833, 9657, 0)
        val ROPE_STAND = CoordGrid(2833, 9656, 0)

        /** Hajedy (0_43_50_29_14) and the Shilo cart stop (ShiloAccess). */
        val HAJEDY = CoordGrid(2781, 3214, 0)
        val SHILO_CART = CoordGrid(2834, 2950, 0)

        val LUMBRIDGE_KITCHEN = CoordGrid(3210, 3214, 0)

        /** The Hardwood Grove (inside the doors at 2817,3083). */
        val GROVE = CoordGrid(2824, 3082, 0)
        val TEAK = CoordGrid(2826, 3084, 0)
        val MAHOGANY = CoordGrid(2821, 3083, 0)

        /** 0_45_48_karambwan's spawn (0_45_48_19_47). */
        val KARAMBWAN_SPOT = CoordGrid(2899, 3119, 0)

        /** pilot_al_kharid (0_51_50_16_12) and Gandius's landing (GnomeGliders). */
        val AL_KHARID_PILOT = CoordGrid(3280, 3212, 0)
        val GANDIUS = CoordGrid(2970, 2972, 0)

        /** farming_fruit_tree_patch_3, Brimhaven (FarmingData patch fruit_brimhaven). */
        val FRUIT_PATCH = CoordGrid(2764, 3212, 0)
        val FRUIT_STAND = CoordGrid(2766, 3212, 0)

        /** hunting_pitfall_14 (2771,3004) and a horned graahk spawn (0_43_46_15_61). */
        val PIT = CoordGrid(2771, 3004, 0)
        val PIT_WEST = CoordGrid(2769, 3004, 0)
        val GRAAHK = CoordGrid(2767, 3005, 0)

        /** A Trader Crewmember at the Karamja shipyard (0_46_47_57_25). */
        val SHIPYARD_CREW = CoordGrid(3001, 3033, 0)

        /** Shilo Village's surface gem rocks (gemrock 2821,3000). */
        val GEM_ROCK = CoordGrid(2821, 3000, 0)
        val GEM_STAND = CoordGrid(2822, 3000, 0)

        /** Pirate Jackie the Fruit, Brimhaven Agility Arena (Wiki 2809,3193). */
        val JACKIE = CoordGrid(2809, 3193, 0)

        /** atjun_ladder_multi (2825,2998) and atjun_mine_ladder underground (2838,9388). */
        val MINE_HOLE = CoordGrid(2825, 2998, 0)
        val MINE_SURFACE = CoordGrid(2825, 2997, 0)
        val MINE_LADDER = CoordGrid(2838, 9388, 0)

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
    }
}
