package org.rsmod.content.skills.herblore

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState

/**
 * With the QuestGates toggle on, Herblore (the mixes too: extended antifire, sanfew, ...) needs
 * Druidic Ritual; with it off, nothing is gated.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreQuestGateTest {
    @Test
    fun GameTestState.`herblore mixes need druidic ritual when quest gates are on`() =
        runGameTest {
            val druid = cacheTypes.varps.values.first { it.internalName == "druidquest" }
            // QuestGates defaults on (b214): the toggle is this test's subject, so start it off.
            player.setFeature(Feature.QuestGates, false)
            assertTrue(HerbloreQuestGate.allowed(player)) { "gated with QuestGates off" }
            player.setFeature(Feature.QuestGates, true)
            assertFalse(HerbloreQuestGate.allowed(player)) { "open before Druidic Ritual" }
            VarPlayerIntMapSetter.set(player, druid, HerbloreQuestGate.DRUIDIC_RITUAL_COMPLETE - 1)
            assertFalse(HerbloreQuestGate.allowed(player)) { "open a step before complete" }
            VarPlayerIntMapSetter.set(player, druid, HerbloreQuestGate.DRUIDIC_RITUAL_COMPLETE)
            assertTrue(HerbloreQuestGate.allowed(player)) { "locked after Druidic Ritual" }
        }
}
