package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KourendEasyScript
import org.rsmod.content.quests.clientofkourend.VeosBoat
import org.rsmod.content.quests.arceuuslibrary.ArceuusLibrary
import org.rsmod.content.quests.arceuuslibrary.ArceuusLibraryLayout
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.ArceuusLibraryShelves
import org.rsmod.content.quests.framework.NpcBarriers
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.construction.Construction
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Kourend & Kebos Easy (skilling 2026-12-06, from ui's 3c842d876). Each
 * built task runs through its REAL hook and the task varp must then hold exactly that Quest Helper
 * bit (KourendEasy: bits 1-12 of `kourend_achievement_diary`), Arceuus Library (3) and the
 * Shayzien Agility Course (10) included. Then Elise's claim (+ relog), Rada's
 * blessing 1's teleports and the Hosidius Kitchen range gate.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KourendDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kourend task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
        expectVarbit("kourend_easy_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, KourendEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`1 mining iron at mount karuulm`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(KARUULM_IRON_STAND, teleport = true)
        locOp("ironrock1", "Mine", near = KARUULM_IRON, radius = 3)
        idle(40)
        expectCarrying("iron_ore")
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`2 killing a hosidius sand crab`() = task {
        npcKilled("zeah_sandcrab", at = HOSIDIUS_SAND_CRAB)
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`a varlamore sand crab sets nothing`() = task {
        npcKilled("zeah_sandcrab", at = VARLAMORE_SAND_CRAB)
        server("no Kourend bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
    }

    @Test
    fun GameTestState.`4 stealing from a hosidius fruit stall`() = task(Thieving::class) {
        setLevel("thieving", 99)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        standAt(FRUIT_STALL_STAND, teleport = true)
        locOp("hos_fruit_stall_02", "Steal-from", near = FRUIT_STALL, radius = 3)
        idle(5)
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`5 browsing the warrens general store`() = task(GenericShopsScript::class, NpcBarriers::class) {
        // No ShopScript: its shop_main close hook clears openedShop when the server step closes the
        // idle modal (the Fremennik stonemason test does the same).
        npcOp("warrens_shopkeeper", "Trade", at = WARRENS_SHOPKEEPER, expectDialogue = false)
        server("the shop is open") { check(it.openedShop != null) { "Trade opened no shop" } }
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 veos's boat to land's end`() = task(VeosBoat::class) {
        // X Marks the Spot complete (its quest varbit) and Port Sarim's travel Veos shown.
        setVarbit("cluequest", 8)
        setVarbit("veos_sarim_vis", 4)
        npcOp("veos_sarim", "Land's End", at = VEOS_SARIM, expectDialogue = false)
        idle(8)
        expectNear(LANDS_END, 6)
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 praying at the kourend castle altar`() = task(AltarPraying::class) {
        setLevel("prayer", 40)
        server("drain prayer") { it.statSub(stats.prayer, constant = 40, percent = 0) }
        standAt(CASTLE_ALTAR_STAND, teleport = true)
        locOp("slug2_altar_saradomin", "Pray", near = CASTLE_ALTAR, radius = 3)
        idle(3)
        server("prayer restored") { assertEquals(40, it.prayerLvl, "prayer") }
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`8 digging up saltpetre`() = task {
        // The deposits are placed on login (the cache map has none).
        relogHere()
        give("spade")
        standAt(SALTPETRE_STAND, teleport = true)
        locOp("hosidius_saltpetre_1", "Dig", near = SALTPETRE, radius = 3)
        idle(4)
        expectCarrying("hosidius_saltpetre")
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`9 entering the house from hosidius`() = task(Construction::class) {
        // poh_house_location low bits: index 3 = Hosidius (PohHouse.LOCATIONS).
        setVarp("poh_house_location", 3)
        standAt(POH_PORTAL_STAND, teleport = true)
        locOp("poh_kourend_portal", "Home", near = POH_PORTAL, radius = 3)
        idle(4)
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`11 a strength potion in the deeper lode`() = task(Herblore::class) {
        questGates(false)
        setLevel("herblore", 12)
        give("tarrominvial")
        give("limpwurt_root")
        standAt(DEEPER_LODE, teleport = true)
        useOnHeld("limpwurt_root", "tarrominvial")
        idle(4)
        expectCarrying("3dose1strength")
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`12 a trout from the river molch`() = task(Fishing::class) {
        // 20-29: the rod spot's lure only rolls trout (salmon is 30).
        setLevel("fishing", 20)
        give("fly_fishing_rod")
        give("feather", 50)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 24)
        npcOp("0_19_57_freshfish", "Lure", at = RIVER_MOLCH_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_trout")
        expectOnlyBit(12)
    }

    @Test
    fun GameTestState.`3 a book found for villia and handed in`() = task(ArceuusLibraryShelves::class, ArceuusLibrary::class) {
        talk("arceuus_library_customer_2", at = VILLIA, options = listOf("Sure, what book do you want?"))
        server("villia asked for a book; it sits on the test shelf") { p ->
            assertEquals(1, ArceuusLibraryLayout.customerOf(p), "customer")
            val book = ArceuusLibraryLayout.requestedBook(p)
            check(book in 0 until 16) { "no book asked for" }
            ArceuusLibraryLayout.pin(book, SHELF)
        }
        locOp(SHELF_LOC, "Search", near = SHELF, radius = 1)
        idle(4)
        server("the requested book was found") { p ->
            val id = ArceuusLibraryLayout.bookObjId(ArceuusLibraryLayout.requestedBook(p))
            assertEquals(1, p.inv.indices.count { p.inv[it]?.id == id }, "book carried")
        }
        talk("arceuus_library_customer_2", at = VILLIA)
        expectCarrying("arceuus_library_reward")
        expectVarbit("zeah_library_bookhunter", 0)
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`10 a lap of the shayzien basic course`() = task(Agility::class) {
        setLevel("agility", 1)
        standAt(SHAYZIEN_START, teleport = true)
        locOp("shayzien_agility_both_start_ladder", "Climb", near = SHZ_LADDER, radius = 1)
        idle(4)
        expectNear(SHZ_LADDER_TOP, 0)
        locOp("shayzien_agility_both_rope_climb", "Climb", near = SHZ_MONKEYBARS, radius = 1, from = SHZ_BARS_STAND)
        idle(10)
        expectNear(SHZ_BARS_END, 0)
        locOp("shayzien_agility_both_rope_walk", "Cross", near = SHZ_ROPE_1, radius = 1, from = SHZ_BARS_END)
        idle(11)
        expectNear(SHZ_ROPE_1_END, 0)
        locOp("shayzien_agility_low_bar_climb", "Climb", near = SHZ_BAR, radius = 1, from = SHZ_BAR_STAND)
        idle(7)
        expectNear(SHZ_BAR_END, 0)
        locOp("shayzien_agility_low_rope_walk_1", "Cross", near = SHZ_ROPE_2, radius = 1, from = SHZ_BAR_END)
        idle(16)
        expectNear(SHZ_ROPE_2_END, 0)
        locOp("shayzien_agility_low_rope_walk_2", "Cross", near = SHZ_ROPE_3, radius = 1, from = SHZ_ROPE_2_END)
        idle(14)
        expectNear(SHZ_ROPE_3_END, 0)
        locOp("shayzien_agility_low_end_jump", "Jump", near = SHZ_GAP, radius = 1, from = SHZ_GAP_STAND)
        idle(4)
        expectNear(SHZ_LANDING, 0)
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`elise gives rada's blessing 1 once all easy tasks are done`() = task {
        // QH KourendEasy bits 1-12 (each has its own hook test above).
        setVarp("kourend_achievement_diary", 0x1FFE)
        relogHere()
        talk("elise_kourend_kebos_diary", at = ELISE, options = listOf("Bye!"))
        expectCarrying("zeah_blessing_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("kourend_easy_reward", 1)
        relog()
        expectVarbit("kourend_easy_count", 12)
        expectVarbit("kourend_diary_easy_complete", 1)
        expectVarbit("kourend_easy_reward", 1)
    }

    @Test
    fun GameTestState.`rada's blessing 1 teleports to the kourend woodland three times a day`() = task {
        give("zeah_blessing_easy")
        repeat(3) {
            standAt(ELISE, teleport = true)
            heldOp("zeah_blessing_easy", "Kourend Woodland", expectDialogue = false)
            idle(5)
            expectNear(WOODLAND, 4)
        }
        standAt(ELISE, teleport = true)
        heldOp("zeah_blessing_easy", "Kourend Woodland", expectDialogue = false)
        idle(5)
        expectNear(ELISE, 2)
        expectVarbit("zeah_blessing_woodland_teleport", 3)
        relog()
        expectVarbit("zeah_blessing_woodland_teleport", 3)
    }

    @Test
    fun GameTestState.`the hosidius kitchen range needs the easy diary`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("raw_shrimp")
        useOnLoc("raw_shrimp", "iznot_clay_range", near = HOSIDIUS_KITCHEN, radius = 10)
        idle(5)
        expectCarrying("raw_shrimp")
        // QH KourendEasy bits 1-12: the tier is complete.
        setVarp("kourend_achievement_diary", 0x1FFE)
        relogHere()
        useOnLoc("raw_shrimp", "iznot_clay_range", near = HOSIDIUS_KITCHEN, radius = 10)
        idle(8)
        expectNotCarrying("raw_shrimp")
        expectCarrying("shrimp")
    }

    private companion object {
        /** ironrock1 at the Mount Karuulm mine (1275,3814). */
        val KARUULM_IRON = CoordGrid(1275, 3814, 0)
        val KARUULM_IRON_STAND = CoordGrid(1274, 3814, 0)
        /** zeah_sandcrab world spawns: Hosidius beach / Varlamore's coast. */
        val HOSIDIUS_SAND_CRAB = CoordGrid(1676, 3477, 0)
        val VARLAMORE_SAND_CRAB = CoordGrid(1585, 2918, 0)
        /** hos_fruit_stall_02 (1767,3597). */
        val FRUIT_STALL = CoordGrid(1767, 3597, 0)
        val FRUIT_STALL_STAND = CoordGrid(1766, 3597, 0)
        /** Batch 135 moved him 64 tiles west to the real tile (the general store icon 1776,10146). */
        val WARRENS_SHOPKEEPER = coords("0_27_158_49_35")
        val VEOS_SARIM = coords("0_47_50_46_53")
        val LANDS_END = CoordGrid(1495, 3403, 0)
        /** slug2_altar_saradomin (1617,3672, the castle's top floor). */
        val CASTLE_ALTAR = CoordGrid(1617, 3672, 2)
        val CASTLE_ALTAR_STAND = CoordGrid(1617, 3674, 2)
        /** The first Wiki saltpetre pin (KourendEasyScript.DEPOSITS). */
        val SALTPETRE = CoordGrid(1708, 3545, 0)
        val SALTPETRE_STAND = CoordGrid(1708, 3547, 0)
        /** poh_kourend_portal (1740,3515). */
        val POH_PORTAL = CoordGrid(1740, 3515, 0)
        val POH_PORTAL_STAND = CoordGrid(1742, 3517, 0)
        /** Inside Quest Helper's The Deeper Lode zone (1562-1569 x 3752-3765). */
        val DEEPER_LODE = CoordGrid(1565, 3758, 0)
        /** River Molch's rod spot (0_19_57_55_59). */
        val RIVER_MOLCH_SPOT = CoordGrid(1271, 3707, 0)
        val ELISE = CoordGrid(1648, 3665, 0)
        val WOODLAND = CoordGrid(1555, 3456, 0)
        /** Villia's spawn (0_25_59_27_39) and a bottom-floor bookcase beside her. */
        val VILLIA = CoordGrid(1627, 3815, 0)
        const val SHELF_LOC = "archeuus_library_bookcase_g1_middle_01"
        val SHELF = CoordGrid(1621, 3823, 0) // bookcases.tsv row (exact loc origin)
        /** Shayzien Agility Course, basic tier (agility.tsv rows; cache loc tiles). */
        val SHAYZIEN_START = CoordGrid(1554, 3630, 0)
        val SHZ_LADDER = CoordGrid(1554, 3631, 0)
        val SHZ_LADDER_TOP = CoordGrid(1554, 3632, 3)
        val SHZ_MONKEYBARS = CoordGrid(1552, 3633, 3)
        /** Plane-3 decking beside the bars' start. */
        val SHZ_BARS_STAND = CoordGrid(1553, 3633, 3)
        val SHZ_BARS_END = CoordGrid(1537, 3633, 2)
        val SHZ_ROPE_1 = CoordGrid(1536, 3633, 2)
        val SHZ_ROPE_1_END = CoordGrid(1528, 3633, 2)
        val SHZ_BAR = CoordGrid(1523, 3640, 2)
        val SHZ_BAR_STAND = CoordGrid(1523, 3639, 2)
        val SHZ_BAR_END = CoordGrid(1524, 3644, 3)
        val SHZ_ROPE_2 = CoordGrid(1525, 3644, 3)
        val SHZ_ROPE_2_END = CoordGrid(1540, 3644, 2)
        val SHZ_ROPE_3 = CoordGrid(1541, 3644, 2)
        val SHZ_ROPE_3_END = CoordGrid(1552, 3644, 2)
        val SHZ_GAP = CoordGrid(1554, 3641, 2)
        val SHZ_GAP_STAND = CoordGrid(1554, 3642, 2)
        val SHZ_LANDING = CoordGrid(1554, 3639, 0)
        /** Wiki "Hosidius Kitchen" map pin (its two ranges). */
        val HOSIDIUS_KITCHEN = CoordGrid(1679, 3618, 0)
    }
}
