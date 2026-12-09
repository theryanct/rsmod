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
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingClock
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.prayer.scripts.Ectofuntus
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Diary gaps, Morytania (skilling 2026-12-08): hollow bark (Medium 14), the Swamp Boaty from the
 * Hollows (Medium 18), Guthix balance (Medium 22, with silver dust from the Ectofuntus grinder) and
 * Harmony Island's watermelons (Hard 25).
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class DiaryGapsMoryTest {
    private fun GameTestState.task(vararg scripts: KClass<out PluginScript>, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    private fun PlaythroughBuilder.expectBits(bits: Long) {
        server("morytania task bits") { p -> assertEquals(bits, AchievementDiaries().taskBits(p, DiaryRegion.Morytania), "bits") }
    }

    /** One free slot ends the gathering auto-repeat after one product (KaramjaDiaryMediumTest). */
    private fun PlaythroughBuilder.oneSlotFree(held: Int = 1) {
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 28 - 1 - held)
    }

    @Test
    fun GameTestState.`14 bark from a hollow tree`() = task(Woodcutting::class) {
        setLevel("woodcutting", 99)
        give("bronze_axe")
        oneSlotFree() // one bark fills the inventory and the chop settles (KaramjaDiaryMediumTest's teak)
        placeLoc("hollow_tree", HOLLOW_TREE)
        standAt(HOLLOW_TREE.translate(-1, 0), teleport = true)
        locOp("hollow_tree", "Chop down", near = HOLLOW_TREE, radius = 1)
        idle(30)
        expectCarrying("hollow_bark")
        expectBits(1L shl 14)
    }

    @Test
    fun GameTestState.`18 boarding the swamp boaty at the hollows`() = task(InSearchOfTheMyreque::class) {
        setOtherQuestState(IN_SEARCH_OF_THE_MYREQUE, IN_SEARCH_OF_THE_MYREQUE.complete)
        give("coins", 10)
        standAt(BOAT.translate(1, 1), teleport = true)
        locOp("route_rowboat_hollows", "Board", near = BOAT, radius = 2, expectDialogue = false)
        idle(3)
        expectNotCarrying("coins")
        expectBits(1L shl 18)
    }

    @Test
    fun GameTestState.`silver dust from the ectofuntus grinder`() = task(Ectofuntus::class) {
        give("silver_bar", 2)
        standAt(LOADER.translate(1, 0), teleport = true)
        useOnLoc("silver_bar", "ahoy_grinder_loader", near = LOADER, radius = 2)
        idle(12)
        expectCarrying("silver_dust", 2)
        expectNotCarrying("silver_bar")
    }

    @Test
    fun GameTestState.`22 a guthix balance in canifis`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 22)
        setVarbit("myreque_2_quest", 280)
        give("3dosestatrestore")
        give("garlic")
        give("silver_dust")
        standAt(CANIFIS, teleport = true)
        useOnHeld("garlic", "3dosestatrestore")
        idle(3)
        expectCarrying("burgh_unfinished_guthix_balance_3")
        useOnHeld("silver_dust", "burgh_unfinished_guthix_balance_3")
        idle(3)
        expectCarrying("burgh_guthix_balance_3")
        expectBits(1L shl 22)
    }

    @Test
    fun GameTestState.`guthix balance needs in aid of the myreque`() = task(Herblore::class) {
        // Druidic Ritual done, so it's the Myreque requirement (not Herblore's) that blocks.
        completeOtherQuest(DRUIDIC_RITUAL)
        setLevel("herblore", 22)
        give("3dosestatrestore")
        give("garlic")
        standAt(CANIFIS, teleport = true)
        useOnHeld("garlic", "3dosestatrestore", expectDialogue = false)
        idle(3)
        expectCarrying("3dosestatrestore")
        expectBits(0)
    }

    @Test
    fun GameTestState.`25 watermelons from harmony island's allotment`() =
        try {
            task(Farming::class) {
                server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
                setLevel("farming", 99)
                give("rake")
                give("dibber")
                give("spade")
                give("watermelon_seed", 3)
                standAt(HARMONY_STAND, teleport = true)
                server("farming refresh") { player -> FarmingHooks.refresh(player) }
                locOp("farming_veg_patch_9", "Rake", near = HARMONY_PATCH, radius = 3)
                idle(20)
                useOnLoc("watermelon_seed", "farming_veg_patch_9", near = HARMONY_PATCH, radius = 3)
                idle(5)
                expectNotCarrying("watermelon_seed")
                server("farming clock +90 min (watermelon: 8 x 10)") { player ->
                    FarmingClock.skewMinutes += 90
                    FarmingHooks.refresh(player)
                }
                locOp("farming_veg_patch_9", "Harvest", near = HARMONY_PATCH, radius = 3)
                idle(20)
                expectCarrying("watermelon")
                expectBits(1L shl 25)
            }
        } finally {
            FarmingClock.skewMinutes = 0
        }

    private companion object {
        val HOLLOW_TREE = CoordGrid(3500, 3490, 0)
        /** route_rowboat_hollows (cache map). */
        val BOAT = CoordGrid(3498, 3377, 0)
        /** ahoy_grinder_loader (cache map), the Ectofuntus's top floor. */
        val LOADER = CoordGrid(3660, 3525, 1)
        val CANIFIS = CoordGrid(3493, 3488, 0)
        /** farming_veg_patch_9's south tile (cache map, x 3794 z 2833-2838). */
        val HARMONY_PATCH = CoordGrid(3794, 2835, 0)
        val HARMONY_STAND = CoordGrid(3795, 2835, 0)
    }
}
