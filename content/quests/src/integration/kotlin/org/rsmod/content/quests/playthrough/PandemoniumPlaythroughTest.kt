package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.pandemonium.Pandemonium
import org.rsmod.content.quests.pandemonium.Pandemonium.Companion.PANDEMONIUM
import org.rsmod.content.skills.sailing.PortTasks
import org.rsmod.map.CoordGrid

/**
 * Pandemonium, one step per OSRS Wiki Quick guide step, from Will and Anne to Junior Jim's
 * captain's log. The spawns are the multinpc parents in `npcs.toml`; the quest binds their
 * Talk-to children.
 *
 * Will and Anne's ship is a heading menu here: six legs south (25 tiles each) reach the wreck from
 * Port Sarim. Wind gusts are random but only relabel the menu's last option, so the headings stay
 * the same. Then the cargo (the ledger tables are the Sailing module's `PortTasks`, loaded here; the
 * voyage between them isn't sailed), Jim's reward and Steve's Old Grog finale (complete).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PandemoniumPlaythroughTest {
    @Test
    fun GameTestState.`pandemonium playthrough`() =
        runPlaythrough(
            playthrough(PANDEMONIUM, Pandemonium::class, PortTasks::class) {
                // Salvaging: Will (or Anne) on the Port Sarim docks. One conversation covers the
                // job, the voyage south, the salvaging hook, the swim ashore and Steve's greeting.
                talk(
                    "sailing_intro_will_sarim",
                    at = WILL,
                    options =
                        listOf("Yes.", "I guess I'm ready...") +
                            List(LEGS_SOUTH) { "Head south." } +
                            "Deploy the salvaging hook.",
                    // A chat closed after the swim ashore: Steve carries on (before it, Will does).
                    resumeNpc = "steve_beanie" to STEVE,
                    resumeFromState = Pandemonium.WASHED_UP,
                )
                expectState(20)
                expectCarrying("sailing_intro_cup")
                // Facilities: Ribs, then Steve about Will and Anne.
                talk("sailing_intro_ribs", at = RIBS, options = listOf("No, tell me about him."))
                expectState(22)
                talk(
                    "steve_beanie",
                    at = STEVE,
                    options =
                        listOf(
                            "About Will and Anne...",
                            "Do you have any idea where Will and Anne might have gone?",
                        ),
                )
                expectState(26)
                // Interruption: close Junior Jim's chat before the cup changes hands. The cup stays
                // and the re-talk trades it.
                talkAndClose("junior_jim", closeAfter = 3, at = JIM)
                expectState(26)
                expectCarrying("sailing_intro_cup")
                talk("junior_jim")
                expectState(28)
                expectNotCarrying("sailing_intro_cup")
                // The shipyard: a hammer and a saw (given: the crates' op labels aren't known
                // here), then build the cargo hold from the gangplank.
                give("hammer")
                give("poh_saw")
                talk("junior_jim_shipyard", at = JIM_SHIPYARD)
                expectState(28)
                locOp("sailing_gangplank_shipyard", "Board", near = JIM_SHIPYARD, radius = 16)
                expectState(30)
                // Jim takes you back to the Pandemonium and hands over the captain's log.
                talk("junior_jim_shipyard")
                expectState(34)
                expectCarrying("sailing_log_initial")
                // The cargo: Jim's crate of ship parts from Port Sarim's ledger table, deposited at
                // the Pandemonium's (the voyage between is the runner standing the player there).
                locOp("dock_loading_bay_ledger_table_port_sarim", "Take-cargo", near = SARIM_DOCK, radius = 20, expectDialogue = true)
                expectCarrying("sailing_intro_cargo_crate")
                locOp("dock_loading_bay_ledger_table_pandemonium", "Deposit-cargo", near = PANDEMONIUM_DOCK, radius = 20, expectDialogue = true)
                expectState(44)
                // Jim's repair kits and spyglass; Steve and Old Grog finish it.
                talk("junior_jim", at = JIM)
                expectState(46)
                talk("steve_beanie", at = STEVE)
                expectComplete()
            }
        )

    /**
     * Regression (DoD item 2): the interview closed right after "Yes." (state 2); talking to Will
     * again carries it on to the voyage.
     */
    @Test
    fun GameTestState.`pandemonium interview closed after yes`() =
        runPlaythrough(
            playthrough(PANDEMONIUM, Pandemonium::class) {
                talk("sailing_intro_will_sarim", at = WILL, options = listOf("Yes."), closeAt = CloseAt.AfterPages(0))
                expectState(2)
                talk(
                    "sailing_intro_will_sarim",
                    options =
                        listOf("I guess I'm ready...") + List(LEGS_SOUTH) { "Head south." } + "Deploy the salvaging hook.",
                    resumeNpc = "steve_beanie" to STEVE,
                    resumeFromState = Pandemonium.WASHED_UP,
                )
                expectState(20)
                expectCarrying("sailing_intro_cup")
            }
        )

    /** Declining Will's start prompt leaves the quest unstarted. */
    @Test
    fun GameTestState.`pandemonium declined start`() =
        runPlaythrough(
            playthrough(PANDEMONIUM, Pandemonium::class) {
                talk("sailing_intro_will_sarim", at = WILL, options = listOf("No."))
                expectState(0)
            }
        )

    /** B2-7: the Port Sarim Sailing tutors had no Talk-to; their Wiki lines now play (both ops). */
    @Test
    fun GameTestState.`port sarim sailing tutors talk`() =
        runPlaythrough(
            playthrough(PANDEMONIUM, Pandemonium::class) {
                for (npc in listOf("sailing_charting_tutor_1op", "sailing_charting_tutor_2op")) {
                    talk(npc, at = WILL.translate(2, 0), scripted = true)
                    expectHeard("I'm afraid I only talk to proper sailors")
                }
                for (npc in listOf("sailing_crew_manager_1op", "sailing_crew_manager_2op")) {
                    talk(npc, at = WILL.translate(2, 0), scripted = true)
                    expectHeard("I'm the crew registrar.")
                }
            }
        )

    private companion object {
        val WILL = coords("0_47_50_16_8")
        val RIBS = coords("0_47_46_43_30")
        val STEVE = coords("0_47_46_42_22")
        val JIM = coords("0_47_46_50_35")
        val JIM_SHIPYARD = coords("0_32_42_37_33")
        /** The docks' gangplanks (docks.tsv); each ledger table is on that dock. */
        val SARIM_DOCK = coords("0_47_49_20_58")
        val PANDEMONIUM_DOCK = CoordGrid(3070, 2987, 0)
        /** Port Sarim (3046,3180) to the wreck (3031,3035): 6 x 25 tiles south arrive within 15. */
        const val LEGS_SOUTH = 6
    }
}
