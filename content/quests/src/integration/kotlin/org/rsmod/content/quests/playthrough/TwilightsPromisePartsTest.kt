package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.ethicallyacquiredantiquities.EthicallyAcquiredAntiquities
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.twilightspromise.TwilightsPromise
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.map.CoordGrid

/**
 * Twilight's Promise's parts ("twilights_promise" spec), each on its own: the citizen's Pickpocket, Thieving's until
 * Arrun and Claudia ask for the amulet; the amulet used on Claudia; the resume points; the crest, letter, feed and
 * amulet got again; every travel clicked once. Mezan's spar is a real fight in PersonalQuestBossTest, his prayer the
 * boss toolkit's prayer_switch (BossStreakPrayerTest); the whole quest is [TwilightsPromisePlaythroughTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class TwilightsPromisePartsTest {
    /**
     * The citizen's Pickpocket is Thieving's until Arrun and Claudia ask for the amulet; then it is the quest's and gives
     * it, and gives it again once it is lost.
     */
    @Test
    fun GameTestState.`the citizen's pickpocket gives the amulet only while the quest wants it`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                standAt(CITIZEN.translate(1, 0), teleport = true)
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN, expectDialogue = false)
                expectNotCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", 0)
                setVarbit("vmq2_bazaar_knights", 1)
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN)
                expectCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", 2)
                server("the amulet is lost") { it.inv.fillNulls() }
                expectNotCarrying("vmq2_amulet")
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN)
                expectCarrying("vmq2_amulet")
                expectVarbit("vmq2_bazaar_knights", 2)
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
                setVarbit("vmq3_itzla_vis", 1) // Renu's flight to the Teomat shows the prince there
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
                setVarbit("vmq3_itzla_vis", 1) // Renu's flight to the Teomat shows the prince there
                standAt(ITZLA_TEOMAT, teleport = true)
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectComplete()
            }
        )

    /** At 44 (the battle left part-way) Metzli's talk replays the prince's call and sends the next cultist. */
    @Test
    fun GameTestState.`the battle left part-way goes on`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class, TempSpawnsScript::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.CULTISTS)
                standAt(METZLI_TEOMAT, teleport = true)
                talk("vmq2_metzli_teomat", at = METZLI_TEOMAT)
                expectHeard("I need you outside, now! We have a little bit of an issue!")
                killSpawned("vmq2_cultist_m_1", near = METZLI_TEOMAT, radius = 4)
                // The kill is credited: the second cultist comes, and the first is gone.
                expectNpc("vmq2_cultist_f_1", near = METZLI_TEOMAT, radius = 4)
                expectNpc("vmq2_cultist_m_1", near = METZLI_TEOMAT, radius = 4, present = false)
                expectState(TwilightsPromise.CULTISTS)
            }
        )

    /**
     * The crest is the quest's from Furia's crest line on (14): a chat closed after it gives it at the next talk
     * ("Talking to either again before getting the crest"), and one lost later is given again (the Transcript's "I lost
     * that crest you gave me").
     */
    @Test
    fun GameTestState.`the crest is never lost to a closed chat, and a lost one is given again`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.CREST)
                standAt(ENNIUS_INNER, teleport = true)
                talkAndClose("vmq2_ennius_inner_palace", closeAfter = 16, at = ENNIUS_INNER)
                expectState(TwilightsPromise.KNIGHTS)
                expectNotCarrying("vmq2_crest")
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER)
                expectCarrying("vmq2_crest")
                expectVarbit("vmq2_given_crest", 1)
                server("the crest is lost") { it.inv.fillNulls() }
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER, options = listOf("I'd better get going."))
                expectCarrying("vmq2_crest")
                expectState(TwilightsPromise.KNIGHTS)
            }
        )

    /** The letter and the quetzal feed, lost, are got again where they were first: Velam's chest, and Regulus. */
    @Test
    fun GameTestState.`a lost letter and a lost feed are got again`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.LETTER)
                standAt(LETTER_CHEST_SIDE, teleport = true)
                locOp("vmq2_knight_4_chest", "Open", near = LETTER_CHEST, radius = 1, expectDialogue = true)
                expectCarrying("vmq2_incriminating_letter")
                expectState(TwilightsPromise.LETTER)
                forceState(TwilightsPromise.FEED_RENU)
                standAt(REGULUS_FORTIS, teleport = true)
                talk("vmq2_quetzal_keeper_fortis", at = REGULUS_FORTIS, options = listOf("I was told to ask you about getting to the Teomat."))
                expectCarrying("vmq2_quetzal_feed")
                expectState(TwilightsPromise.FEED_RENU)
            }
        )

    /**
     * The ops around the quest with no Wiki text, each clicked once: the citizen's, Nelta's and both squires' Talk-to,
     * the scrolls' Search under the Colosseum and both Renus' Pet (Authored lines).
     */
    @Test
    fun GameTestState.`the citizen, nelta, the squires, the scrolls and renu answer`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.KNIGHTS)
                standAt(CITIZEN, teleport = true)
                talk("vmq2_citizen", at = CITIZEN)
                expectHeard(TwilightsPromise.CITIZEN_LINE)
                standAt(NELTA, teleport = true)
                talk("varlamore_nelta_ranul_m_1", at = NELTA)
                expectHeard(TwilightsPromise.NELTA_LINE)
                standAt(SQUIRE_1, teleport = true)
                talk("varlamore_squire_m_1", at = SQUIRE_1)
                expectHeard(TwilightsPromise.SQUIRE_LINE)
                standAt(SQUIRE_2, teleport = true)
                talk("varlamore_squire_m_2", at = SQUIRE_2)
                expectHeard(TwilightsPromise.SQUIRE_LINE)
                standAt(SCROLLS, teleport = true)
                locOp("dov_varrock_fallen_scrolls", "Search", near = SCROLLS, radius = 1)
                expectMessage(TwilightsPromise.SCROLLS_LINE)
                setVarbit("quetzal_fortis", TwilightsPromise.RENU_GREEN)
                setVarbit("quetzal_teomat", 1)
                standAt(RENU_FORTIS, teleport = true)
                npcOp("quetzal_fortis", "Pet", at = RENU_FORTIS, expectDialogue = false)
                expectMessage(TwilightsPromise.RENU_PET_LINE)
                standAt(RENU_TEOMAT, teleport = true)
                npcOp("quetzal_teomat", "Pet", at = RENU_TEOMAT, expectDialogue = false)
                expectMessage(TwilightsPromise.RENU_PET_LINE)
            }
        )

    /**
     * Every way back and forth, each clicked once after the quest: both Regulus Centos' and both Primios' Travel, Fortis'
     * Regulus' "Yes please.", and Renu both ways.
     */
    @Test
    fun GameTestState.`each travel goes where it says`() =
        runPlaythrough(
            // The Fortis Regulus' Travel and talk are Ethically Acquired Antiquities'.
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class, EthicallyAcquiredAntiquities::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                forceState(TwilightsPromise.COMPLETE)
                setVarbit("vmq2_first_travel", TwilightsPromise.FIRST_TRIP_DONE)
                setVarbit("quetzal_fortis", TwilightsPromise.RENU_GREEN)
                setVarbit("quetzal_teomat", 1)
                standAt(REGULUS_VARROCK, teleport = true)
                npcOp("vmq2_quetzal_keeper_varrock", "Travel", at = REGULUS_VARROCK, expectDialogue = false)
                expectNear(TwilightsPromise.FORTIS_LANDING, radius = 2)
                standAt(REGULUS_FORTIS, teleport = true)
                npcOp("vmq2_quetzal_keeper_fortis", "Travel", at = REGULUS_FORTIS, expectDialogue = false)
                expectNear(TwilightsPromise.VARROCK_LANDING, radius = 2)
                standAt(PRIMIO_VARROCK, teleport = true)
                npcOp("vmq2_quetzal_varrock", "Travel", at = PRIMIO_VARROCK, expectDialogue = false)
                expectNear(TwilightsPromise.FORTIS_LANDING, radius = 2)
                standAt(PRIMIO_FORTIS, teleport = true)
                npcOp("vmq2_quetzal_fortis", "Travel", at = PRIMIO_FORTIS, expectDialogue = false)
                expectNear(TwilightsPromise.VARROCK_LANDING, radius = 2)
                standAt(REGULUS_FORTIS, teleport = true)
                talk("vmq2_quetzal_keeper_fortis", at = REGULUS_FORTIS, options = listOf("Yes please."))
                expectNear(TwilightsPromise.VARROCK_LANDING, radius = 2)
                standAt(RENU_FORTIS, teleport = true)
                npcOp("quetzal_fortis", "Travel", at = RENU_FORTIS, expectDialogue = false)
                expectNear(TwilightsPromise.RALOS_RISE_LANDING, radius = 2)
                standAt(RENU_TEOMAT, teleport = true)
                npcOp("quetzal_teomat", "Travel", at = RENU_TEOMAT, expectDialogue = false)
                expectNear(TwilightsPromise.FORTIS_LANDING, radius = 2)
            }
        )

    private companion object {
        val REGULUS_FORTIS = CoordGrid(1700, 3143, 0)
        val PRIMIO_FORTIS = CoordGrid(1703, 3142, 0)
        val REGULUS_VARROCK = CoordGrid(3281, 3413, 0)
        val PRIMIO_VARROCK = CoordGrid(3277, 3411, 0)
        val RENU_FORTIS = CoordGrid(1697, 3142, 0)
        val RENU_TEOMAT = CoordGrid(1438, 3171, 0)
        val LETTER_CHEST = CoordGrid(1648, 3142, 2)
        val LETTER_CHEST_SIDE = CoordGrid(1648, 3143, 2)
        val CITIZEN = CoordGrid(1686, 3109, 0)
        // The world's spawns, as op_new lists them.
        val NELTA = CoordGrid(1700, 9491, 0)
        val SQUIRE_1 = CoordGrid(1656, 3158, 0)
        val SQUIRE_2 = CoordGrid(1661, 3145, 0)
        val SCROLLS = CoordGrid(1825, 9489, 0)
        val CLAUDIA = CoordGrid(1682, 3104, 0)
        val ENNIUS_OUTER = CoordGrid(1687, 3141, 0)
        val ENNIUS_INNER = CoordGrid(1684, 3156, 0)
        val METZLI_AT = CoordGrid(1697, 3087, 0)
        val ITZLA_TEOMAT = CoordGrid(1454, 3173, 0)
        val METZLI_TEOMAT = CoordGrid(1448, 3196, 0)
    }
}
