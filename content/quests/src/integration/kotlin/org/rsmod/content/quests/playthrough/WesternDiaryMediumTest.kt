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
import org.rsmod.content.other.diaries.WesternEasyScript
import org.rsmod.content.other.diaries.WesternMediumScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.eaglespeak.EaglesPeak
import org.rsmod.content.quests.eaglespeak.EaglesPeak.Companion.EAGLES_PEAK
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.farming.SpiritTrees
import org.rsmod.content.skills.firemaking.scripts.Firemaking
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.hunter.Pitfalls
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.travel.gliders.GnomeGliders
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Western Provinces Medium (skilling 2026-12-07). Each task runs through its REAL hook; the
 * region's task varps (`western_achievement_diary`, Quest Helper WesternMedium bits 12-24) must
 * then hold exactly that task's bit. Pest Control (intermediate), the 125-kill chompy hat, the
 * chocolate bomb, the Gnome Restaurant and the crystal saw are blocked (BACKLOG): the claim test
 * sets the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WesternDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Western task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
        expectVarbit("western_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Western task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
    }

    private fun PlaythroughBuilder.expectSteps(task: DiaryTask, mask: Int) {
        server("$task step mask $mask") { p ->
            assertEquals(mask, AchievementDiaries().progressOf(p, task), "steps")
        }
    }

    /** One gather, not an endless one: no auto-resume, no noted gathering. */
    private fun PlaythroughBuilder.plainGathering() {
        server("plain gathering") {
            it.setFeature(Feature.NotedGathering, false)
            it.setFeature(Feature.AutoResumeGathering, false)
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
    fun GameTestState.`12 the stronghold rocks out to otto's grotto`() = task(Agility::class) {
        completeOtherQuest(GRAND_TREE)
        setLevel("agility", 37)
        standAt(ROCKS_TOP, teleport = true)
        locOp("gnome_stronghold_sc_rock_top", "Climb", near = ROCKS_TOP, radius = 1)
        idle(6)
        expectNear(ROCKS_BOTTOM, radius = 1)
        expectOnlyBit(12)
    }

    @Test
    fun GameTestState.`the stronghold rocks need the grand tree`() = task(Agility::class) {
        setLevel("agility", 37)
        standAt(ROCKS_TOP, teleport = true)
        locOp("gnome_stronghold_sc_rock_top", "Climb", near = ROCKS_TOP, radius = 1)
        idle(6)
        expectNear(ROCKS_TOP, radius = 1)
        expectNoBits()
    }

    @Test
    fun GameTestState.`13 the spirit tree to the gnome stronghold`() = task(SpiritTrees::class) {
        completeOtherQuest(TREE_GNOME_VILLAGE)
        locOp("spirittree_small", "Travel", near = GE_SPIRIT_TREE, settle = false)
        idle(2)
        // The "Spirit Tree Locations" list (menu:lj_layer1): row 1 is the Gnome Stronghold from
        // the Grand Exchange (SpiritTreeData.network order, the tree you stand at left out).
        pauseButton("menu:lj_layer1", 1)
        idle(3)
        expectNear(STRONGHOLD_SPIRIT_TREE, radius = 5)
        expectOnlyBit(13)
    }

    /**
     * A Feldip pit (`hunting_pitfall_9`, cache map 2552,2904) holding a caught creature: its state
     * varbit set to full (setup); the Dismantle op is the real catch (pits 7-11 hold larupias).
     */
    @Test
    fun GameTestState.`14 a spined larupia from a feldip pitfall`() = task(Pitfalls::class) {
        setLevel("hunter", 31)
        setVarbit("hunt_pitfall_state9", 3)
        standAt(FELDIP_PIT.translate(-1, 0), teleport = true)
        locOp("hunting_pitfall_9", "Dismantle", near = FELDIP_PIT, radius = 1)
        idle(3)
        expectCarrying("hunting_larupia_meat")
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`15 bass on ape atoll`() = task(Fishing::class) {
        setLevel("fishing", 99)
        give("big_net")
        plainGathering()
        npcOp("0_42_42_memberfish", "Big Net", at = APE_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_bass")
        expectOnlyBit(15)
    }

    @Test
    fun GameTestState.`16 teak chopped and burnt on ape atoll`() = task(Woodcutting::class, Firemaking::class) {
        setLevel("woodcutting", 99)
        setLevel("firemaking", 99)
        give("bronze_axe")
        give("tinderbox")
        give("bronze_bar", 25) // A full pack but one slot: the gathering stops after one.
        plainGathering()
        standAt(APE_TEAK_STAND, teleport = true)
        locOp("teaktree", "Chop down|Chop", near = APE_TEAK, radius = 1)
        idle(60)
        expectCarrying("teak_logs")
        expectSteps(DiaryTask.WesternApeTeak, 0b01)
        expectNoBits()
        standAt(APE_TEAK_STAND, teleport = true)
        useOnHeld("tinderbox", "teak_logs")
        idle(20)
        expectOnlyBit(16)
    }

    @Test
    fun GameTestState.`teak burnt on ape atoll without chopping it there sets nothing`() = task(Firemaking::class) {
        setLevel("firemaking", 99)
        give("tinderbox")
        give("teak_logs")
        standAt(APE_TEAK_STAND, teleport = true)
        useOnHeld("tinderbox", "teak_logs")
        idle(20)
        expectNotCarrying("teak_logs")
        expectNoBits()
    }

    @Test
    fun GameTestState.`18 the gnome glider to the feldip hills`() = task(GnomeGliders::class) {
        completeOtherQuest(GRAND_TREE)
        completeOtherQuest(ONE_SMALL_FAVOUR)
        npcOp("pilot_al_kharid", "Glider", at = AL_KHARID_PILOT, expectDialogue = false)
        ifButton("glidermap:ogrearea_button")
        idle(12)
        expectNear(LEMANTOLLY_UNDRI, radius = 4)
        expectOnlyBit(18)
    }

    @Test
    fun GameTestState.`20 the eagle from eagles' peak to the jungle eyrie`() =
        task(EaglesPeak::class) {
            setOtherQuestState(EAGLES_PEAK, EaglesPeak.COMPLETE)
            give("rope")
            npcOp("eaglepeak_eagle_jungle", "Quick-travel", at = PEAK_JUNGLE_EAGLE, expectDialogue = false)
            idle(4)
            expectNear(JUNGLE_EYRIE_LANDING, radius = 3)
            expectOnlyBit(20)
        }

    @Test
    fun GameTestState.`24 gold ore underneath the grand tree`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        give("bronze_bar", 26) // A full pack but one slot: the gathering stops after one.
        plainGathering()
        standAt(GRAND_TREE_GOLD.translate(0, -1), teleport = true)
        locOp("goldrock1", "Mine", near = GRAND_TREE_GOLD, radius = 1)
        idle(60)
        expectCarrying("gold_ore")
        expectOnlyBit(24)
    }

    @Test
    fun GameTestState.`the elder gnome child gives western banner 2 after the easy claim`() =
        task(WesternEasyScript::class, WesternMediumScript::class) {
            setVarp("western_achievement_diary", ALL_EASY_AND_MEDIUM)
            relogHere()
            talk("western_gnome_child_diary", at = ELDER_GNOME_CHILD, options = listOf("Bye!"))
            expectCarrying("western_banner_easy")
            talk("western_gnome_child_diary", at = ELDER_GNOME_CHILD, options = listOf("Bye!"))
            expectCarrying("western_banner_medium")
            expectCarrying("diary_med_lamp")
            expectVarbit("western_medium_reward", 1)
            relog()
            expectVarbit("western_med_count", 13)
            expectVarbit("western_diary_medium_complete", 1)
        }

    @Test
    fun GameTestState.`rantz gives 50 ogre arrows a day after the medium tier`() = task(WesternEasyScript::class) {
        setVarp("western_achievement_diary", ALL_EASY_AND_MEDIUM)
        npcOp("rantz_pre_quest", "Claim-arrows", at = RANTZ)
        expectCarrying("ogre_arrow", 50)
        expectVarbit("western_rantz_arrows", 1)
    }

    /** Stand-in (Ryan Easy rule, manager 2026-12-07): the intermediate lander's gangplank at 70+ combat. */
    @Test
    fun GameTestState.`17 crossing the intermediate lander gangplank`() = task(WesternMediumScript::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
        locOp("pest_lander_gangplank_2", "Cross", near = INTERMEDIATE_GANGPLANK, radius = 3)
        idle(3)
        expectOnlyBit(17)
    }

    @Test
    fun GameTestState.`the intermediate gangplank below 70 combat sets nothing`() = task(WesternMediumScript::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 60)
        locOp("pest_lander_gangplank_2", "Cross", near = INTERMEDIATE_GANGPLANK, radius = 3)
        idle(3)
        expectNoBits()
    }

    /**
     * Gnome cooking end to end (Wiki "Chocolate bomb" steps 1-5): dough in the mould, bake, Prepare
     * with 4 chocolate bars + equa leaves, bake (the mould comes back), then chocolate dust and two
     * pots of cream, on the Grand Tree's first-floor range.
     */
    @Test
    fun GameTestState.`21 a chocolate bomb at the grand tree`() = task(Cooking::class) {
        setLevel("cooking", 42)
        standAt(GRAND_TREE_RANGE.translateX(-1), teleport = true)
        give("gianne_dough")
        give("gnomebowl_mould")
        give("chocolate_bar", 4)
        give("equa_leaves")
        give("chocolate_dust")
        give("pot_of_cream", 2)
        useOnHeld("gianne_dough", "gnomebowl_mould")
        expectCarrying("raw_gnomebowl")
        useOnLoc("raw_gnomebowl", "range", near = GRAND_TREE_RANGE, radius = 2)
        idle(6)
        expectCarrying("half_baked_bowl")
        heldOp("half_baked_bowl", "Prepare", expectDialogue = true)
        idle(2)
        expectCarrying("aluft_half_baked_choc_bomb")
        expectNotCarrying("chocolate_bar")
        useOnLoc("aluft_half_baked_choc_bomb", "range", near = GRAND_TREE_RANGE, radius = 2)
        idle(6)
        expectCarrying("aluft_baked_choc_bomb")
        expectCarrying("gnomebowl_mould")
        useOnHeld("chocolate_dust", "aluft_baked_choc_bomb")
        idle(2)
        expectCarrying("chocolate_bomb")
        expectNotCarrying("pot_of_cream")
        expectOnlyBit(21)
    }

    private companion object {
        /** Cache map: the range on the Grand Tree's first floor (Quest Helper's strongholdFirst zone). */
        val GRAND_TREE_RANGE = CoordGrid(2482, 3479, 1)
        /** Cache pest_lander_gangplank_2 (the intermediate lander) at the Void Knights' Outpost. */
        val INTERMEDIATE_GANGPLANK = CoordGrid(2643, 2644, 0)
        /** Easy bits 1-11 and Medium bits 12-24 (Quest Helper WesternEasy / WesternMedium). */
        const val ALL_EASY_AND_MEDIUM = 0x1FFFFFE

        /** Cache map: gnome_stronghold_sc_rock_top / _bottom (the agility.tsv row's sides). */
        val ROCKS_TOP = CoordGrid(2487, 3515, 0)
        val ROCKS_BOTTOM = CoordGrid(2489, 3520, 0)
        /** Cache map: spirittree_small at the Grand Exchange. */
        val GE_SPIRIT_TREE = CoordGrid(3184, 3509, 0)
        /** SpiritTreeData's Gnome Stronghold tree. */
        val STRONGHOLD_SPIRIT_TREE = CoordGrid(2460, 3445, 0)
        /** Cache map: hunting_pitfall_9 in the Feldip hunter area. */
        val FELDIP_PIT = CoordGrid(2552, 2904, 0)
        /** world-spawns npcs_members_infobox.toml 0_42_42_memberfish (0_42_42_6_18). */
        val APE_SPOT = CoordGrid(2694, 2706, 0)
        /** Cache map: teaktree on Ape Atoll (Quest Helper WesternMedium's 2773,2698). */
        val APE_TEAK = CoordGrid(2773, 2698, 0)
        val APE_TEAK_STAND = CoordGrid(2772, 2698, 0)
        /** world-spawns npcs_infobox.toml pilot_al_kharid (0_51_50_16_12). */
        val AL_KHARID_PILOT = CoordGrid(3280, 3212, 0)
        /** GnomeGliders' LemantollyUndri arrival. */
        val LEMANTOLLY_UNDRI = CoordGrid(2544, 2970, 0)
        /** quests npcs.toml eaglepeak_eagle_jungle on the peak (3_31_77_39_33). */
        val PEAK_JUNGLE_EAGLE = CoordGrid(2023, 4961, 3)
        /** EaglesPeak's Eyrie.Jungle landing. */
        val JUNGLE_EYRIE_LANDING = CoordGrid(2515, 9320, 0)
        /** Cache map: goldrock1 under the Grand Tree. */
        val GRAND_TREE_GOLD = CoordGrid(2490, 9909, 0)
        val ELDER_GNOME_CHILD = CoordGrid(2467, 3459, 0)
        val RANTZ = CoordGrid(2628, 2979, 0)
    }
}
