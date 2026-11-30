package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clientofkourend.ClientOfKourend
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.clientofkourend.VeosBoat

/**
 * Client of Kourend from Port Sarim. Regression (Ryan 2026-11-28): Veos never sailed (the travel
 * variant was never shown and its ops were unbound). After X Marks the Spot the Port Sarim Veos
 * shows `veos_visible_travel`; its "Port Piscarilius" op sails there.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ClientOfKourendPlaythroughTest {
    @Test
    fun GameTestState.`client of kourend start after veos boat`() =
        runPlaythrough(
            // VeosBoat binds the travel ops (a separate script; without it the op did nothing).
            playthrough(CLIENT_OF_KOUREND, ClientOfKourend::class, VeosBoat::class) {
                // X Marks the Spot complete (its quest varbit) and the travel variant shown.
                setVarbit("cluequest", 8)
                setVarbit("veos_sarim_vis", 4)
                setVarbit("veos_pisc_vis", 2)
                npcOp(
                    "veos_sarim",
                    "Port Piscarilius",
                    at = coords("0_47_50_46_53"),
                    expectDialogue = false,
                )
                // Quick guide 1: Veos on the Port Piscarilius dock.
                talk(
                    "veos",
                    at = coords("0_28_57_32_42"),
                    options = listOf("Have you got any quests for me?", "Yes."),
                )
                expectState(1)
                expectCarrying("veos_scroll")
            }
        )
}
