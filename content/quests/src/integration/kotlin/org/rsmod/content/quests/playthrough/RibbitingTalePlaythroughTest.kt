package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.ribbitingtale.RibbitingTale
import org.rsmod.content.quests.ribbitingtale.RibbitingTale.Companion.RIBBITING_TALE
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.map.CoordGrid

/**
 * The Ribbiting Tale of a Lily Pad Labour Dispute, one step per OSRS Wiki Quick guide step:
 * Marcellus, the blue frogs, Marcellus, Sue and Gary's election, Dave and Jane's oranges (chop the
 * orange tree), the lily pad, the hop-off, the terms, the proof (the love letter's NALIA opens the
 * chest; the plushy in the dung), Cuthbert, Lord of Dread (a real fight), Marcellus and the frogs.
 *
 * States are RibbitingTale.Companion's (the real `frog_quest` values, Quest Helper's). Rewards are
 * deltas: +1 QP, 2,000 Woodcutting xp (times its rate), `frog_quest_patch_unlocked` 0 -> 1. The
 * Locus Oasis hardwood patch refuses with Marcellus' Transcript line before, and rakes after.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RibbitingTalePlaythroughTest {
    @Test
    fun GameTestState.`the ribbiting tale playthrough`() =
        runPlaythrough(
            playthrough(RIBBITING_TALE, RibbitingTale::class, TempSpawnsScript::class, Farming::class) {
                combat = true
                var qpBefore = 0
                var xpBefore = 0
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                setLevel("woodcutting", WC_LEVEL)
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 30)
                give("rake")
                // Before the quest: Marcellus guards his patch (Transcript "Interacting with the hardwood patch").
                server("farming refresh") { FarmingHooks.refresh(it) }
                locOp(PATCH_LOC, "Rake", near = PATCH, radius = 2, expectDialogue = true)
                expectHeard(PATCH_LINE)
                expectVarbit(TRANSMIT, 0)

                // Quick guide: talk to Marcellus; the frogs; back to Marcellus.
                talk(MARCELLUS, at = MARCELLUS_AT, options = listOf("Yes."))
                expectState(RibbitingTale.STARTED)
                talk(GARY, at = GARY_AT)
                expectState(RibbitingTale.FROGS_MET)
                talk(MARCELLUS, at = MARCELLUS_AT)
                expectState(RibbitingTale.LEADER_ASKED)

                // The election: Sue and Gary, then Dave and Jane's oranges.
                talk(SUE, at = SUE_AT)
                expectState(RibbitingTale.ELECTION)
                // Too early: Jane stops the sabotage.
                locOp("frog_quest_lily_pad_destroyable", "Sabotage", near = LILY_PAD, radius = 3, expectDialogue = true)
                expectState(RibbitingTale.ELECTION)
                talk(DAVE, at = DAVE_AT)
                expectState(RibbitingTale.ORANGES)
                give("bronze_axe")
                locOp("frog_quest_tree", "Chop down", near = ORANGE_TREE, radius = 2, expectDialogue = true)
                expectState(RibbitingTale.TREE_CHOPPED)
                locOp("frog_quest_lily_pad_destroyable", "Sabotage", near = LILY_PAD, radius = 3, expectDialogue = true)
                expectState(RibbitingTale.SABOTAGED)

                // The hop-off: Cuthbert sinks; Sue leads and names the terms.
                talk(SUE, at = SUE_AT)
                expectHeard("Well, he's dead!")
                expectState(RibbitingTale.HOPPED)
                talk(GARY, at = GARY_AT)
                expectState(RibbitingTale.TERMS)
                talk(MARCELLUS, at = MARCELLUS_AT)
                expectState(RibbitingTale.PROOF_ASKED)
                talk(SUE, at = SUE_AT)
                expectState(RibbitingTale.STEAL)

                // The evidence: nothing to plant yet; the love letter (not good enough); the chest's NALIA.
                locOp("frog_quest_poo", "Plant-evidence", near = DUNG, radius = 2, expectDialogue = true)
                expectHeard("You don't have anything suitable to plant here.")
                locOp("frog_quest_bed", "Search", near = BED, radius = 2, expectDialogue = true)
                expectCarrying("frog_quest_letter")
                heldOp("frog_quest_letter", "Read")
                expectHeard("My dearest Nalia,")
                locOp("frog_quest_poo", "Plant-evidence", near = DUNG, radius = 2, expectDialogue = true)
                expectHeard("While the letter has potential")
                // A wrong combination keeps it shut.
                locOp("frog_quest_chest", "Open", near = CHEST, radius = 2, options = listOf("\$MARCE"))
                expectState(RibbitingTale.STEAL)
                expectNotCarrying("frog_quest_plushy")
                locOp("frog_quest_chest", "Open", near = CHEST, radius = 2, options = listOf("\$NALIA"))
                expectState(RibbitingTale.PLUSHY_FOUND)
                expectCarrying("frog_quest_plushy")
                locOp("frog_quest_poo", "Plant-evidence", near = DUNG, radius = 2, expectDialogue = true)
                expectState(RibbitingTale.PLANTED)
                expectNotCarrying("frog_quest_plushy")

                // Cuthbert, Lord of Dread: a real fight.
                fightToDeath("frog_quest_cuthbert_combat", at = RibbitingTale.CUTHBERT_SPAWN, spawned = true)
                expectState(RibbitingTale.CUTHBERT_DEAD)
                talk(MARCELLUS, at = MARCELLUS_AT)
                expectState(RibbitingTale.DEAL)
                server("before completion") {
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                    xpBefore = it.statMap.getXP(stats.woodcutting)
                }
                talk(SUE, at = SUE_AT)
                expectComplete()
                server("rewards: 1 quest point, 2,000 woodcutting xp") {
                    it.syncQuestPoints()
                    check(it.questPoints - qpBefore == 1) { "qp +${it.questPoints - qpBefore}" }
                    val expected = (2_000 * it.skillXpRate(stats.woodcutting) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.woodcutting) - xpBefore
                    check(gained == expected) { "woodcutting +$gained xp, expected $expected" }
                }
                expectVarbit("frog_quest_patch_unlocked", 1)

                // After: the patch is the player's to farm.
                locOp(PATCH_LOC, "Rake", near = PATCH, radius = 2)
                idle(20)
                expectNotHeard(PATCH_LINE)
                expectVarbit(TRANSMIT, 3) // hardwood_tree_patch_weeded
            }
        )

    /** Without Children of the Sun (or 15 Woodcutting) Marcellus won't start it. */
    @Test
    fun GameTestState.`the ribbiting tale requirements`() =
        runPlaythrough(
            playthrough(RIBBITING_TALE, RibbitingTale::class) {
                setLevel("woodcutting", WC_LEVEL)
                talk(MARCELLUS, at = MARCELLUS_AT)
                expectHeard("You do not meet all of the requirements to start")
                expectState(0)
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                setLevel("woodcutting", WC_LEVEL - 1)
                talk(MARCELLUS, at = MARCELLUS_AT)
                expectState(0)
                setLevel("woodcutting", WC_LEVEL)
                talk(MARCELLUS, at = MARCELLUS_AT, options = listOf("Yes."))
                expectState(RibbitingTale.STARTED)
            }
        )

    private companion object {
        const val WC_LEVEL = 15
        const val MARCELLUS = "frog_quest_marcellus"
        const val GARY = "frog_quest_gary"
        const val SUE = "frog_quest_sue"
        const val DAVE = "frog_quest_dave"
        const val PATCH_LOC = "farming_hardwood_tree_patch_4"
        const val TRANSMIT = "farming_transmit_a"
        const val PATCH_LINE = "Hey! I didn't say you could touch my farming patch, did I?"

        // Wiki infobox maps (Marcellus 1684,2974; Gary 1695,2996; Sue 1695,2995; Dave 1697,2984).
        val MARCELLUS_AT = CoordGrid(1684, 2974, 0)
        val GARY_AT = CoordGrid(1695, 2996, 0)
        val SUE_AT = CoordGrid(1695, 2995, 0)
        val DAVE_AT = CoordGrid(1697, 2984, 0)

        // Cache map locs (Quest Helper's steps).
        val ORANGE_TREE = CoordGrid(1695, 2980, 0)
        val LILY_PAD = CoordGrid(1692, 2983, 0)
        val BED = CoordGrid(1680, 2973, 0)
        val CHEST = CoordGrid(1676, 2974, 0)
        val DUNG = CoordGrid(1694, 2976, 0)
        val PATCH = CoordGrid(1686, 2971, 0)
    }
}
