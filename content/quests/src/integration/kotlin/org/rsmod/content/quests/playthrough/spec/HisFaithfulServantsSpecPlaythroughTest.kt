package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.BarrowsScript
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants
import org.rsmod.content.quests.hisfaithfulservants.HisFaithfulServants.Companion.HIS_FAITHFUL_SERVANTS
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.playthrough.PlaythroughNames
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * His Faithful Servants start to finish (Quest Helper's order), with Priest in Peril done: the
 * Strange Old Man starts it (2) and hands over the crumbling tome when asked about the brothers; a
 * chest searched with all six brothers dead gives the strange icon; handing it in completes it (10)
 * with the Dusty lamp (20,000 Prayer xp) and the Crypt map; a lost, unused reward is given again.
 * The refusals: no start without Priest in Peril, and no icon from a chest with a brother alive.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HisFaithfulServantsSpecPlaythroughTest {
    @Test
    fun GameTestState.`his faithful servants spec playthrough`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { spec ->
            completeOtherQuest(PRIEST_IN_PERIL)
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"), options = listOf("Can you tell me more about the brothers?"))
            expectState(2)
            expectCarrying("barrows_book_history")
            searchChest(brothers = BROTHERS)
            expectCarrying("barrows_icon")
            standAt(BY_OLD_MAN, teleport = true)
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"))
            expectComplete()
            expectNotCarrying("barrows_icon")
            expectCarrying("hfs_reward_lamp")
            expectCarrying("barrows_map")
            rewards(spec)
        }

    @Test
    fun GameTestState.`the strange old man won't start it without priest in peril`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class) { spec ->
            npcOp("barrows_oldman", "Talk-to", at = spec.npcAt("barrows_oldman"), expectDialogue = false)
            expectState(0)
            expectMessage("You don't meet the requirements to start His Faithful Servants.")
        }

    @Test
    fun GameTestState.`a chest searched with a brother alive has no icon`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { _ ->
            forceState(2)
            searchChest(brothers = BROTHERS.drop(1))
            expectNotCarrying("barrows_icon")
        }

    /** Rub the lamp (20,000 Prayer xp at 1x), lose the map, and get only the map back. */
    private fun PlaythroughBuilder.rewards(spec: SpecTest) {
        var before = 0
        server("prayer xp baseline at 1x") {
            it.setSkillXpOverride(stats.prayer, 1.0)
            before = it.statMap.getFineXP(stats.prayer)
        }
        heldOp("hfs_reward_lamp", "Rub")
        expectNotCarrying("hfs_reward_lamp")
        expectVarbit("hfs_reward_lamp", 1)
        server("the Dusty lamp gave 20,000 Prayer xp (Wiki)") {
            val gained = it.statMap.getFineXP(stats.prayer) - before
            assertTrue(gained >= LAMP_FINE_XP) { "prayer fine xp gained $gained, want at least $LAMP_FINE_XP" }
        }
        server("the map is lost") {
            val map = PlaythroughNames.obj("barrows_map")
            for (i in it.inv.indices) if (it.inv[i]?.id == map) it.inv[i] = null
        }
        talk("barrows_oldman", at = spec.npcAt("barrows_oldman"), options = listOf("I'll leave you to it then..."))
        expectCarrying("barrows_map")
        expectNotCarrying("hfs_reward_lamp")
        heldOp("barrows_map", "Study")
        expectNotCarrying("barrows_map")
        expectVarbit("barrows_map", 1)
    }

    /** The chest room with [brothers] killed this run and full reward potential: open chest, search. */
    private fun PlaythroughBuilder.searchChest(brothers: List<String>) {
        standAt(BY_CHEST, teleport = true)
        for (name in brothers) setVarbit("barrows_killed_$name", 1)
        setVarbit("barrows_killed_monster", MAX_POTENTIAL)
        setVarbit("barrows_chest_open", 1)
        placeLoc("barrows_stone_chest_open", CHEST)
        locOp("barrows_stone_chest_open", "Search", near = CHEST, radius = 1)
    }

    private companion object {
        val BROTHERS = listOf("ahrim", "dharok", "guthan", "karil", "torag", "verac")
        val CHEST = CoordGrid(3551, 9695, 0) // QH searchChest
        val BY_CHEST = CoordGrid(3548, 9695, 0) // the chest room floor, west of the chest
        val BY_OLD_MAN = CoordGrid(3564, 3292, 0)
        const val MAX_POTENTIAL = 1012
        const val LAMP_FINE_XP = 200_000
    }
}
