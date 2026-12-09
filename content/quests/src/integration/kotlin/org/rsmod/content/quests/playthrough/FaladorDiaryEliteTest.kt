package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Falador Elite (QH FaladorElite bits 37-42). Sir Vyvin's White 2h: the purchase event (the
 * runner can't click a shop; WhiteKnightRankTest covers the rank). Not driven here: the magic roots (a fully grown magic tree) and the castle-top cape
 * emote (the emote tab).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FaladorDiaryEliteTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Falador task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_elite_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Falador task bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, *scripts, block = block)
        )

    @Test
    fun GameTestState.`37 252 air runes in one craft`() = task(Runecraft::class) {
        // 88 Runecraft: nine air runes per essence (a multiple every 11 levels), 28 essence = 252.
        setLevel("runecrafting", 88)
        give("blankrune_high", 28)
        standAt(AIR_ALTAR, teleport = true)
        locOp("air_altar", "Craft-rune", near = AIR_ALTAR, radius = 12)
        expectCarrying("airrune", 252)
        expectOnlyBit(37)
    }

    @Test
    fun GameTestState.`243 air runes set nothing`() = task(Runecraft::class) {
        setLevel("runecrafting", 88)
        give("blankrune_high", 27)
        standAt(AIR_ALTAR, teleport = true)
        locOp("air_altar", "Craft-rune", near = AIR_ALTAR, radius = 12)
        expectCarrying("airrune", 243)
        expectNoBits()
    }

    @Test
    fun GameTestState.`41 jumping the strange floor in taverley dungeon`() = task(Agility::class) {
        setLevel("agility", 80)
        standAt(FLOOR_WEST, teleport = true)
        locOp("taverly_dungeon_floor_spikes_sc", "Jump-over", near = FLOOR, radius = 3)
        idle(5)
        expectNear(FLOOR_EAST, radius = 0)
        expectOnlyBit(41)
    }

    @Test
    fun GameTestState.`42 a saradomin brew in falador east bank`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 81)
        give("toadflaxvial")
        give("crushed_bird_nest")
        standAt(EAST_BANK, teleport = true)
        useOnHeld("crushed_bird_nest", "toadflaxvial")
        idle(3)
        expectCarrying("3dosepotionofsaradomin")
        expectOnlyBit(42)
    }

    @Test
    fun GameTestState.`a saradomin brew outside the bank sets nothing`() = task(Herblore::class) {
        completeOtherQuest(DRUIDIC_RITUAL) // Herblore needs Druidic Ritual
        setLevel("herblore", 81)
        give("toadflaxvial")
        give("crushed_bird_nest")
        standAt(EAST_BANK.translateZ(10), teleport = true)
        useOnHeld("crushed_bird_nest", "toadflaxvial")
        idle(3)
        expectCarrying("3dosepotionofsaradomin")
        expectNoBits()
    }

    @Test
    fun GameTestState.`38 a white 2h sword bought from sir vyvin`() =
        runGameTest(FaladorEasyScript::class, DiaryTabScript::class) {
            val sword = objTypes.values.first { it.internalName == "white_2h_sword" }
            val longsword = objTypes.values.first { it.internalName == "white_longsword" }
            eventBus.publish(ShopBoughtEvent(player, player.inv, longsword, 1))
            assertEquals(0L, AchievementDiaries().taskBits(player, DiaryRegion.Falador), "another white weapon")
            eventBus.publish(ShopBoughtEvent(player, player.inv, sword, 1))
            assertEquals(1L shl 38, AchievementDiaries().taskBits(player, DiaryRegion.Falador), "bits")
        }

    private companion object {
        val AIR_ALTAR = CoordGrid(2841, 4830, 0)
        val FLOOR = CoordGrid(2879, 9813, 0)
        val FLOOR_WEST = CoordGrid(2878, 9813, 0)
        val FLOOR_EAST = CoordGrid(2880, 9813, 0)
        /** Quest Helper FaladorElite eastBank zone 3009-3018 x 3355-3358. */
        val EAST_BANK = CoordGrid(3013, 3356, 0)
    }
}
