package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.quests.rovingelves.RovingElves
import org.rsmod.content.quests.rovingelves.RovingElves.Companion.ROVING_ELVES
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.map.CoordGrid

/**
 * Roving Elves start to finish (Quest Helper's order): Islwyn starts it (2), Eluned sends you for
 * the seed (3), Glarial's tomb with her pebble and the Moss Guardian's seed, Eluned enchants it (4),
 * plant it by the Chalice of Eternity (5; the Waterfall dungeon's walk is Waterfall Quest's, its own
 * playthrough walks it), and Islwyn's bow-or-shield reward completes it (6), asserted as deltas.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RovingElvesSpecPlaythroughTest {
    @Test
    fun GameTestState.`roving elves spec playthrough`() =
        runSpecPlaythrough("roving_elves", ROVING_ELVES, RovingElves::class, WaterfallQuest::class) { _ ->
            requirements()
            start()
            theSeed()
            plantAndReward()
        }

    private fun PlaythroughBuilder.requirements() {
        for (quest in listOf(REGICIDE, UNDERGROUND_PASS, BIOHAZARD, PLAGUE_CITY, WATERFALL_QUEST)) completeOtherQuest(quest)
        setLevel("agility", 56)
    }

    private fun PlaythroughBuilder.start() {
        talk("roving_islwyn_1op", at = ISLWYN, options = listOf("Yes."))
        // Islwyn's section has Eluned's line too: the spec's [speakers] gives each elf their own head.
        expectHeard("Maybe this human isn't as bad as you think Islwyn.")
        expectChathead("roving_female_woodelf_1op")
        expectChathead("roving_islwyn_1op")
        expectState(2)
        talk("roving_female_woodelf_1op", at = ELUNED)
        expectState(3)
    }

    /** Glarial's tomb (her pebble on the tombstone), the Moss Guardian's seed, back to Eluned. */
    private fun PlaythroughBuilder.theSeed() {
        give("glarials_pebble_waterfall_quest")
        standAt(BY_TOMBSTONE, teleport = true)
        useOnLoc("glarials_pebble_waterfall_quest", "glarials_tombstone_waterfall_quest", near = TOMBSTONE, radius = 2)
        expectNear(TOMB_LADDER, 2)
        kill("roving_mossgiant", at = MOSS_GUARDIAN)
        pickUp("roving_old_consecration_seed", near = MOSS_GUARDIAN)
        expectCarrying("roving_old_consecration_seed")
        standAt(BY_ELUNED, teleport = true)
        talk("roving_female_woodelf_1op", at = ELUNED)
        expectState(4)
        expectNotCarrying("roving_old_consecration_seed")
        expectCarrying("roving_new_consecration_seed")
    }

    private fun PlaythroughBuilder.plantAndReward() {
        give("spade")
        standAt(BY_CHALICE, teleport = true)
        heldOp("roving_new_consecration_seed", "Plant")
        expectState(5)
        expectNotCarrying("roving_new_consecration_seed")
        var qpBefore = 0
        var strBefore = 0
        server("reward baseline at 1x") {
            it.setSkillXpOverride(stats.strength, 1.0)
            strBefore = it.statMap.getFineXP(stats.strength)
            it.syncQuestPoints()
            qpBefore = it.questPoints
        }
        standAt(BY_ELUNED, teleport = true)
        talk("roving_islwyn_1op", at = ISLWYN, options = listOf("Shields are for wimps! Give me the bow!", "Okay, see you later."))
        expectComplete()
        expectCarrying("crystal_bow")
        server("1 qp, 10,000 strength xp (Wiki)") {
            assertEquals(1, it.questPoints - qpBefore)
            assertEquals(100000, it.statMap.getFineXP(stats.strength) - strBefore)
        }
    }

    private companion object {
        val ISLWYN = CoordGrid(2206, 3158, 0) // spec [test].npc_at
        val ELUNED = CoordGrid(2207, 3158, 0)
        val BY_ELUNED = CoordGrid(2207, 3160, 0)
        val TOMBSTONE = CoordGrid(2558, 3444, 0)
        val BY_TOMBSTONE = CoordGrid(2558, 3443, 0)
        val TOMB_LADDER = CoordGrid(2556, 9843, 0)
        val MOSS_GUARDIAN = CoordGrid(2533, 9843, 0) // Glarial's tomb floor (QH 2515,9844 is inside the wall)
        val BY_CHALICE = CoordGrid(2604, 9908, 0) // the chalice is 2603,9910
    }
}
