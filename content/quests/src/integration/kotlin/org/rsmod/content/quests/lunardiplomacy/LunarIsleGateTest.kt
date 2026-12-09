package org.rsmod.content.quests.lunardiplomacy

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.LunarDreamTestScript
import org.rsmod.content.quests.playthrough.playthrough
import org.rsmod.content.quests.playthrough.runPlaythrough
import org.rsmod.map.CoordGrid

/**
 * Lunar Isle unlock gates (checker 12-09: correct, untested). Wiki: "You must keep your Seal of
 * Passage ... on you at all times while on the Lunar Isle. If you do not, you will be teleported off
 * of the isle if you try to talk to any NPC". Lokar only sails you once he has agreed (state 30).
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarIsleGateTest {
    @Test
    fun GameTestState.`a moon clan talk without the seal sends you back to rellekka`() =
        runPlaythrough(
            playthrough(LD, LunarDiplomacy::class) {
                forceState(IN_TOWN)
                standAt(TOWN, teleport = true)
                npcOp("lunar_oneiromancer", "Talk-to", expectDialogue = false) // open floor (Jack is behind his counter)
                expectMessage("Without your Seal of Passage, the Moon Clan won't speak to you.")
                expectNear(RELLEKKA, radius = 2)
            }
        )

    @Test
    fun GameTestState.`lokar refuses the trip before he agrees and sails at 30`() =
        runPlaythrough(
            playthrough(LD, LunarDiplomacy::class) {
                forceState(10)
                standAt(RELLEKKA, teleport = true)
                talk("lunar_fremennik_pirate_by_pirateship")
                expectNear(RELLEKKA, radius = 8) // refused: no sailing before state 30
                forceState(30)
                give("lunar_seal_of_passage")
                talk("lunar_fremennik_pirate_by_pirateship", options = listOf("Go now."))
                expectNear(PIRATES_COVE, radius = 2)
            }
        )

    private companion object {
        val LD = LunarDreamTestScript.LD
        const val IN_TOWN = 130
        val TOWN = CoordGrid(2100, 3914, 0) // Quest Helper "Enter the town on Lunar Isle"
        val RELLEKKA = CoordGrid(2620, 3693, 0) // LunarIsleHooks.RELLEKKA
        val PIRATES_COVE = CoordGrid(2213, 3794, 0) // the spec's tele tile
    }
}
