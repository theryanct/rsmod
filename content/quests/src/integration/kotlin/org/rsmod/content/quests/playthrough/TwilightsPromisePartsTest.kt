package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.twilightspromise.TwilightsPromise
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.map.CoordGrid

/**
 * Twilight's Promise's parts ("twilights_promise" spec), each on its own: the citizen's pocket before Arrun and Claudia
 * ask for the amulet, and the amulet used on Claudia (not only talked over). Mezan's prayer is the boss toolkit's
 * prayer_switch (BossStreakPrayerTest); the whole quest is [TwilightsPromisePlaythroughTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class TwilightsPromisePartsTest {
    /** Before the knights ask for it, the citizen has nothing to steal. */
    @Test
    fun GameTestState.`the citizen's pocket is empty before the knights ask`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                standAt(CITIZEN.translate(1, 0), teleport = true)
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN, expectDialogue = false)
                expectMessage("You can't find anything worth stealing.")
                expectNotCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", 0)
            }
        )

    /** Using the amulet on Claudia hands it in, as talking to either knight does. */
    @Test
    fun GameTestState.`the amulet used on claudia hands it in`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                setVarbit("vmq2_bazaar_knights", 2)
                give("vmq2_amulet")
                standAt(CLAUDIA.translate(1, 0), teleport = true)
                useOnNpc("vmq2_amulet", "vmq2_knight_2_bazaar", at = CLAUDIA)
                expectNotCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", TwilightsPromise.TASK_DONE)
                expectState(TwilightsPromise.KNIGHTS + 2)
            }
        )

    /**
     * The resume points (the spec's `marks` / `from`): the twins' first chat closed after "Yes." is 2, and the next talk
     * picks it up at "Hey I recognise you two!" and moves to 4.
     */
    @Test
    fun GameTestState.`a closed start chat resumes at 2`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                standAt(ENNIUS_OUTER, teleport = true)
                talkAndClose("vmq2_ennius_outer_palace", closeAfter = 5, options = listOf("Yes."), at = ENNIUS_OUTER)
                expectState(TwilightsPromise.STARTED)
                relog()
                standAt(ENNIUS_OUTER, teleport = true)
                talk("vmq2_ennius_outer_palace", at = ENNIUS_OUTER)
                expectHeard("Hey I recognise you two! You were part of the delegation to Varrock!")
                expectState(TwilightsPromise.TALK_METZLI)
            }
        )

    /**
     * The letter shown (28), the cutscene started (30) and ended (32): a chat closed at each picks up there next time
     * and ends at 34. An unread letter is sent back and moves nothing.
     */
    @Test
    fun GameTestState.`a closed judgement resumes at 28, 30 and 32`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.LETTER)
                standAt(ENNIUS_INNER, teleport = true)
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER)
                expectHeard("Then you should do so and see what it says.")
                expectState(TwilightsPromise.LETTER)
                setVarbit("vmq2_message_read", 1)
                talkAndClose("vmq2_ennius_inner_palace", closeAfter = 3, at = ENNIUS_INNER)
                expectState(TwilightsPromise.LETTER_READ)
                relog()
                standAt(ENNIUS_INNER, teleport = true)
                talkAndClose("vmq2_ennius_inner_palace", closeAfter = 6, at = ENNIUS_INNER)
                expectState(TwilightsPromise.JUDGEMENT)
                relog()
                standAt(ENNIUS_INNER, teleport = true)
                talkAndClose("vmq2_ennius_inner_palace", closeAfter = 11, at = ENNIUS_INNER)
                expectState(TwilightsPromise.JUDGED)
                relog()
                standAt(ENNIUS_INNER, teleport = true)
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER)
                expectHeard("You killed him!")
                expectState(TwilightsPromise.REGULUS)
            }
        )

    /** The prince's last chat closed after the guard leaves is 48; the next talk picks up there and completes, once. */
    @Test
    fun GameTestState.`a closed ending resumes at 48 and rewards once`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                var qpBefore = 0
                var xpBefore = 0
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.CULTISTS_DONE)
                standAt(ITZLA_TEOMAT, teleport = true)
                server("before the ending") {
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                    xpBefore = it.statMap.getXP(stats.thieving)
                }
                talkAndClose("vmq2_itzla_teomat", closeAfter = 8, at = ITZLA_TEOMAT)
                expectState(TwilightsPromise.GUARD_GONE)
                relog()
                standAt(ITZLA_TEOMAT, teleport = true)
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectHeard("Well... this has been a bit of a mess.")
                expectComplete()
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectComplete()
                server("rewards once: 1 quest point, 3,000 thieving xp") {
                    it.syncQuestPoints()
                    check(it.questPoints - qpBefore == 1) { "qp +${it.questPoints - qpBefore}" }
                    val expected = (3_000 * it.skillXpRate(stats.thieving) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.thieving) - xpBefore
                    check(gained == expected) { "thieving +$gained xp, expected $expected" }
                }
            }
        )

    /** Saves from before the resume points go on: at 0 the start, at 4 the twins' reminder and Metzli, at 46 the end. */
    @Test
    fun GameTestState.`old saves at 0, 4 and 46 go on`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                standAt(ENNIUS_OUTER, teleport = true)
                talk("vmq2_ennius_outer_palace", at = ENNIUS_OUTER, options = listOf("Yes."))
                expectState(TwilightsPromise.TALK_METZLI)
                talk("vmq2_ennius_outer_palace", at = ENNIUS_OUTER)
                expectHeard("The Prince is waiting for you. You'll find him in the temple to the south, on the other side of the bazaar.")
                expectState(TwilightsPromise.TALK_METZLI)
                standAt(METZLI_AT, teleport = true)
                talk("vmq2_metzli_fortis", at = METZLI_AT, options = listOf("I'm meant to be meeting Prince Itzla here.", "I'd better head down there."))
                expectState(TwilightsPromise.TO_CRYPT)
                forceState(TwilightsPromise.CULTISTS_DONE)
                standAt(ITZLA_TEOMAT, teleport = true)
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectComplete()
            }
        )

    /** At 44 (the battle left part-way) Metzli's talk replays the prince's call and sends the next cultist. */
    @Test
    fun GameTestState.`the battle left part-way goes on`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.CULTISTS)
                standAt(METZLI_TEOMAT, teleport = true)
                talk("vmq2_metzli_teomat", at = METZLI_TEOMAT)
                expectHeard("I need you outside, now! We have a little bit of an issue!")
                killSpawned("vmq2_cultist_m_1", near = METZLI_TEOMAT, radius = 4)
                expectState(TwilightsPromise.CULTISTS)
            }
        )

    private companion object {
        val CITIZEN = CoordGrid(1686, 3109, 0)
        val CLAUDIA = CoordGrid(1682, 3104, 0)
        val ENNIUS_OUTER = CoordGrid(1687, 3141, 0)
        val ENNIUS_INNER = CoordGrid(1684, 3156, 0)
        val METZLI_AT = CoordGrid(1697, 3087, 0)
        val ITZLA_TEOMAT = CoordGrid(1454, 3173, 0)
        val METZLI_TEOMAT = CoordGrid(1448, 3196, 0)
    }
}
