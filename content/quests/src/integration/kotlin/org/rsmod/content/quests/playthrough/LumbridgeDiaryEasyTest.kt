package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.areas.city.lumbridge.npcs.Hans
import org.rsmod.content.areas.city.lumbridge.npcs.HatiusCosaintus
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.LumbridgeEasyScript
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.firemaking.scripts.Firemaking
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.runecraft.EssenceMine
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Lumbridge & Draynor Easy (Ryan 2026-11-29), on the Quest Helper spine.
 * Each task runs through its REAL hook (the npc op / loc op / skill action / kill event), then the
 * region's task varps must hold exactly that task's QH bit (LumbridgeEasy: bits 1-12) and nothing
 * else (manager: the Biohazard class, where our own constants meant different steps). The Draynor
 * rooftop lap is pinned in AgilityCourseRunnerTest (the real course runner).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LumbridgeDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Lumbridge task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge), "bits")
        }
        expectVarbit("lumbridge_easy_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, LumbridgeEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`2 killing a swamp cave bug`() = task {
        npcKilled("swamp_cave_bug", at = CAVE_BUG)
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`3 sedridor's essence mine teleport`() = task(EssenceMine::class) {
        completeOtherQuest(RUNE_MYSTERIES)
        npcOp("head_wizard", "Teleport", at = SEDRIDOR, expectDialogue = false)
        expectOnlyBit(3)
    }

    /** Ryan's find: the mine's portal returns to the teleporter (Sedridor), not Aubury's shop. */
    @Test
    fun GameTestState.`the essence mine portal returns to sedridor`() = task(EssenceMine::class, Runecraft::class) {
        completeOtherQuest(RUNE_MYSTERIES)
        npcOp("head_wizard", "Teleport", at = SEDRIDOR, expectDialogue = false)
        locOp("blankrunestone_exit_portal", "Use", near = CoordGrid(2932, 4854, 0))
        expectNear(SEDRIDOR, radius = 2)
    }

    @Test
    fun GameTestState.`4 crafting water runes`() = task(Runecraft::class) {
        setLevel("runecrafting", 5)
        give("blankrune", 5)
        standAt(WATER_ALTAR, teleport = true)
        locOp("water_altar", "Craft-rune", near = WATER_ALTAR, radius = 12)
        expectCarrying("waterrune", 5)
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`5 hans tells your age`() = task(Hans::class) {
        // His "Age" op shows only after asking him once (rsmod-backlog#981, Wiki); asking already tells your age.
        talk("hans", at = HANS, options = listOf("Can you tell me how long I've been here?"))
        expectVarbit("hans_age_checked", 1)
        expectOnlyBit(5)
        npcOp("hans", "Age", at = HANS)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 pickpocketing a lumbridge man`() = task(Thieving::class) {
        setLevel("thieving", 99)
        standAt(LUMBRIDGE_MAN, teleport = true)
        // A pickpocket can fail (stun); a few tries, as a player would.
        repeat(4) {
            npcOp("man", "Pickpocket", at = LUMBRIDGE_MAN, expectDialogue = false)
            idle(12)
        }
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 burning oak logs in lumbridge`() = task(Firemaking::class) {
        setLevel("firemaking", 99)
        give("tinderbox")
        give("oak_logs")
        standAt(LUMBRIDGE_OPEN, teleport = true)
        useOnHeld("tinderbox", "oak_logs")
        idle(20)
        expectNotCarrying("oak_logs")
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`8 killing a draynor sewers zombie`() = task {
        npcKilled("zombie_unarmed", at = SEWER_ZOMBIE)
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`9 netting anchovies in al kharid`() = task(Fishing::class) {
        setLevel("fishing", 99)
        give("net")
        // Spots never deplete: a nearly full inventory ends the auto-repeat (4 free slots;
        // noted gathering off, else a full inventory keeps noting).
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 23)
        standAt(AL_KHARID_SPOT_STAND, teleport = true)
        npcOp("0_51_49_saltfish", "Small Net", at = AL_KHARID_SPOT, expectDialogue = false)
        idle(200)
        expectCarrying("raw_anchovies")
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`10 baking bread on the lumbridge range`() = task(Cooking::class) {
        setLevel("cooking", 99)
        // Wiki: only players who have completed Cook's Assistant may use the Cook's range.
        setVarp("cookquest", 2)
        give("bread_dough")
        standAt(LUMBRIDGE_KITCHEN, teleport = true)
        useOnLoc("bread_dough", "cooksquestrange", near = LUMBRIDGE_KITCHEN, radius = 10)
        idle(10)
        expectCarrying("bread")
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`11 mining iron at the al kharid mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        // Rocks never deplete: one free slot ends the auto-repeat after one ore (noted gathering off).
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(AL_KHARID_IRON, teleport = true)
        locOp("ironrock1", "Mine", near = AL_KHARID_IRON, radius = 14)
        idle(40)
        expectCarrying("iron_ore")
        expectOnlyBit(11)
    }

    @Test
    fun GameTestState.`12 entering the ham hideout`() = task(OsfWorld::class) {
        standAt(HAM_OUTSIDE, teleport = true)
        locOp("osf_trapdoor_closed", "Pick-Lock", near = HAM_OUTSIDE, radius = 4)
        expectOnlyBit(12)
    }

    @Test
    fun GameTestState.`an oak fire outside lumbridge sets no bit`() = task(Firemaking::class) {
        setLevel("firemaking", 99)
        give("tinderbox")
        give("oak_logs")
        standAt(VARROCK_OPEN, teleport = true)
        useOnHeld("tinderbox", "oak_logs")
        idle(20)
        server("no Lumbridge bit outside Lumbridge") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Lumbridge))
        }
    }

    @Test
    fun GameTestState.`mikasi gives explorer's ring 1 once all twelve are done`() = task(HatiusCosaintus::class) {
        // QH LumbridgeEasy bits 1-12.
        setVarp("lumb_dray_achievement_diary", 0x1FFE)
        talk("mikasi_lumbridge_diary", at = MIKASI)
        expectCarrying("lumbridge_ring_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("lumbridge_easy_reward", 1)
        relog()
        expectVarbit("lumbridge_easy_count", 12)
        expectVarbit("lumbridge_diary_easy_complete", 1)
    }

    @Test
    fun GameTestState.`explorer's ring 1 restores half run energy twice a day`() = task {
        give("lumbridge_ring_easy")
        server("empty run energy") { it.runEnergy = 0 }
        heldOp("lumbridge_ring_easy", "Energy")
        server("50% restored") { assertTrue(it.runEnergy in HALF..HALF + REGEN_SLACK, "${it.runEnergy}") }
        server("empty run energy") { it.runEnergy = 0 }
        heldOp("lumbridge_ring_easy", "Energy")
        server("empty run energy") { it.runEnergy = 0 }
        heldOp("lumbridge_ring_easy", "Energy")
        server("no third restore today") { assertTrue(it.runEnergy <= REGEN_SLACK, "${it.runEnergy}") }
        // The day's uses are saved (Perm varbit) across a relog.
        relog()
        expectVarbit("lumbridge_energy_restore", 2)
    }

    @Test
    fun GameTestState.`explorer's ring 1 low alchemises an item for free, without xp`() = task {
        setLevel("magic", 21)
        give("lumbridge_ring_easy")
        give("iron_dagger")
        useOnHeld("iron_dagger", "lumbridge_ring_easy")
        expectNotCarrying("iron_dagger")
        expectCarrying("coins")
        expectVarbit("lumbridge_free_alchs", 1)
        server("no magic xp from the ring") { assertEquals(21, it.magicLvl) }
    }

    @Test
    fun GameTestState.`the diary easy lamp gives 2,500 xp to a skill of 30 or more`() = task(XpLampScript::class) {
        setLevel("fishing", 30)
        give("diary_easy_lamp")
        heldOp("diary_easy_lamp", "Rub", settle = false)
        pauseButton("xpreward:universe", FISHING_SUB)
        expectNotCarrying("diary_easy_lamp")
        // 13,363 (level 30) + 2,500 = 15,863: level 31 (14,833-16,455).
        server("fishing 31") { assertEquals(31, it.fishingLvl) }
    }

    private companion object {
        /** xpreward:universe sub = skill key - 1 (Fishing = 14), see XpLampPlaythroughTest. */
        const val FISHING_SUB = 14
        val HALF = constants.run_max_energy / 2
        /** Run energy regenerates a little between the op and the check. */
        const val REGEN_SLACK = 200
        val CAVE_BUG = CoordGrid(3149, 9578, 0)
        val SEDRIDOR = CoordGrid(3103, 9571, 0)
        val WATER_ALTAR = CoordGrid(2726, 4832, 0)
        val HANS = CoordGrid(3207, 3233, 0)
        val LUMBRIDGE_MAN = CoordGrid(3216, 3219, 0)
        /** The castle's south lawn (open grass for a fire). */
        val LUMBRIDGE_OPEN = CoordGrid(3227, 3203, 0)
        val VARROCK_OPEN = CoordGrid(3212, 3428, 0)
        val SEWER_ZOMBIE = CoordGrid(3119, 9647, 0)
        val AL_KHARID_SPOT = CoordGrid(3267, 3148, 0)
        val AL_KHARID_SPOT_STAND = CoordGrid(3268, 3149, 0)
        val LUMBRIDGE_KITCHEN = CoordGrid(3210, 3214, 0)
        val AL_KHARID_IRON = CoordGrid(3299, 3310, 0)
        val HAM_OUTSIDE = CoordGrid(3166, 3251, 0)
        val MIKASI = CoordGrid(3234, 3214, 0)
    }
}
