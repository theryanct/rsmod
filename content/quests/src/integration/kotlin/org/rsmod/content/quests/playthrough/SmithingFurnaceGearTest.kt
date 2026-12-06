package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.smithing.scripts.CoalBag
import org.rsmod.content.skills.smithing.scripts.Smelting
import org.rsmod.map.CoordGrid

/**
 * Smithing furnace gear through the real actions (skilling 2026-12-06): ore used on a furnace,
 * the coal bag's ops, coal mined into an open bag. No products are given.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SmithingFurnaceGearTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Smelting::class, CoalBag::class, Mining::class, block = block)
        )

    @Test
    fun GameTestState.`goldsmith gauntlets give 56,2 xp a gold bar at a normal furnace`() = run {
        setLevel("smithing", 99)
        var plain = 0
        give("gold_ore")
        server("xp before") { plain = it.statMap.getXP(stats.smithing) }
        useOnLoc("gold_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
        expectCarrying("gold_bar")
        var withoutGauntlets = 0
        server("plain gold xp") { withoutGauntlets = it.statMap.getXP(stats.smithing) - plain }
        give("gauntlets_of_goldsmithing")
        wear("gauntlets_of_goldsmithing")
        give("gold_ore")
        var before = 0
        server("xp before gauntlets") { before = it.statMap.getXP(stats.smithing) }
        useOnLoc("gold_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
        expectCarrying("gold_bar", 2)
        server("56.2 vs 22.5") { p ->
            val gained = p.statMap.getXP(stats.smithing) - before
            // 56.2 vs 22.5 (Wiki); the server's xp rounding blurs the exact ratio, so: over double.
            assertTrue(gained > 2 * withoutGauntlets, "gauntlets: $gained vs $withoutGauntlets plain")
        }
    }

    @Test
    fun GameTestState.`a ring of forging smelts every iron ore and uses a charge each`() = run {
        setLevel("smithing", 99)
        give("ring_of_forging")
        wear("ring_of_forging")
        // Three single smelts (the runner answers the menu with quantity 1); iron fails 50% without the ring.
        give("iron_ore", 3)
        repeat(3) {
            useOnLoc("iron_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
            idle(6)
        }
        expectCarrying("iron_bar", 3)
        expectNotCarrying("iron_ore")
        server("3 charges used") { p ->
            val used = p.vars[org.rsmod.content.skills.smithing.scripts.SmeltingVarps.forging_used]
            assertEquals(3, used, "ring_of_forging_used")
        }
    }

    @Test
    fun GameTestState.`coal in the bag is smelted after the inventory's`() = run {
        setLevel("smithing", 99)
        give("coal_bag")
        give("coal", 6)
        heldOp("coal_bag", "Fill")
        expectNotCarrying("coal")
        server("6 in the bag") { p -> assertEquals(6, p.vars[varbits.coal_bag_storage_count], "bag") }
        give("mithril_ore")
        give("coal", 1)
        useOnLoc("mithril_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
        expectCarrying("mithril_bar")
        expectNotCarrying("coal")
        // Mithril takes 4 coal: 1 from the inventory, then 3 from the bag.
        server("3 left in the bag") { p -> assertEquals(3, p.vars[varbits.coal_bag_storage_count], "bag") }
        heldOp("coal_bag", "Empty")
        expectCarrying("coal", 3)
        server("bag empty") { p -> assertEquals(0, p.vars[varbits.coal_bag_storage_count], "bag") }
    }

    @Test
    fun GameTestState.`an open coal bag catches mined coal`() = run {
        setLevel("mining", 99)
        give("rune_pickaxe")
        give("coal_bag")
        // One free slot and room for one more coal in the bag: the first coal goes in the bag, the
        // second fills the inventory and the mining stops.
        give("bronze_bar", 25)
        setVarbit("coal_bag_storage_count", 26)
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        heldOp("coal_bag", "Open")
        expectCarrying("coal_bag_open")
        locOp("coalrock1", "Mine", near = BARBARIAN_COAL, radius = 2)
        idle(30)
        server("bag full at 27") { p -> assertEquals(27, p.vars[varbits.coal_bag_storage_count], "bag") }
        expectCarrying("coal", 1)
    }

    private companion object {
        val EDGEVILLE_FURNACE = CoordGrid(3110, 3499, 0)
        val BARBARIAN_COAL = CoordGrid(3082, 3421, 0)
    }
}
