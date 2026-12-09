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
import org.rsmod.content.other.diaries.WesternHardScript
import org.rsmod.content.other.diaries.WesternMediumScript
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.rovingelves.RovingElves.Companion.ROVING_ELVES
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.firemaking.scripts.Firemaking
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Western Provinces Hard (skilling 2026-12-07): each task runs through its REAL hook; the region's
 * task varps (Quest Helper WesternHard: `western_achievement_diary` bits 25-31,
 * `western_achievement_diary2` bits 0-5 = 32-37) must then hold exactly that task's bit. Zulrah
 * is blocked: the claim test sets the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WesternDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Western task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Western), "bits")
        }
        expectVarbit("western_hard_count", 1)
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
    fun GameTestState.`25 an elf archer killed with a crystal bow`() = task(WesternHardScript::class) {
        setLevel("ranged", 70)
        setLevel("agility", 50)
        completeOtherQuest(ROVING_ELVES) // the crystal bow's equip requirement (Wiki)
        give("crystal_bow")
        wear("crystal_bow")
        npcKilled("mourning_guard_range", at = ELF)
        expectOnlyBit(25)
    }

    @Test
    fun GameTestState.`an elf killed without a crystal bow sets nothing`() = task(WesternHardScript::class) {
        npcKilled("mourning_guard_range", at = ELF)
        expectNoBits()
    }

    @Test
    fun GameTestState.`26 a monkfish cooked in piscatoris`() = task(Cooking::class) {
        setLevel("cooking", 99)
        give("raw_monkfish")
        useOnLoc("raw_monkfish", "swan_stove", near = PISCATORIS_RANGE, radius = 6)
        idle(10)
        expectCarrying("monkfish")
        expectOnlyBit(26)
    }

    /** Stand-in (Ryan Easy rule): the veteran lander's gangplank at 100+ combat. */
    @Test
    fun GameTestState.`27 crossing the veteran lander gangplank`() = task(WesternHardScript::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "prayer")) setLevel(stat, 99)
        locOp("pest_lander_gangplank_3", "Cross", near = VETERAN_GANGPLANK, radius = 3)
        idle(3)
        expectOnlyBit(27)
    }

    @Test
    fun GameTestState.`the veteran gangplank below 100 combat sets nothing`() = task(WesternHardScript::class) {
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 70)
        locOp("pest_lander_gangplank_3", "Cross", near = VETERAN_GANGPLANK, radius = 3)
        idle(3)
        expectNoBits()
    }

    @Test
    fun GameTestState.`30 mahogany chopped and burnt on ape atoll`() = task(Woodcutting::class, Firemaking::class) {
        setLevel("woodcutting", 99)
        setLevel("firemaking", 99)
        give("bronze_axe")
        give("tinderbox")
        give("bronze_bar", 25) // A full pack but one slot: the gathering stops after one.
        plainGathering()
        locOp("mahoganytree", "Chop down|Chop", near = APE_MAHOGANY, radius = 1)
        idle(120)
        expectCarrying("mahogany_logs")
        expectSteps(DiaryTask.WesternApeMahogany, 0b01)
        expectNoBits()
        standAt(APE_FIRE_TILE, teleport = true)
        useOnHeld("tinderbox", "mahogany_logs")
        idle(20)
        expectOnlyBit(30)
    }

    @Test
    fun GameTestState.`mahogany burnt on ape atoll without chopping it there sets nothing`() = task(Firemaking::class) {
        setLevel("firemaking", 99)
        give("tinderbox")
        give("mahogany_logs")
        standAt(APE_FIRE_TILE, teleport = true)
        useOnHeld("tinderbox", "mahogany_logs")
        idle(20)
        expectNotCarrying("mahogany_logs")
        expectNoBits()
    }

    @Test
    fun GameTestState.`31 adamantite mined in tirannwn`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        give("bronze_bar", 26)
        plainGathering()
        locOp("adamantiterock1", "Mine", near = TIRANNWN_ROCK, radius = 1)
        idle(120)
        expectCarrying("adamantite_ore")
        expectOnlyBit(31)
    }

    @Test
    fun GameTestState.`29 a lap of the ape atoll agility course`() = task(Agility::class) {
        setLevel("agility", 48)
        give("mm_monkey_greegree_for_small_ninja_monkey")
        heldOp("mm_monkey_greegree_for_small_ninja_monkey", "Hold") // The greegree's equip op.
        standAt(APE_START, teleport = true)
        locOp("100_ilm_stepping_stone", "Jump-to", near = APE_STONE, radius = 1)
        idle(4)
        expectNear(APE_STONE_END, 0)
        locOp("100_ilm_climbable_tree", "Climb", near = APE_TREE, radius = 1)
        idle(4)
        expectNear(APE_TREE_TOP, 0)
        locOp("100_ilm_monkeybars_start", "Swing across|Swing Across", near = APE_BARS, radius = 1)
        idle(8)
        expectNear(APE_BARS_END, 0)
        locOp("100_ilm_cliff_climb_1", "Climb-up", near = APE_SLOPE, radius = 1)
        idle(5)
        expectNear(APE_SLOPE_END, 0)
        standAt(APE_ROPE_STAND, teleport = true)
        locOp("100_ilm_rope_swing", "Swing", near = APE_ROPE, radius = 3)
        idle(6)
        expectNear(APE_ROPE_END, 0)
        standAt(APE_TREE2_STAND, teleport = true)
        locOp("100_ilm_agility_tree_base", "Climb-down", near = APE_TREE2, radius = 2)
        idle(6)
        expectNear(APE_END, 0)
        expectOnlyBit(29)
    }

    @Test
    fun GameTestState.`the ape atoll course refuses a player without a ninja greegree`() = task(Agility::class) {
        setLevel("agility", 48)
        standAt(APE_START, teleport = true)
        locOp("100_ilm_stepping_stone", "Jump-to", near = APE_STONE, radius = 1)
        idle(4)
        expectNear(APE_START, 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`36 teleport to ape atoll`() = task(MagicUtilityScript::class) {
        setLevel("magic", 64)
        setVarbit("hundred_ilm_quest", 50) // Ape Atoll Teleport needs RFD's Awowogei (unlock gates)
        give("lawrune", 2)
        give("firerune", 2)
        give("waterrune", 2)
        give("banana")
        ifButton("magic_spellbook:ape_teleport")
        idle(8)
        expectOnlyBit(36)
    }

    @Test
    fun GameTestState.`37 pickpocketing a gnome`() = task(Thieving::class) {
        setLevel("thieving", 99)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        // A pickpocket can fail (stun); a few tries, as a player would.
        repeat(4) {
            npcOp("gnome", "Pickpocket", at = GNOME, expectDialogue = false)
            idle(12)
        }
        expectOnlyBit(37)
    }

    /** Stand-in (Ryan Easy rule, manager 2026-12-07): Rantz's Claim-hats, no kill count. */
    @Test
    fun GameTestState.`33 claiming a chompy hat from rantz`() = task(WesternEasyScript::class) {
        setOtherQuestState(BIG_CHOMPY, BigChompy.COMPLETE)
        npcOp("rantz_post_quest", "Claim-hats", at = RANTZ)
        idle(2)
        expectCarrying("cbhat1")
        server("hard chompy hat ticked") { p ->
            assertEquals(true, AchievementDiaries().isDone(p, DiaryTask.WesternChompyHat300), "done")
        }
        expectVarbit("western_hard_count", 1)
    }

    @Test
    fun GameTestState.`the elder gnome child gives western banner 3 after the medium claim`() =
        task(WesternEasyScript::class, WesternMediumScript::class, WesternHardScript::class) {
            setVarp("western_achievement_diary", ALL_EASY_MEDIUM_HARD1)
            setVarp("western_achievement_diary2", ALL_HARD2)
            setVarbit("western_easy_reward", 1)
            setVarbit("western_medium_reward", 1)
            relogHere()
            talk("western_gnome_child_diary", at = ELDER_GNOME_CHILD, options = listOf("Bye!"))
            expectCarrying("western_banner_hard")
            expectCarrying("diary_hard_lamp")
            expectVarbit("western_hard_reward", 1)
            relog()
            expectVarbit("western_hard_count", 13)
            expectVarbit("western_diary_hard_complete", 1)
        }

    @Test
    fun GameTestState.`rantz gives 100 ogre arrows a day after the hard tier`() = task(WesternEasyScript::class) {
        setVarp("western_achievement_diary", ALL_EASY_MEDIUM_HARD1)
        setVarp("western_achievement_diary2", ALL_HARD2)
        npcOp("rantz_pre_quest", "Claim-arrows", at = RANTZ)
        expectCarrying("ogre_arrow", 100)
    }

    private companion object {
        /** Quest Helper WesternHard's elfCrystalBow step (an Elf Archer near Lletya). */
        val ELF = CoordGrid(2333, 3171, 0)
        /** Cache map: swan_stove in the Piscatoris Fishing Colony. */
        val PISCATORIS_RANGE = CoordGrid(2316, 3668, 0)
        /** Cache map: pest_lander_gangplank_3 (the veteran lander). */
        val VETERAN_GANGPLANK = CoordGrid(2637, 2653, 0)
        /** Cache map: mahoganytree on Ape Atoll (Quest Helper WesternHard's 2718,2710). */
        val APE_MAHOGANY = CoordGrid(2717, 2709, 0)
        val APE_FIRE_TILE = CoordGrid(2719, 2706, 0)
        /** Cache map: adamantiterock1 in Tirannwn (Quest Helper's rocks at 2277-2280,3157-3161). */
        val TIRANNWN_ROCK = CoordGrid(2279, 3159, 0)
        /** npcs_members.toml: a gnome at 0_37_52_32_28. */
        val GNOME = CoordGrid(37 * 64 + 32, 52 * 64 + 28, 0)
        /** Cache map: the 100_ilm_* course locs; landings follow the Wiki's course line. */
        val APE_START = CoordGrid(2755, 2742, 0)
        val APE_STONE = CoordGrid(2754, 2742, 0)
        val APE_STONE_END = CoordGrid(2753, 2742, 0)
        val APE_TREE = CoordGrid(2753, 2741, 0)
        val APE_TREE_TOP = CoordGrid(2752, 2741, 2)
        val APE_BARS = CoordGrid(2752, 2741, 2)
        val APE_BARS_END = CoordGrid(2747, 2741, 0)
        val APE_SLOPE = CoordGrid(2746, 2741, 0)
        val APE_SLOPE_END = CoordGrid(2742, 2741, 0)
        val APE_ROPE = CoordGrid(2752, 2731, 0)
        val APE_ROPE_STAND = CoordGrid(2751, 2732, 0)
        val APE_ROPE_END = CoordGrid(2756, 2731, 0)
        val APE_TREE2 = CoordGrid(2757, 2734, 0)
        val APE_TREE2_STAND = CoordGrid(2757, 2733, 0)
        val APE_END = CoordGrid(2770, 2747, 0)
        val ELDER_GNOME_CHILD = CoordGrid(2467, 3459, 0)
        val RANTZ = CoordGrid(2628, 2979, 0)
        /** QH WesternEasy bits 1-11, Medium 12-24, Hard 25-31 (varp 1) and 0-5 (varp 2). */
        const val ALL_EASY_MEDIUM_HARD1 = 0x1FFFFFE or (0x7F shl 25)
        const val ALL_HARD2 = 0x3F
    }
}
