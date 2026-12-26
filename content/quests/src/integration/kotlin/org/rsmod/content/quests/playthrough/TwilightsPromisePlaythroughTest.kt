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
import org.rsmod.content.quests.twilightspromise.TwilightsPromise
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.map.CoordGrid

/**
 * Twilight's Promise, one step per OSRS Wiki Quick guide step: the Varrock Regulus Cento's first trip, the Tullus
 * twins, Metzli, the crypt (Prince Itzla and Servius), the crest, the four knight tasks (the citizen's pocket, the
 * right cothon crate after a wrong one, Azali to the fountain, Mezan's spar), the Kualti Headquarters chest and the
 * letter, the judgement, Regulus' feed, Renu, the flight to the Teomat, the Prince, Metzli, eight cultists, the
 * Prince again.
 *
 * States are the real `vmq2` values (Quest Helper's). Rewards are deltas: +1 QP, 3,000 Thieving xp (times its
 * rate).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TwilightsPromisePlaythroughTest {
    @Test
    fun GameTestState.`twilights promise playthrough`() =
        runPlaythrough(
            // TempSpawnsScript credits the spawned fights (Mezan's spar, the cultists) to the player.
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class, TempSpawnsScript::class) {
                var qpBefore = 0
                var xpBefore = 0
                completeOtherQuest(CHILDREN_OF_THE_SUN)

                // Varrock: Regulus Cento's first trip to Fortis.
                standAt(REGULUS_VARROCK_AT, teleport = true)
                talk("vmq2_quetzal_keeper_varrock", at = REGULUS_VARROCK_AT, options = listOf("Let's do it!"))
                expectVarbit("vmq2_first_travel", TwilightsPromise.FIRST_TRIP_DONE)

                // The twins, Metzli, the crypt.
                talk("vmq2_ennius_outer_palace", at = ENNIUS_OUTER, options = listOf("Yes."))
                expectState(TwilightsPromise.TALK_METZLI)
                standAt(METZLI_AT, teleport = true)
                talk("vmq2_metzli_fortis", at = METZLI_AT, options = listOf("I'm meant to be meeting Prince Itzla here.", "I'd better head down there."))
                expectState(TwilightsPromise.TO_CRYPT)
                locOp("vmq2_temple_stairs_top", "Climb-down", near = TEMPLE_STAIRS, radius = 2)
                locOp("vmq2_temple_gate", "Open", near = TEMPLE_GATE, radius = 2)
                talk("vmq2_itzla_fortis", at = ITZLA_CRYPT)
                expectState(TwilightsPromise.CREST)

                // The crest.
                standAt(ENNIUS_INNER, teleport = true)
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER, options = listOf("I'd better get going."))
                expectState(TwilightsPromise.KNIGHTS)
                expectCarrying("vmq2_crest")

                // Arrun and Claudia: the citizen's pocket.
                standAt(BAZAAR_KNIGHT, teleport = true)
                talk("vmq2_knight_1_bazaar", at = BAZAAR_KNIGHT)
                expectVarbit("vmq2_bazaar_knights", 1)
                npcOp("vmq2_citizen", "Pickpocket", at = CITIZEN)
                expectCarrying("vmq2_amulet")
                talk("vmq2_knight_1_bazaar", at = BAZAAR_KNIGHT)
                expectVarbit("vmq2_bazaar_knights", TwilightsPromise.TASK_DONE)
                expectNotCarrying("vmq2_amulet")
                expectState(TwilightsPromise.KNIGHTS + 2)

                // Nel: a wrong crate, then the right one.
                standAt(NEL, teleport = true)
                talk("vmq2_knight_3_cothon", at = NEL)
                expectVarbit("vmq2_cothon_knight", 1)
                locOp("vmq2_cothon_crate", "Search", near = WRONG_CRATE, radius = 1, expectDialogue = true)
                expectHeard("you don't find the weapons you're looking for.")
                expectVarbit("vmq2_cothon_knight", 1)
                standAt(RIGHT_CRATE_SIDE, teleport = true)
                locOp("vmq2_cothon_crate", "Search", near = TwilightsPromise.WEAPONS_CRATE, radius = 1, expectDialogue = true)
                expectVarbit("vmq2_cothon_knight", 2)
                standAt(NEL, teleport = true)
                talk("vmq2_knight_3_cothon", at = NEL)
                expectVarbit("vmq2_cothon_knight", TwilightsPromise.TASK_DONE)
                expectState(TwilightsPromise.KNIGHTS + 4)

                // Velam and Azali: Azali to the fountain.
                standAt(VELAM, teleport = true)
                talk("vmq2_knight_4_pub", at = VELAM)
                expectVarbit("vmq2_pub_knights", 1)
                expectVarbit("vmq2_drunk_knight_vis", TwilightsPromise.AZALI_FOLLOWING)
                standAt(TwilightsPromise.FOUNTAIN.translate(-1, 0), teleport = true)
                // Azali's live follower, by the fountain (not one staged where she first stood).
                talk("vmq2_knight_5_follower", at = TwilightsPromise.FOUNTAIN, scripted = true)
                expectVarbit("vmq2_drunk_knight_vis", TwilightsPromise.AZALI_AT_FOUNTAIN)
                talk("vmq2_knight_5_fountain", at = AZALI_FOUNTAIN)
                expectVarbit("vmq2_pub_knights", TwilightsPromise.TASK_DONE)
                expectState(TwilightsPromise.KNIGHTS + 6)

                // Mezan's spar.
                standAt(MEZAN, teleport = true)
                talk("vmq2_knight_6_colosseum", at = MEZAN, options = listOf("I'm ready. Let's do this."))
                expectVarbit("vmq2_colosseum_knight", 1)
                killSpawned("vmq2_knight_6_combat", near = TwilightsPromise.SPAR_TILE)
                expectVarbit("vmq2_colosseum_knight", 2)
                talk("vmq2_knight_6_colosseum", at = MEZAN)
                expectVarbit("vmq2_colosseum_knight", TwilightsPromise.TASK_DONE)
                expectState(TwilightsPromise.KNIGHTS_DONE)

                // Judgement: the Kualti Headquarters, the letter, the twins.
                standAt(ENNIUS_INNER, teleport = true)
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER)
                expectState(TwilightsPromise.HQ)
                standAt(LETTER_CHEST_SIDE, teleport = true)
                locOp("vmq2_knight_4_chest", "Open", near = LETTER_CHEST, radius = 1, expectDialogue = true)
                expectState(TwilightsPromise.LETTER)
                expectCarrying("vmq2_incriminating_letter")
                heldOp("vmq2_incriminating_letter", "Read", expectDialogue = true)
                expectVarbit("vmq2_message_read", 1)
                expectState(TwilightsPromise.LETTER)
                standAt(ENNIUS_INNER, teleport = true)
                talk("vmq2_ennius_inner_palace", at = ENNIUS_INNER)
                expectState(TwilightsPromise.REGULUS)

                // Regulus, Renu and the Teomat.
                standAt(REGULUS_FORTIS, teleport = true)
                talk("vmq2_quetzal_keeper_fortis", at = REGULUS_FORTIS, options = listOf("I was told to ask you about getting to the Teomat."))
                expectState(TwilightsPromise.FEED_RENU)
                expectCarrying("vmq2_quetzal_feed")
                npcOp("quetzal_fortis", "Feed", at = RENU_FORTIS)
                expectState(TwilightsPromise.FLY)
                npcOp("quetzal_fortis", "Travel", at = RENU_FORTIS, expectDialogue = false)
                expectState(TwilightsPromise.TEOMAT)
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectState(TwilightsPromise.METZLI_LIBRARY)
                standAt(METZLI_TEOMAT, teleport = true)
                talk("vmq2_metzli_teomat", at = METZLI_TEOMAT)
                expectState(TwilightsPromise.CULTISTS)
                for (cultist in CULTIST_ORDER) killSpawned(cultist, near = METZLI_TEOMAT, radius = 4)
                expectState(TwilightsPromise.CULTISTS_DONE)

                // The Prince.
                standAt(ITZLA_TEOMAT, teleport = true)
                server("before completion") {
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                    xpBefore = it.statMap.getXP(stats.thieving)
                }
                talk("vmq2_itzla_teomat", at = ITZLA_TEOMAT)
                expectComplete()
                server("rewards: 1 quest point, 3,000 thieving xp") {
                    it.syncQuestPoints()
                    check(it.questPoints - qpBefore == 1) { "qp +${it.questPoints - qpBefore}" }
                    val expected = (3_000 * it.skillXpRate(stats.thieving) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.thieving) - xpBefore
                    check(gained == expected) { "thieving +$gained xp, expected $expected" }
                }
            }
        )

    /** Without Children of the Sun the twins refuse, and the temple gate stays shut before Metzli. */
    @Test
    fun GameTestState.`twilights promise requirements`() =
        runPlaythrough(
            playthrough(TWILIGHTS_PROMISE, TwilightsPromise::class) {
                standAt(ENNIUS_OUTER, teleport = true)
                // The Transcript has no refusal (Varlamore needs Children of the Sun): the runner's message, no chat.
                npcOp("vmq2_ennius_outer_palace", "Talk-to", at = ENNIUS_OUTER, expectDialogue = false)
                expectMessage("You don't meet the requirements to start Twilight's Promise.")
                expectState(0)
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                talk("vmq2_ennius_outer_palace", at = ENNIUS_OUTER, options = listOf("Yes."))
                expectState(TwilightsPromise.TALK_METZLI)
                standAt(TEMPLE_GATE.translate(-1, 0), teleport = true)
                locOp("vmq2_temple_gate", "Open", near = TEMPLE_GATE, radius = 2, expectDialogue = true)
                expectHeard("The gate is securely locked.")
            }
        )

    private companion object {
        val REGULUS_VARROCK_AT = CoordGrid(3281, 3413, 0)
        val ENNIUS_OUTER = CoordGrid(1687, 3141, 0)
        val ENNIUS_INNER = CoordGrid(1684, 3156, 0)
        val METZLI_AT = CoordGrid(1697, 3087, 0)
        val TEMPLE_STAIRS = CoordGrid(1692, 3088, 0)
        val TEMPLE_GATE = CoordGrid(1698, 9496, 0)
        val ITZLA_CRYPT = CoordGrid(1685, 9514, 0)
        val BAZAAR_KNIGHT = CoordGrid(1683, 3105, 0)
        val CITIZEN = CoordGrid(1686, 3109, 0)
        val NEL = CoordGrid(1747, 3119, 0)
        val WRONG_CRATE = CoordGrid(1745, 3123, 0)
        val RIGHT_CRATE_SIDE = CoordGrid(1777, 3148, 0)
        val VELAM = CoordGrid(1722, 3074, 0)
        val AZALI_FOUNTAIN = CoordGrid(1756, 3069, 0)
        val MEZAN = CoordGrid(1804, 9522, 0)
        val LETTER_CHEST = CoordGrid(1648, 3142, 2)
        val LETTER_CHEST_SIDE = CoordGrid(1648, 3143, 2)
        val REGULUS_FORTIS = CoordGrid(1700, 3143, 0)
        val RENU_FORTIS = CoordGrid(1697, 3142, 0)
        val ITZLA_TEOMAT = CoordGrid(1454, 3173, 0)
        val METZLI_TEOMAT = CoordGrid(1448, 3196, 0)
        val CULTIST_ORDER =
            listOf(
                "vmq2_cultist_m_1",
                "vmq2_cultist_f_1",
                "vmq2_cultist_m_2",
                "vmq2_cultist_f_2",
                "vmq2_cultist_m_3",
                "vmq2_cultist_f_3",
                "vmq2_cultist_m_1",
                "vmq2_cultist_f_1",
            )
    }
}
