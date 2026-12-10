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
import org.rsmod.content.other.diaries.KandarinMediumScript
import org.rsmod.content.other.diaries.NorthWestEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.elementalworkshop1.ElementalWorkshopI
import org.rsmod.content.quests.elementalworkshop2.ElementalWorkshopII
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingClock
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.fletching.Fletching
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.thieving.ThievingChests
import org.rsmod.content.travel.fairyrings.FairyRingScript
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kandarin Medium (skilling 2026-12-06). Each task runs through its REAL hook; the region's task
 * varps (`kandarin_achievement_diary`, Quest Helper KandarinMedium bits 12-25) must then hold
 * exactly that task's bit. The Barbarian course lap (bit 12) is checked by the agility module's
 * AgilityCourseRunnerTest, which runs the real lap. Barbarian Assault is a Ryan-style stand-in (2026-12-06, talking
 * to Captain Cain); the claim tests set the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KandarinDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kandarin task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
        expectVarbit("kandarin_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Kandarin task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kandarin), "bits")
        }
    }

    /** Only the Medium tier's bits (12-25): a bass catch can also net an Easy-tier mackerel. */
    private fun PlaythroughBuilder.expectMediumBits(vararg bits: Int) {
        server("Kandarin medium bits == ${bits.toList()}") { p ->
            val medium = AchievementDiaries().taskBits(p, DiaryRegion.Kandarin) and ALL_MEDIUM.toLong()
            assertEquals(bits.fold(0L) { m, b -> m or (1L shl b) }, medium, "medium bits")
        }
    }

    private fun PlaythroughBuilder.expectSteps(task: DiaryTask, mask: Int) {
        server("$task step mask $mask") { p ->
            assertEquals(mask, AchievementDiaries().progressOf(p, task), "steps")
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

    @Test
    fun GameTestState.`13 a superantipoison from scratch in seers' village`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 48)
        give("vial_water")
        give("irit_leaf")
        give("unicorn_horn_dust")
        standAt(SEERS_BANK, teleport = true)
        useOnHeld("irit_leaf", "vial_water", expectDialogue = true)
        idle(3)
        expectCarrying("iritvial")
        expectSteps(DiaryTask.KandarinSuperAntipoison, 0b01)
        expectNoBits()
        useOnHeld("unicorn_horn_dust", "iritvial", expectDialogue = true)
        idle(3)
        expectCarrying("3dose2antipoison")
        expectOnlyBit(13)
    }

    @Test
    fun GameTestState.`a superantipoison from an unfinished potion made elsewhere sets nothing`() =
        task(Herblore::class) {
            completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
            setLevel("herblore", 48)
            give("vial_water")
            give("irit_leaf")
            give("unicorn_horn_dust")
            useOnHeld("irit_leaf", "vial_water", expectDialogue = true)
            idle(3)
            standAt(SEERS_BANK, teleport = true)
            useOnHeld("unicorn_horn_dust", "iritvial", expectDialogue = true)
            idle(3)
            expectCarrying("3dose2antipoison")
            expectNoBits()
        }

    @Test
    fun GameTestState.`15 grappling from the water obelisk island to catherby`() = task(KandarinMediumScript::class) {
        setLevel("agility", 36)
        setLevel("strength", 22)
        setLevel("ranged", 39)
        give("xbows_crossbow_mithril")
        give("xbows_grapple_tip_bolt_mithril_rope")
        wear("xbows_crossbow_mithril")
        wear("xbows_grapple_tip_bolt_mithril_rope")
        standAt(OBELISK_ISLAND, teleport = true)
        locOp("xbows_beach_to_island_tree_basic", "Grapple", near = CROSSBOW_TREE, radius = 2, from = OBELISK_ISLAND)
        idle(4)
        expectNear(GRAPPLE_LANDING, radius = 1)
        expectOnlyBit(15)
    }

    @Test
    fun GameTestState.`the crossbow tree barehanded at 72 agility crosses without the task`() = task(KandarinMediumScript::class) {
        setLevel("agility", 72)
        standAt(OBELISK_ISLAND, teleport = true)
        locOp("xbows_beach_to_island_tree_basic", "Grapple", near = CROSSBOW_TREE, radius = 2, from = OBELISK_ISLAND)
        idle(4)
        expectNear(GRAPPLE_LANDING, radius = 1)
        expectNoBits()
    }

    /** Ryan-style stand-in 2026-12-06: talking to Captain Cain. */
    @Test
    fun GameTestState.`22 talking to captain cain`() = task(KandarinMediumScript::class) {
        npcOp("barbassault_barbarian_captain", "Talk-to", at = CAPTAIN_CAIN)
        idle(3)
        expectOnlyBit(22)
    }

    @Test
    fun GameTestState.`14 entering the ranging guild`() = task(KandarinMediumScript::class) {
        setLevel("ranged", 40)
        standAt(KandarinMediumScript.RANGING_GUILD_OUTSIDE, teleport = true)
        locOp("ranging_guild_door", "Open", near = RANGING_GUILD_DOOR, radius = 2, side = Side.North)
        idle(3)
        expectNear(KandarinMediumScript.RANGING_GUILD_INSIDE, radius = 0)
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`the ranging guild door refuses below 40 ranged`() = task(KandarinMediumScript::class) {
        setLevel("ranged", 39)
        standAt(KandarinMediumScript.RANGING_GUILD_OUTSIDE, teleport = true)
        locOp("ranging_guild_door", "Open", near = RANGING_GUILD_DOOR, radius = 2, side = Side.North)
        idle(3)
        expectNear(KandarinMediumScript.RANGING_GUILD_OUTSIDE, radius = 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`16 a bass caught and cooked in catherby`() = task(Fishing::class, Cooking::class) {
        setLevel("fishing", 99)
        setLevel("cooking", 99)
        give("big_net")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        npcOp("0_44_53_memberfish", "Big Net", at = CATHERBY_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_bass")
        expectSteps(DiaryTask.KandarinBass, 0b01)
        expectMediumBits()
        useOnLoc("raw_bass", "range", near = CATHERBY_RANGE, radius = 10, expectDialogue = true)
        idle(200)
        expectCarrying("bass")
        expectMediumBits(16)
    }

    @Test
    fun GameTestState.`a bass cooked in catherby without one caught there sets nothing`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("raw_bass")
        useOnLoc("raw_bass", "range", near = CATHERBY_RANGE, radius = 10)
        idle(10)
        expectCarrying("bass")
        expectNoBits()
    }

    @Test
    fun GameTestState.`17 teleport to camelot`() = task(MagicUtilityScript::class) {
        setLevel("magic", 45)
        give("airrune", 5)
        give("lawrune")
        ifButton("magic_spellbook:camelot_teleport")
        idle(8)
        expectNear(CAMELOT_LANDING, radius = 1)
        expectOnlyBit(17)
    }

    @Test
    fun GameTestState.`18 a maple shortbow strung in seers' bank`() = task(Fletching::class) {
        setLevel("fletching", 50)
        give("unstrung_maple_shortbow")
        give("bow_string")
        standAt(SEERS_BANK, teleport = true)
        useOnHeld("bow_string", "unstrung_maple_shortbow", expectDialogue = true)
        idle(4)
        expectCarrying("maple_shortbow")
        expectOnlyBit(18)
    }

    @Test
    fun GameTestState.`a maple shortbow strung outside the bank sets nothing`() = task(Fletching::class) {
        setLevel("fletching", 50)
        give("unstrung_maple_shortbow")
        give("bow_string")
        useOnHeld("bow_string", "unstrung_maple_shortbow", expectDialogue = true)
        idle(4)
        expectCarrying("maple_shortbow")
        expectNoBits()
    }

    @Test
    fun GameTestState.`19 limpwurt root from the catherby flower patch`() =
        try {
            task(Farming::class) {
                setLevel("farming", 26)
                server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
                give("rake")
                give("dibber")
                give("limpwurt_seed")
                server("farming refresh") { p -> FarmingHooks.refresh(p) }
                locOp("farming_flower_patch_2", "Rake", near = CATHERBY_FLOWERS, radius = 3)
                idle(40)
                useOnLoc("limpwurt_seed", "farming_flower_patch_2", near = CATHERBY_FLOWERS, radius = 3)
                idle(4)
                expectNotCarrying("limpwurt_seed")
                expectNoBits()
                // Growth (4 cycles of 5 minutes) is skipped with the farming clock: test setup.
                server("farming clock +25 min") { p ->
                    FarmingClock.skewMinutes += 25
                    FarmingHooks.refresh(p)
                }
                locOp("farming_flower_patch_2", "Pick", near = CATHERBY_FLOWERS, radius = 3)
                idle(4)
                expectCarrying("limpwurt_root")
                expectOnlyBit(19)
            }
        } finally {
            FarmingClock.skewMinutes = 0
        }

    @Test
    fun GameTestState.`20 a mind helmet at the workshop workbench`() =
        task(ElementalWorkshopI::class, ElementalWorkshopII::class) {
            give("elem_mind_bar")
            give("hammer")
            give("elemental_workshop_helm_book")
            standAt(WORKBENCH, teleport = true)
            useOnLoc("elem_mind_bar", "elemental_workshop_workbench", near = WORKBENCH, radius = 3)
            idle(3)
            expectCarrying("elem_mind_helm")
            expectOnlyBit(20)
        }

    @Test
    fun GameTestState.`21 a fire giant in the waterfall dungeon`() = task(KandarinMediumScript::class) {
        npcKilled("firegiant", at = WATERFALL_FIRE_GIANT)
        expectOnlyBit(21)
    }

    @Test
    fun GameTestState.`a fire giant outside the waterfall dungeon sets nothing`() = task(KandarinMediumScript::class) {
        npcKilled("firegiant3", at = OTHER_FIRE_GIANT)
        expectNoBits()
    }

    @Test
    fun GameTestState.`23 stealing from the hemenster chest`() = task(ThievingChests::class) {
        setLevel("thieving", 47)
        locOp("pickchest3", "Search for traps", near = HEMENSTER_CHEST, radius = 3)
        idle(6)
        expectOnlyBit(23)
    }

    @Test
    fun GameTestState.`24 the fairy ring to mcgrubor's wood`() = task(FairyRingScript::class) {
        setVarbit("fairyring_permission", 1)
        setVarbit("fairyring_use", 1)
        give("dramen_staff")
        wear("dramen_staff")
        standAt(ZANARIS_RING, teleport = true)
        locOp("fairyring_homehub", "Configure", near = ZANARIS_RING)
        setVarbit("fairyring_1", 0)
        setVarbit("fairyring_2", 0)
        setVarbit("fairyring_3", 0)
        // ALS: A (dial 1 as is), L (dial 2 once), S (dial 3 once).
        ifButton("fairyrings:2_clockwise")
        ifButton("fairyrings:3_clockwise")
        ifButton("fairyrings:confirm")
        idle(8)
        expectNear(MCGRUBORS_RING, radius = 3)
        expectOnlyBit(24)
    }

    @Test
    fun GameTestState.`25 coal by the coal trucks`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(COAL_STAND, teleport = true)
        locOp("coalrock1", "Mine", near = COAL, radius = 2)
        idle(60)
        expectCarrying("coal")
        expectOnlyBit(25)
    }

    @Test
    fun GameTestState.`the wedge gives kandarin headgear 2 after the easy claim`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class) {
            setVarp("kandarin_achievement_diary", ALL_EASY_AND_MEDIUM)
            relogHere()
            // The Easy claim first, then the Medium one.
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectCarrying("seers_headband_easy")
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectCarrying("seers_headband_medium")
            expectCarrying("diary_med_lamp")
            expectVarbit("kandarin_medium_reward", 1)
            relog()
            expectVarbit("kandarin_med_count", 14)
            expectVarbit("kandarin_diary_medium_complete", 1)
        }

    @Test
    fun GameTestState.`the wedge refuses the medium claim before the easy tasks`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class) {
            setVarp("kandarin_achievement_diary", ALL_MEDIUM)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Bye!"))
            expectNotCarrying("seers_headband_medium")
            expectVarbit("kandarin_medium_reward", 0)
        }

    @Test
    fun GameTestState.`the wedge replaces lost headgear 2`() =
        task(NorthWestEasyScript::class, KandarinMediumScript::class) {
            setVarp("kandarin_achievement_diary", ALL_EASY_AND_MEDIUM)
            setVarbit("kandarin_easy_reward", 1)
            setVarbit("kandarin_medium_reward", 1)
            relogHere()
            talk("seers_diary_wedge", at = WEDGE, options = listOf("Can I have some more headgear?", "Bye!"))
            expectCarrying("seers_headband_medium")
            expectNotCarrying("seers_headband_easy")
        }

    @Test
    fun GameTestState.`the flax keeper swaps 60 flax notes a day after the medium tier`() =
        task(KandarinMediumScript::class) {
            setVarp("kandarin_achievement_diary", ALL_EASY_AND_MEDIUM)
            relogHere()
            give("cert_flax", 120)
            npcOp("diary_flax_keeper", "Exchange", at = FLAX_KEEPER, options = listOf("Agree"))
            expectCarrying("cert_bow_string", 60)
            expectCarrying("cert_flax", 60)
            // Once a day.
            npcOp("diary_flax_keeper", "Exchange", at = FLAX_KEEPER)
            expectCarrying("cert_flax", 60)
        }

    @Test
    fun GameTestState.`the flax keeper swaps 30 flax notes after the easy tier`() = task(KandarinMediumScript::class) {
        setVarp("kandarin_achievement_diary", ALL_EASY)
        relogHere()
        give("cert_flax", 30)
        npcOp("diary_flax_keeper", "Talk-to", at = FLAX_KEEPER, options = listOf("Agree"))
        expectCarrying("cert_bow_string", 30)
        expectNotCarrying("cert_flax")
    }

    @Test
    fun GameTestState.`the baxtorian falls ropes after the medium claim and waterfall quest`() =
        task(KandarinMediumScript::class) {
            completeOtherQuest(WATERFALL_QUEST)
            setVarbit("kandarin_medium_reward", 1)
            standAt(WATERFALL_ISLAND, teleport = true)
            locOp("diary_waterfall_rope_rock", "Take", near = ROPE_ROCK, radius = 6)
            idle(3)
            expectNear(KandarinMediumScript.ROPE_ROCK_LANDING, radius = 0)
            locOp("diary_waterfall_rope_tree", "Take", near = ROPE_TREE, radius = 4)
            idle(3)
            expectNear(KandarinMediumScript.ROPE_TREE_LANDING, radius = 0)
        }

    /** The locked side: the reward claimed, the Waterfall Quest not done: the rope refuses, no swing. */
    @Test
    fun GameTestState.`the baxtorian falls rope refuses before the waterfall quest`() =
        task(KandarinMediumScript::class) {
            setVarbit("kandarin_medium_reward", 1)
            standAt(WATERFALL_ISLAND, teleport = true)
            locOp("diary_waterfall_rope_rock", "Take", near = ROPE_ROCK, radius = 6)
            idle(3)
            expectMessage("You need to complete the Waterfall Quest to use this rope.")
            expectNear(WATERFALL_ISLAND, radius = 6)
        }

    private companion object {
        /** Quest Helper KandarinMedium obIsland (2833-2849 x 3415-3427), its north shore. */
        val OBELISK_ISLAND = CoordGrid(2842, 3426, 0)
        /** Cache map: xbows_beach_to_island_tree_basic (2x2) on the Catherby shore. */
        val CROSSBOW_TREE = CoordGrid(2841, 3434, 0)
        val GRAPPLE_LANDING = CoordGrid(2841, 3433, 0)
        /** Wiki infobox "Captain Cain" map x=2534 y=3570. */
        val CAPTAIN_CAIN = CoordGrid(2534, 3570, 0)
        /** QH KandarinEasy bits 1-11 / KandarinMedium bits 12-25. */
        const val ALL_EASY = 0xFFE
        const val ALL_MEDIUM = 0x3FFF000
        const val ALL_EASY_AND_MEDIUM = ALL_EASY or ALL_MEDIUM


        /** Inside Quest Helper's Seers' bank zone (2721-2730 x 3490-3495). */
        val SEERS_BANK = CoordGrid(2725, 3492, 0)
        val RANGING_GUILD_DOOR = CoordGrid(2658, 3438, 0)
        val CATHERBY_SPOT = CoordGrid(2846, 3429, 0)
        val CATHERBY_RANGE = CoordGrid(2817, 3444, 0)
        val CAMELOT_LANDING = CoordGrid(2757, 3479, 0)
        /** farming_flower_patch_2 (Catherby, next to Dantaera). */
        val CATHERBY_FLOWERS = CoordGrid(2809, 3463, 0)
        val WORKBENCH = CoordGrid(2717, 9887, 0)
        /** Wiki "Fire giant" LocLine, Waterfall Dungeon. */
        val WATERFALL_FIRE_GIANT = CoordGrid(2575, 9891, 0)
        /** A world-spawned firegiant3 outside the Waterfall Dungeon (the nearest real spawn, 2402,9780). */
        val OTHER_FIRE_GIANT = coords("0_37_152_34_52")
        val HEMENSTER_CHEST = CoordGrid(2639, 3424, 0)
        val ZANARIS_RING = CoordGrid(2412, 4434, 0)
        /** Wiki "Fairy ring" ALS: McGrubor's Wood. */
        val MCGRUBORS_RING = CoordGrid(2644, 3495, 0)
        val COAL = CoordGrid(2576, 3478, 0)
        val COAL_STAND = CoordGrid(2577, 3478, 0)
        val WEDGE = CoordGrid(2759, 3476, 0)
        val FLAX_KEEPER = CoordGrid(2744, 3443, 0)
        /** Hudon's island (where the raft lands, WaterfallQuestPlaythroughTest). */
        val WATERFALL_ISLAND = CoordGrid(2512, 3481, 0)
        val ROPE_ROCK = CoordGrid(2511, 3477, 0)
        val ROPE_TREE = CoordGrid(2513, 3465, 0)
    }
}
