package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.AMELIA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LATHAS
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.ARDOUGNE_ROAD
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.BARBARIAN_OUTPOST
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.BORDER_NORTH
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.CAVERN_ARRIVAL
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.CHARTER_FARE
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.CORSAIR_FARE
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.WHIRLPOOL
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.WHIRLPOOL_REACH
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.WHIRLPOOL_SHORE
import org.rsmod.content.quests.playthrough.Ds2WholeQuestPlaythroughTest.Companion.account
import org.rsmod.map.CoordGrid

/**
 * The whole quest's legs that no green strict test walked before (worker 1's paper walk, 12-27), each on its own and on
 * foot from where the whole quest starts it: the three charter ships from Catherby (Land's End, Brimhaven, Corsair Cove),
 * Ardougne castle's stairs up to King Lathas, and the walk from Camelot to the whirlpool above Baxtorian Falls and its Dive
 * (Barbarian Training's strict run stops NO_ROUTE at that Dive). Each carries what the whole quest carries for the leg;
 * the account is the whole quest's ([account]). Only the start is placed.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkDs2LegsTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - seers' bank to amelia in shayzien by the land's end charter`() =
        leg {
            // The whole quest's order: Ungael's piece, then Tristan's, then Camorra's.
            setVarbit("ds2", DragonSlayerII.TWO_PIECES)
            give("coins", CHARTER_FARE)
            standAt(SEERS_BANK, teleport = true)
            talk("shayzien_historian", at = AMELIA)
            expectHeard("You'll find the entrance to the crypts in the Graveyard of Heroes")
            expectVarbit("ds2_zeah", Ds2Crypt.AMELIA)
        }

    @Test
    fun GameTestState.`strict - seers' bank to the kharazi border by the brimhaven charter`() =
        leg {
            setVarbit("ds2", DragonSlayerII.THREE_PIECES)
            give("coins", KARAMJA_COINS)
            standAt(SEERS_BANK, teleport = true)
            standAt(BORDER_NORTH)
        }

    @Test
    fun GameTestState.`strict - camelot to king lathas up ardougne castle's stairs`() =
        leg {
            setVarbit("ds2", DragonSlayerII.RECRUIT)
            setVarbit("ds2_amik", 1)
            standAt(CAMELOT_LANDING, teleport = true)
            standAt(ARDOUGNE_ROAD)
            // The whole quest's account has Underground Pass done: Regicide's start wants Lathas too (QuestTalk's menu).
            talk("kinglathas_vis", at = LATHAS, options = listOf("Speak about Dragon Slayer II", "Talk about the dragon threat."))
            expectVarbit("ds2_lathas", 1)
        }

    @Test
    fun GameTestState.`strict - camelot to the whirlpool and its dive into the ancient cavern`() =
        leg {
            setVarbit("ds2", DragonSlayerII.FORGE)
            standAt(CAMELOT_LANDING, teleport = true)
            standAt(BARBARIAN_OUTPOST)
            standAt(WHIRLPOOL_SHORE)
            locOp("brut_whirlpool", "Dive in", near = WHIRLPOOL, radius = WHIRLPOOL_REACH, expectDialogue = true, options = listOf("Yes, I wish to enter the unknown."))
            expectNear(CAVERN_ARRIVAL, radius = 1)
        }

    @Test
    fun GameTestState.`strict - camelot to alec in the myths' guild by the corsair cove charter`() =
        leg {
            setVarbit("ds2", DragonSlayerII.FINISHING)
            give("coins", CORSAIR_FARE)
            standAt(CAMELOT_LANDING, teleport = true)
            standAt(ALEC_FRONT)
        }

    private fun GameTestState.leg(steps: PlaythroughBuilder.() -> Unit) {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.SCRIPTS) {
                account()
                steps()
            }
        )
    }

    private companion object {
        /** Ds2WholeQuestPlaythroughTest's TO_KARAMJA coins: the Brimhaven charter's 480 and 100 over. */
        const val KARAMJA_COINS = 580
        val SEERS_BANK = Ds2GrandShipPlaythroughTest.SEERS_BANK
        val CAMELOT_LANDING = Ds2GrandShipPlaythroughTest.CAMELOT_LANDING
        /** The whole quest's start tile, beside Alec (strictStart = ALEC.translate(0, -1)). */
        val ALEC_FRONT: CoordGrid = ALEC.translate(0, -1)
    }
}
