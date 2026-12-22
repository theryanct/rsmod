package org.rsmod.content.quests.playthrough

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
import org.rsmod.content.quests.playthrough.spec.HFS_BROTHERS
import org.rsmod.content.quests.playthrough.spec.SpecTest
import org.rsmod.content.quests.playthrough.spec.hfsSearchChest
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * His Faithful Servants start to finish (Quest Helper's order), with Priest in Peril done: the
 * Strange Old Man starts it (2); a chest searched with all six brothers dead gives the strange icon; handing it in completes it (10)
 * with the Dusty lamp (20,000 Prayer xp) and the Crypt map; a lost, unused reward is given again.
 * The parts and refusals: HisFaithfulServantsPartsTest. In this package (not playthrough.spec) so the strict report,
 * which only scans this package's *PlaythroughTest classes, plays it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HisFaithfulServantsPlaythroughTest {
    @Test
    fun GameTestState.`his faithful servants spec playthrough`() =
        runSpecPlaythrough("his_faithful_servants", HIS_FAITHFUL_SERVANTS, HisFaithfulServants::class, BarrowsScript::class) { spec ->
            completeOtherQuest(PRIEST_IN_PERIL)
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"), options = listOf("Can you tell me more about the brothers?"))
            expectState(HisFaithfulServants.STARTED)
            hfsSearchChest(HFS_BROTHERS)
            expectCarrying("barrows_icon")
            standAt(BY_OLD_MAN, teleport = true)
            talk("barrows_oldman", at = spec.npcAt("barrows_oldman"))
            expectComplete()
            expectNotCarrying("barrows_icon")
            expectCarrying("hfs_reward_lamp")
            expectCarrying("barrows_map")
            rewards(spec)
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

    private companion object {
        val BY_OLD_MAN = CoordGrid(3564, 3292, 0)
        const val LAMP_FINE_XP = 200_000
    }
}
