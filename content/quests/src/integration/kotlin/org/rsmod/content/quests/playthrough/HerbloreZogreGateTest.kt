package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.herblore.HerbloreMixes

/**
 * Quest unlock gate on Sanfew serum (Zogre Flesh Eaters; Ryan 12-08: every quest unlock is locked
 * until the quest is done; unlock_probes.py listed it as never refused in a test). Druidic Ritual is
 * done in setup (Herblore itself needs it). Before Zogre: refused (authored line, the Wiki gives
 * none) and nothing is mixed. After: mixed.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreZogreGateTest {
    @Test
    fun GameTestState.`sanfew serum needs zogre flesh eaters`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herblore::class, HerbloreMixes::class) {
                questGates(true)
                completeOtherQuest(DRUIDIC_RITUAL)
                setLevel("herblore", 65)
                give("4dose2restore")
                give("unicorn_horn_dust")
                setVarbit("zogre", ZOGRE_COMPLETE - 1)
                useOnHeld("unicorn_horn_dust", "4dose2restore")
                expectMessage("You need to complete Zogre Flesh Eaters to make this.")
                expectCarrying("4dose2restore")
                expectNotCarrying("sanfew_salve_step_1_4_dose")

                setVarbit("zogre", ZOGRE_COMPLETE)
                useOnHeld("unicorn_horn_dust", "4dose2restore")
                expectCarrying("sanfew_salve_step_1_4_dose")
                expectNotCarrying("4dose2restore")
            }
        )

    private companion object {
        /** HerbloreMixes.ZOGRE_COMPLETE (zogre varbit). */
        const val ZOGRE_COMPLETE = 14
    }
}
