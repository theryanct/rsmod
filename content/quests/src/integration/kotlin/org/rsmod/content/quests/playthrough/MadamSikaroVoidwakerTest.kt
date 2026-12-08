package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.voidwaker.MadamSikaro
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Madam Sikaro (Ferox Enclave Dungeon) reassembles the Voidwaker for 500,000 coins (Wiki,
 * Transcript:Madam Sikaro); short of the fee she sends you away with the parts.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MadamSikaroVoidwakerTest {
    @Test
    fun GameTestState.`three pieces and 500k make the voidwaker`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, MadamSikaro::class) {
                give("wbr_voidwaker_hilt")
                give("wbr_voidwaker_blade")
                give("wbr_voidwaker_gem")
                give("coins", 500_000)
                standAt(NEAR_SIKARO, teleport = true)
                talk(
                    "wbr_voidwakermaker",
                    options = listOf("I have this part that looks like it's from a weapon...", "Yes"),
                    at = SIKARO,
                )
                expectHeard("fuses them together to form the Voidwaker")
                expectCarrying("voidwaker")
                expectNotCarrying("wbr_voidwaker_hilt")
                expectNotCarrying("wbr_voidwaker_blade")
                expectNotCarrying("wbr_voidwaker_gem")
                expectNotCarrying("coins")
            }
        )

    @Test
    fun GameTestState.`short of the fee she refuses and keeps nothing`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, MadamSikaro::class) {
                give("wbr_voidwaker_hilt")
                give("wbr_voidwaker_blade")
                give("wbr_voidwaker_gem")
                give("coins", 499_999)
                standAt(NEAR_SIKARO, teleport = true)
                talk(
                    "wbr_voidwakermaker",
                    options = listOf("I have this part that looks like it's from a weapon..."),
                    at = SIKARO,
                )
                expectHeard("I don't have that much on me...")
                expectNotCarrying("voidwaker")
                expectCarrying("wbr_voidwaker_hilt")
                expectCarrying("wbr_voidwaker_blade")
                expectCarrying("wbr_voidwaker_gem")
                expectCarrying("coins", 499_999)
            }
        )

    private companion object {
        val SIKARO = CoordGrid(3175, 10040, 0)
        val NEAR_SIKARO = CoordGrid(3173, 10040, 0)
    }
}
