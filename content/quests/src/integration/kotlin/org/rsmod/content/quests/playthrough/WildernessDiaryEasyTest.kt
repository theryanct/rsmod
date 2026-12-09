package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.WildernessEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.magearena.WildernessAccess
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.prayer.scripts.AltarPraying
import org.rsmod.content.skills.runecraft.Abyss
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Wilderness Easy (ui 2026-11-30). Each task runs through its REAL hook
 * and the task varp must then hold exactly that Quest Helper bit (WildernessEasy: bits 1-12 of
 * `wilderness_achievement_diary`). Then the Lesser Fanatic's claim (+ relog), and Lundail's runes.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildernessDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Wilderness task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
        expectVarbit("wilderness_easy_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Wilderness task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
    }

    private fun PlaythroughBuilder.drainPrayer() {
        setLevel("prayer", 40)
        server("drain prayer") { it.statSub(stats.prayer, constant = 40, percent = 0) }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, WildernessEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`1 low alchemy at the fountain of rune`() = task(MagicUtilityScript::class) {
        setLevel("magic", 21)
        give("firerune", 3)
        give("naturerune")
        give("iron_dagger")
        standAt(FOUNTAIN, teleport = true)
        castOnHeld("magic_spellbook:low_alchemy", "iron_dagger")
        idle(4)
        expectNotCarrying("iron_dagger")
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`low alchemy away from the fountain sets nothing`() = task(MagicUtilityScript::class) {
        setLevel("magic", 21)
        give("firerune", 3)
        give("naturerune")
        give("iron_dagger")
        standAt(EDGEVILLE_LEVER_STAND, teleport = true)
        castOnHeld("magic_spellbook:low_alchemy", "iron_dagger")
        idle(4)
        expectNotCarrying("iron_dagger")
        expectNoBits()
    }

    @Test
    fun GameTestState.`2 the edgeville lever into the wilderness`() = task(WildernessAccess::class) {
        standAt(EDGEVILLE_LEVER_STAND, teleport = true)
        locOp("edgeville_wildy_lever", "Pull", near = EDGEVILLE_LEVER, radius = 2)
        idle(4)
        expectNear(DESERTED_KEEP, 4)
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`3 praying at the chaos temple altar`() = task(AltarPraying::class) {
        drainPrayer()
        standAt(CHAOS_ALTAR_STAND, teleport = true)
        locOp("chaosaltar", "Pray-at", near = CHAOS_ALTAR, radius = 3)
        idle(3)
        server("prayer restored") { assertEquals(40, it.prayerLvl, "prayer") }
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`4 entering the chaos altar through its ruins`() = task(Runecraft::class) {
        completeOtherQuest(RUNE_MYSTERIES) // the runecrafting altars need Rune Mysteries
        give("chaos_talisman")
        standAt(CHAOS_RUINS_STAND, teleport = true)
        useOnLoc("chaos_talisman", "chaostemple_ruined", near = CHAOS_RUINS, radius = 4)
        idle(4)
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`4 entering the chaos altar through the abyss rift`() =
        task(EnterTheAbyss::class, Runecraft::class, Abyss::class) {
            completeOtherQuest(ENTER_THE_ABYSS)
            npcOp("rcu_zammy_mage1", "Teleport", at = WILD_MAGE, expectDialogue = false)
            idle(4)
            expectNear(ABYSS_CENTRE, 30)
            // Layout 0: the passage is spot 7 (north).
            setVarbit("rcu_abyssal_generator", 0)
            locOp("rcu_blankmodel", "Go-through", near = SPOT_7, radius = 2)
            locOp("abyss_exit_to_chaos", "Exit-through", near = CHAOS_RIFT, radius = 2)
            idle(3)
            server("chaos temple bit set") { p ->
                val bits = AchievementDiaries().taskBits(p, DiaryRegion.Wilderness)
                assertTrue(bits and (1L shl DiaryTask.WildernessChaosTemple.bit) != 0L, "bits $bits")
            }
        }

    @Test
    fun GameTestState.`5 killing a mammoth`() = task {
        kill("wilderness_mammoth", at = MAMMOTH)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 killing an earth warrior beneath edgeville`() = task {
        kill("earthwarrior", at = EARTH_WARRIOR)
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 the demonic ruins restore a prayer point`() = task {
        drainPrayer()
        standAt(DEMONIC_RUINS, teleport = true)
        idle(7)
        server("a point restored") { assertTrue(it.prayerLvl in 1..2, "prayer ${it.prayerLvl}") }
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`7 the demonic ruins at full prayer set nothing`() = task {
        setLevel("prayer", 40)
        standAt(DEMONIC_RUINS, teleport = true)
        idle(7)
        expectNoBits()
    }

    @Test
    fun GameTestState.`8 the lava maze lever into the king black dragon lair and back`() = task(BossArenaScript::class) {
        standAt(LAVA_MAZE_ARRIVAL, teleport = true)
        locOp("dragonkinginlever", "Pull", near = KBD_LEVER_IN, radius = 2)
        idle(4)
        expectNear(LAIR_ARRIVAL, 2)
        expectOnlyBit(8)
        locOp("dragonkingoutlever", "Pull", near = KBD_LEVER_OUT, radius = 2)
        idle(4)
        expectNear(LAVA_MAZE_ARRIVAL, 2)
    }

    @Test
    fun GameTestState.`9 five red spiders' eggs from the wilderness`() = task {
        repeat(4) { pickUp("red_spiders_eggs", near = SPIDER_EGGS, radius = 8) }
        server("4 of 5") { p ->
            assertEquals(4, AchievementDiaries().progressOf(p, DiaryTask.WildernessSpiderEggs), "progress")
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
        pickUp("red_spiders_eggs", near = SPIDER_EGGS, radius = 8)
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`10 mining iron in the wilderness`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(WILD_IRON_STAND, teleport = true)
        locOp("ironrock1", "Mine", near = WILD_IRON, radius = 3)
        idle(40)
        expectCarrying("iron_ore")
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`11 the mage of zamorak's abyss teleport`() = task(EnterTheAbyss::class, Abyss::class) {
        completeOtherQuest(ENTER_THE_ABYSS)
        npcOp("rcu_zammy_mage1", "Teleport", at = WILD_MAGE, expectDialogue = false)
        idle(4)
        expectNear(ABYSS_CENTRE, 30)
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`12 equipping a team cape in the wilderness`() = task {
        give("wilderness_cape_1")
        standAt(WILDERNESS_OPEN, teleport = true)
        wear("wilderness_cape_1")
        expectOnlyBit(12)
    }

    @Test
    fun GameTestState.`a team cape equipped outside the wilderness sets nothing`() = task {
        give("wilderness_cape_1")
        standAt(EDGEVILLE_LEVER_STAND, teleport = true)
        wear("wilderness_cape_1")
        standAt(WILDERNESS_OPEN, teleport = true)
        expectNoBits()
    }

    @Test
    fun GameTestState.`the lesser fanatic gives wilderness sword 1 once all easy tasks are done`() = task {
        // QH WildernessEasy bits 1-12.
        setVarp("wilderness_achievement_diary", 0x1FFE)
        relogHere()
        talk("lesser_fanatic_diary", at = FANATIC, options = listOf("Bye!"))
        expectCarrying("wilderness_sword_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("wilderness_easy_reward", 1)
        relog()
        expectVarbit("wilderness_easy_count", 12)
        expectVarbit("wilderness_diary_easy_complete", 1)
        expectVarbit("wilderness_easy_reward", 1)
    }

    @Test
    fun GameTestState.`lundail's free runes need the easy reward, once a day`() = task {
        npcOp("magearena_runeshop", "Claim-runes", at = LUNDAIL)
        expectVarbit("lundail_last_claimed", 0)
        setVarbit("wilderness_easy_reward", 1)
        npcOp("magearena_runeshop", "Claim-runes", at = LUNDAIL)
        expectVarbit("lundail_last_claimed", 1)
        server("40 of one catalytic rune") { p ->
            val counts = FREE_RUNES.map { name -> p.inv.filterNotNull().filter { it.id == PlaythroughNames.obj(name) }.sumOf { it.count } }
            assertEquals(listOf(40), counts.filter { it > 0 }, "runes $counts")
        }
        npcOp("magearena_runeshop", "Claim-runes", at = LUNDAIL)
        server("no second claim today") { p ->
            val total = FREE_RUNES.sumOf { name -> p.inv.filterNotNull().filter { it.id == PlaythroughNames.obj(name) }.sumOf { it.count } }
            assertEquals(40, total, "runes")
        }
        relog()
        expectVarbit("lundail_last_claimed", 1)
    }

    private companion object {
        val FREE_RUNES = listOf("mindrune", "bodyrune", "cosmicrune", "naturerune", "lawrune", "chaosrune", "deathrune")

        /** Quest Helper's Fountain of Rune zone (3366-3380 x 3890-3902); the obelisk is 3373,3892. */
        val FOUNTAIN = CoordGrid(3375, 3895, 0)
        val EDGEVILLE_LEVER = CoordGrid(3090, 3475, 0)
        val EDGEVILLE_LEVER_STAND = CoordGrid(3090, 3476, 0)
        val DESERTED_KEEP = CoordGrid(3154, 3924, 0)
        /** chaosaltar (cache map 2947,3820), the Chaos Temple. */
        val CHAOS_ALTAR = CoordGrid(2947, 3820, 0)
        val CHAOS_ALTAR_STAND = CoordGrid(2947, 3822, 0)
        /** chaostemple_ruined (3059,3590). */
        val CHAOS_RUINS = CoordGrid(3059, 3590, 0)
        val CHAOS_RUINS_STAND = CoordGrid(3059, 3594, 0)
        val WILD_MAGE = coords("0_48_55_35_35")
        val ABYSS_CENTRE = CoordGrid(3039, 4832, 0)
        val SPOT_7 = CoordGrid(3038, 4853, 0)
        /** abyss_exit_to_chaos (3044,4842). */
        val CHAOS_RIFT = CoordGrid(3044, 4842, 0)
        val MAMMOTH = CoordGrid(3164, 3593, 0)
        val EARTH_WARRIOR = CoordGrid(3118, 9974, 0)
        /** Inside the Wiki's 3272-3303 x 3872-3895 restoration square. */
        val DEMONIC_RUINS = CoordGrid(3288, 3884, 0)
        val KBD_LEVER_IN = CoordGrid(3067, 10253, 0)
        val KBD_LEVER_OUT = CoordGrid(2271, 4680, 0)
        /** The KBD spec's entry landing (content/bosses/specs/king_black_dragon.toml). */
        val LAIR_ARRIVAL = CoordGrid(2271, 4680, 0)
        val LAVA_MAZE_ARRIVAL = CoordGrid(3067, 10254, 0)
        /** The Edgeville Dungeon's Wilderness egg spawns (3117-3129 x 9948-9958). */
        val SPIDER_EGGS = CoordGrid(3122, 9953, 0)
        /** ironrock1 (3104,3570), the Wilderness mining site north of Edgeville. */
        val WILD_IRON = CoordGrid(3104, 3570, 0)
        val WILD_IRON_STAND = CoordGrid(3103, 3570, 0)
        val WILDERNESS_OPEN = CoordGrid(3100, 3540, 0)
        val FANATIC = CoordGrid(3121, 3516, 0)
        /** Lundail's spawn (Mage Arena bank). */
        val LUNDAIL = coords("0_39_73_35_43")
    }
}
