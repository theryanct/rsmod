package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.MuddyChestScript
import org.rsmod.content.other.diaries.WildernessEasyScript
import org.rsmod.content.other.diaries.WildernessGodWarsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.woodcutting.scripts.EntTrunk
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Wilderness Medium (world 2026-12-07): each new hook runs through its real handler and the task
 * varp must then hold exactly that Quest Helper bit (WildernessMedium: bits 13-16, 18-24 of
 * `wilderness_achievement_diary`). GWD landings are checked walkable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildernessDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Wilderness task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
        expectVarbit("wilderness_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Wilderness task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Wilderness), "bits")
        }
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
    fun GameTestState.`22 talking to the emblem trader about emblems`() = task {
        npcOp("emblem_trader", "Talk-to", options = listOf("I'll leave you alone."), at = EMBLEM_TRADER)
        expectOnlyBit(22)
    }

    @Test
    fun GameTestState.`24 opening the muddy chest takes a key and gives the loot`() = task(MuddyChestScript::class) {
        give("muddy_key")
        standAt(MUDDY_CHEST.translateZ(-1), teleport = true)
        locOp("muddy_chestclosed", "Open", near = MUDDY_CHEST, radius = 2)
        idle(3)
        expectNotCarrying("muddy_key")
        expectCarrying("uncut_ruby")
        expectCarrying("chaosrune", 15)
        expectOnlyBit(24)
    }

    @Test
    fun GameTestState.`the muddy chest without a key stays shut`() = task(MuddyChestScript::class) {
        standAt(MUDDY_CHEST.translateZ(-1), teleport = true)
        locOp("muddy_chestclosed", "Open", near = MUDDY_CHEST, radius = 2)
        idle(2)
        expectNotCarrying("uncut_ruby")
        expectNoBits()
    }

    @Test
    fun GameTestState.`15 the wilderness gwd through the jutting wall`() = task(WildernessGodWarsScript::class) {
        setLevel("agility", 60)
        standAt(GWD_SURFACE, teleport = true)
        locOp("wilderness_gwd_entrance", "Enter", near = GWD_ENTRANCE, radius = 4)
        idle(2)
        expectNear(CAVERN, 0, walkable = true)
        standAt(JUTTING_NORTH, teleport = true)
        locOp("wilderness_gwd_agilityobstacle", "Pass", near = JUTTING_WALL, radius = 1)
        idle(2)
        expectNear(JUTTING_SOUTH, 0, walkable = true)
        expectNoBits()
        standAt(AGILITY_SIDE, teleport = true)
        locOp("wilderness_gwd_crevice", "Use", near = AGILITY_CREVICE, radius = 1)
        idle(2)
        expectNear(BANDOS_LANDING, 3, walkable = true)
        expectOnlyBit(15)
        locOp("wilderness_gwd_crevice2", "Use", near = BANDOS_CREVICE, radius = 1)
        idle(2)
        expectNear(AGILITY_SIDE, 2, walkable = true)
    }

    @Test
    fun GameTestState.`15 the wilderness gwd past the boulder`() = task(WildernessGodWarsScript::class) {
        setLevel("strength", 60)
        standAt(BOULDER_EAST, teleport = true)
        npcOp("wilderness_gwd_boulder", "Move", at = BOULDER, expectDialogue = false)
        idle(2)
        expectNear(BOULDER_WEST, 0, walkable = true)
        standAt(STRENGTH_SIDE, teleport = true)
        locOp("wilderness_gwd_crevice", "Use", near = STRENGTH_CREVICE, radius = 1)
        idle(2)
        expectNear(ARMADYL_LANDING, 3, walkable = true)
        expectOnlyBit(15)
    }

    @Test
    fun GameTestState.`the jutting wall needs 60 agility`() = task(WildernessGodWarsScript::class) {
        setLevel("agility", 59)
        standAt(JUTTING_NORTH, teleport = true)
        locOp("wilderness_gwd_agilityobstacle", "Pass", near = JUTTING_WALL, radius = 1)
        idle(2)
        expectNear(JUTTING_NORTH, 0)
    }

    @Test
    fun GameTestState.`16 a lap of the wilderness agility course`() = task(Agility::class) {
        setLevel("agility", 99)
        standAt(PIPE_START, teleport = true)
        locOp("obstical_pipe2", "Squeeze-through", near = PIPE, radius = 2, from = PIPE_START)
        idle(8)
        locOp("obstical_ropeswing2", "Swing-on", near = ROPESWING, radius = 2, from = CoordGrid(3005, 3953, 0))
        idle(4)
        locOp("steppingstone1", "Cross", near = STEPPING_STONE, radius = 2, from = CoordGrid(3002, 3960, 0))
        idle(7)
        locOp("wilderness_log_balance1", "Walk-across", near = LOG, radius = 2, from = CoordGrid(3002, 3945, 0))
        idle(9)
        locOp("wildclimbingrock", "Climb", near = ROCKS, radius = 2, from = CoordGrid(2994, 3937, 0))
        idle(3)
        expectOnlyBit(16)
    }

    @Test
    @Disabled("Ent trunk chop loop never runs in CI (47862202252: no game messages at all); manager 12-07: ship the other Mediums, fix separately (rsmod-BACKLOG.md)")
    fun GameTestState.`14 yew logs from a fallen ent`() = task(EntTrunk::class) {
        setLevel("woodcutting", 70)
        setLevel("attack", 99)
        give("rune_axe")
        kill("wilderness_ent", at = ENT)
        // The trunk the ent leaves is the killer's own (EntTrunk): it must be there to click.
        expectNpc("ent_trunk", near = ENT, radius = 12)
        npcOp("ent_trunk", "Chop", at = ENT, expectDialogue = false, scripted = true)
        idle(100)
        server("the chop produced logs") { p ->
            val held = p.inv.filterNotNull().map { "${it.id}x${it.count}" }
            check(held.size > 1) { "no logs after chopping the trunk; pack=$held at ${p.coords}" }
        }
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`13 mining mithril in the wilderness`() = task(Mining::class) {
        setLevel("mining", 99)
        give("rune_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(WILD_MITHRIL.translateX(1), teleport = true)
        locOp("mithrilrock1", "Mine", near = WILD_MITHRIL, radius = 2)
        idle(40)
        expectCarrying("mithril_ore")
        expectOnlyBit(13)
    }

    @Test
    fun GameTestState.`18 killing a green dragon`() = task {
        npcKilled("green_dragon", at = GREEN_DRAGON, scripted = true)
        expectOnlyBit(18)
    }

    @Test
    fun GameTestState.`19 killing an ankou in the wilderness`() = task {
        npcKilled("wilderness_ankou", at = ANKOU, scripted = true)
        expectOnlyBit(19)
    }

    @Test
    fun GameTestState.`21 killing a bloodveld in the wilderness gwd`() = task {
        npcKilled("godwars_bloodveld", at = WILD_GWD_BLOODVELD, scripted = true)
        expectOnlyBit(21)
    }

    @Test
    fun GameTestState.`a bloodveld in the main god wars dungeon sets nothing`() = task {
        npcKilled("godwars_bloodveld", at = MAIN_GWD_BLOODVELD, scripted = true)
        expectNoBits()
    }

    private companion object {
        val EMBLEM_TRADER = CoordGrid(3096, 3503, 0)
        val MUDDY_CHEST = CoordGrid(3089, 3859, 0)

        val GWD_ENTRANCE = CoordGrid(3016, 3738, 0)
        val GWD_SURFACE = CoordGrid(3017, 3740, 0)
        val CAVERN = CoordGrid(3065, 10159, 3)
        val JUTTING_WALL = CoordGrid(3066, 10148, 3)
        val JUTTING_NORTH = CoordGrid(3066, 10149, 3)
        val JUTTING_SOUTH = CoordGrid(3066, 10147, 3)
        val AGILITY_CREVICE = CoordGrid(3066, 10142, 3)
        val AGILITY_SIDE = CoordGrid(3066, 10143, 3)
        val BANDOS_CREVICE = CoordGrid(3062, 10131, 0)
        val BANDOS_LANDING = CoordGrid(3062, 10132, 0)
        val BOULDER = CoordGrid(3053, 10165, 3)
        val BOULDER_EAST = CoordGrid(3055, 10165, 3)
        val BOULDER_WEST = CoordGrid(3052, 10165, 3)
        val STRENGTH_CREVICE = CoordGrid(3049, 10165, 3)
        val STRENGTH_SIDE = CoordGrid(3050, 10165, 3)
        val ARMADYL_LANDING = CoordGrid(3036, 10158, 0)

        val PIPE = CoordGrid(3004, 3938, 0)
        val PIPE_START = CoordGrid(3004, 3937, 0)
        val ROPESWING = CoordGrid(3005, 3952, 0)
        val STEPPING_STONE = CoordGrid(3001, 3960, 0)
        val LOG = CoordGrid(3001, 3945, 0)
        val ROCKS = CoordGrid(2994, 3936, 0)

        val ENT = CoordGrid(3211, 3690, 0)
        val WILD_MITHRIL = CoordGrid(3055, 3947, 0)
        val GREEN_DRAGON = CoordGrid(3092, 3810, 0)
        val ANKOU = CoordGrid(2960, 3751, 0)
        val WILD_GWD_BLOODVELD = CoordGrid(2956, 10099, 0)
        val MAIN_GWD_BLOODVELD = CoordGrid(2845, 5283, 0)
    }
}
