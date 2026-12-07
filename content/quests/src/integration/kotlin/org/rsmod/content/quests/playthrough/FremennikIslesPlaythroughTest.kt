package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremennikisles.FremennikIslesFerries
import org.rsmod.content.quests.fremennikisles.FremennikIslesNeitiznot
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.map.CoordGrid

/**
 * The Fremennik Isles, Jatizso (phase 1): Mord's start and ferry, the King's audience, Hrafn's raw
 * tuna (used on the cat, or handed over through the King), the Red Axe ore (noted through the King,
 * unnoted through Thorkel), the briefing and the jester costume chest; Maria only sails to
 * Neitiznot once the King has sent you.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FremennikIslesPlaythroughTest {
    private fun GameTestState.isles(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                FREMENNIK_ISLES,
                FremennikIsles::class,
                FremennikIslesFerries::class,
                FremennikIslesNeitiznot::class,
            ) {
                completeOtherQuest(FREMENNIK_TRIALS)
                block()
            }
        )

    @Test
    fun GameTestState.`mord to jatizso, the cat, the ore and the jester chest`() = isles {
        setLevel("mining", 60)
        talk(
            "fris_r_ferryman_rellekka",
            at = MORD_RELLEKKA,
            options = listOf("Yes.", "Can you ferry me to Jatizso?"),
        )
        expectState(FremennikIsles.STARTED)
        idle(8)
        expectNear(JATIZSO_JETTY, radius = 4)
        talk("fris_r_king", at = KING)
        expectState(FremennikIsles.TUNA_ASKED)
        give("raw_tuna")
        useOnNpc("raw_tuna", "fris_r_kingscat", at = KING)
        expectNotCarrying("raw_tuna")
        expectState(FremennikIsles.TUNA_FED)
        talk("fris_r_king", at = KING)
        // Mining 60 when asked: six mithril (noted is fine).
        expectState(FremennikIsles.ORE_ASKED)
        give("cert_mithril_ore", 6)
        talk("fris_r_king", at = KING)
        expectNotCarrying("cert_mithril_ore")
        expectCarrying("coins", FremennikIsles.ORE_REWARD)
        expectState(FremennikIsles.SPY_MISSION)
        // One search takes the pieces in turn; the last is the menu's lone option.
        locOp(
            "fris_chest_closed",
            "Open",
            near = CHEST,
            options =
                listOf(
                    "Take the jester's hat.",
                    "Take the jester's top.",
                    "Take the jester's tights.",
                ),
            expectDialogue = true,
        )
        expectCarrying("frisd_jester_hat")
        expectCarrying("frisd_jester_top")
        expectCarrying("frisd_jester_legs")
        expectCarrying("frisd_jester_boots")
    }

    @Test
    fun GameTestState.`the king takes the tuna himself and sets the ore by mining level`() = isles {
        forceState(FremennikIsles.TUNA_ASKED)
        give("raw_tuna")
        talk("fris_r_king", at = KING)
        expectNotCarrying("raw_tuna")
        // Mining 1 when asked: eight tin.
        expectState(FremennikIsles.ORE_ASKED)
        give("tin_ore", 8)
        talk("fris_r_king", at = KING)
        expectNotCarrying("tin_ore")
        expectState(FremennikIsles.SPY_MISSION)
    }

    @Test
    fun GameTestState.`thorkel takes unnoted coal and hands over to the king`() = isles {
        forceState(FremennikIsles.ORE_ASKED)
        setVarp("fris_ore_task", 2)
        give("coal", 7)
        talk("fris_r_chancellor", at = KING)
        expectNotCarrying("coal")
        expectCarrying("coins", FremennikIsles.ORE_REWARD)
        expectState(FremennikIsles.SPY_MISSION)
    }

    @Test
    fun GameTestState.`maria sails to neitiznot once the king has sent you`() = isles {
        forceState(FremennikIsles.SPY_MISSION)
        npcOp("fris_r_ferry_rellikka", "Neitiznot", at = MORD_RELLEKKA, expectDialogue = false)
        idle(8)
        expectNear(NEITIZNOT_JETTY, radius = 4)
    }

    @Test
    fun GameTestState.`slug sends the jester in and the burgher's council gives away its plans`() =
        isles {
            forceState(FremennikIsles.SPY_MISSION)
            for (piece in JESTER) {
                give(piece)
                wear(piece)
            }
            talk("fris_spymaster", at = SLUG, options = listOf("Free stuff please.", "I am ready."))
            expectState(FremennikIslesNeitiznot.PERFORM)
            talk("fris_r_burgher", at = MAWNIS)
            expectVarbit("minimap_state", FremennikIslesNeitiznot.MINIMAP_HIDDEN)
            idle(4)
            // Mawnis calls the moves in the transcript's order; each answered in time.
            for (round in 0 until FremennikIslesNeitiznot.ROUNDS) {
                ifButton("frisd_jestertask:" + CALLS[round % CALLS.size], settle = false)
                idle(3)
            }
            expectState(FremennikIslesNeitiznot.PERFORMED)
            expectVarbit("minimap_state", 0)
            talk(
                "fris_spymaster",
                at = SLUG,
                options =
                    listOf(
                        "Yes I have.",
                        "They will be ready in two days.",
                        "Seventeen militia have been trained.",
                        "There are two bridges to repair.",
                    ),
            )
            expectCarrying("coins", FremennikIslesNeitiznot.REPORT_REWARD)
            expectState(FremennikIslesNeitiznot.MAWNIS_OFFER)
        }

    @Test
    fun GameTestState.`a wrong move ends the act and slug refuses a wrong answer`() = isles {
        forceState(FremennikIslesNeitiznot.PERFORM)
        for (piece in JESTER) {
            give(piece)
            wear(piece)
        }
        talk("fris_r_burgher", at = MAWNIS)
        idle(4)
        // The first call is "Talk, fool": a bow is wrong.
        ifButton("frisd_jestertask:frisd_bowbutton", settle = false)
        idle(2)
        expectVarbit("minimap_state", 0)
        expectState(FremennikIslesNeitiznot.PERFORM)
        forceState(FremennikIslesNeitiznot.PERFORMED)
        talk(
            "fris_spymaster",
            at = SLUG,
            options =
                listOf(
                    "Yes I have.",
                    "They are ready now.",
                    "Seventeen militia have been trained.",
                    "There are two bridges to repair.",
                ),
        )
        expectNotCarrying("coins")
        expectState(FremennikIslesNeitiznot.PERFORMED)
    }

    private companion object {
        /* Quest Helper TheFremennikIsles WorldPoints. */
        val MORD_RELLEKKA = CoordGrid(2644, 3709, 0)
        val KING = CoordGrid(2407, 3804, 0)
        val CHEST = CoordGrid(2407, 3800, 0)
        val JATIZSO_JETTY = CoordGrid(2420, 3782, 0)
        val NEITIZNOT_JETTY = CoordGrid(2311, 3782, 0)
        val SLUG = CoordGrid(2336, 3811, 0)
        val MAWNIS = CoordGrid(2335, 3799, 0)
        val JESTER =
            listOf(
                "frisd_jester_hat",
                "frisd_jester_top",
                "frisd_jester_legs",
                "frisd_jester_boots",
            )
        val CALLS =
            listOf(
                "frisd_talkbutton",
                "frisd_dancebutton",
                "frisd_jugglebutton",
                "frisd_skipbutton",
                "frisd_piebutton",
                "frisd_jigbutton",
            )
    }
}
