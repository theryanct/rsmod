package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.VarrockMediumScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.soulsbane.SoulsBane
import org.rsmod.content.quests.soulsbane.SoulsBane.Companion.SOULS_BANE
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.skills.farming.SpiritTrees
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Varrock Medium (world 2026-12-07): each new hook runs through its real handler and the task varp
 * must then hold exactly that Quest Helper bit (VarrockMedium: bits 15-16, 18-28 of the Varrock
 * diary varps).
 */
@Execution(ExecutionMode.SAME_THREAD)
class VarrockDiaryMediumTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Varrock task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
        expectVarbit("varrock_med_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Varrock task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`15 the apothecary makes a strength potion`() = task(VarrockMediumScript::class) {
        give("limpwurt_root")
        give("red_spiders_eggs")
        give("coins", 5)
        npcOp("apothecary", "Potions", options = listOf("Strength potion"), at = APOTHECARY)
        expectCarrying("strength4")
        expectNotCarrying("limpwurt_root")
        expectOnlyBit(15)
    }

    @Test
    fun GameTestState.`16 entering the champions guild with 32 quest points`() = task(VarrockMediumScript::class) {
        setQuestPoints(32)
        standAt(CHAMPIONS_OUTSIDE, teleport = true)
        locOp("championdoor", "Open", near = CHAMPIONS_DOOR, radius = 1, side = Side.South)
        idle(2)
        expectNear(CHAMPIONS_INSIDE, 0)
        expectOnlyBit(16)
    }

    @Test
    fun GameTestState.`the champions guild door stays shut at 31 quest points`() = task(VarrockMediumScript::class) {
        setQuestPoints(31)
        standAt(CHAMPIONS_OUTSIDE, teleport = true)
        locOp("championdoor", "Open", near = CHAMPIONS_DOOR, radius = 1, side = Side.South)
        idle(2)
        expectNear(CHAMPIONS_OUTSIDE, 0)
        expectNoBits()
    }

    @Test
    fun GameTestState.`18 picking a kitten colour with the ring of charos`() =
        task(GertrudesCat::class) {
            completeOtherQuest(GERTRUDES_CAT)
            give("ring_of_charos_unlocked")
            wear("ring_of_charos_unlocked")
            give("coins", 100)
            npcOp(
                "gertrude",
                "Talk-to",
                options =
                    listOf(
                        "Do you have any more kittens?",
                        "[Charm] I'm quite fussy over cats - can I pick my own?",
                        "Black",
                    ),
                at = GERTRUDE,
            )
            expectCarrying("kittenobject_black")
            expectNotCarrying("coins")
            expectOnlyBit(18)
        }

    @Test
    fun GameTestState.`19 the grand exchange spirit tree`() = task(TreeGnomeVillage::class, SpiritTrees::class) {
        completeOtherQuest(TREE_GNOME_VILLAGE)
        locOp(
            "spirittree_small",
            "Travel",
            near = GE_TREE,
            radius = 3,
            settle = false,
        )
        // Farming's SpiritTrees opens the "Spirit Tree Locations" menu() interface (not a chat menu).
        // Row 0 is Tree Gnome Village: SpiritTreeData.network minus the Grand Exchange tree itself.
        pauseButton("menu:lj_layer1", 0)
        idle(4)
        expectNear(TGV_TREE, 2)
        expectOnlyBit(19)
    }

    @Test
    fun GameTestState.`20 the four stronghold emotes`() = task(VarrockMediumScript::class) {
        server("three emotes performed") { p ->
            for (part in 0..2) AchievementDiaries().progressPart(p, DiaryTask.VarrockStrongholdEmotes, part, parts = 4)
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
        server("the fourth") { p ->
            AchievementDiaries().progressPart(p, DiaryTask.VarrockStrongholdEmotes, 3, parts = 4)
        }
        expectOnlyBit(20)
    }

    @Test
    fun GameTestState.`the gift of peace unlocks flap once`() = task(VarrockMediumScript::class) {
        standAt(GIFT_OF_PEACE.translateX(-1), teleport = true)
        locOp("sos_war_chest", "Open", near = GIFT_OF_PEACE, radius = 2)
        idle(2)
        expectVarbit("sos_emote_flap", 1)
        expectCarrying("coins", 2000)
        locOp("sos_war_chest", "Open", near = GIFT_OF_PEACE, radius = 2)
        idle(2)
        expectCarrying("coins", 2000)
    }

    @Test
    fun GameTestState.`21 the tolna dungeon after a soul's bane`() = task(SoulsBane::class) {
        completeOtherQuest(SOULS_BANE)
        // The rope tied during the quest stays at the edge (the unroped edge's Enter is another loc).
        setVarbit("soulbane_riftrope_pres", 1)
        locOp("soulbane_falloff2_rope", "Enter", near = TOLNA_RIFT, radius = 0)
        idle(3)
        expectOnlyBit(21)
    }

    private companion object {
        val APOTHECARY = CoordGrid(3195, 3404, 0)
        val GERTRUDE = CoordGrid(3151, 3409, 0)
        val CHAMPIONS_DOOR = CoordGrid(3191, 3363, 0)
        val CHAMPIONS_OUTSIDE = CoordGrid(3191, 3362, 0)
        val CHAMPIONS_INSIDE = CoordGrid(3191, 3363, 0)
        val GE_TREE = CoordGrid(3184, 3509, 0)
        /** Tree Gnome Village's spirit tree (farming SpiritTreeData; arrival is a free tile beside it). */
        val TGV_TREE = CoordGrid(2543, 3168, 0)
        val GIFT_OF_PEACE = CoordGrid(1907, 5222, 0)
        val TOLNA_RIFT = CoordGrid(3310, 3452, 0)
    }
}
