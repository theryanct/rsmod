package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.hunter.SpotTracking
import org.rsmod.map.CoordGrid

/**
 * Herbiboar (Wiki "Herbiboar"), the whole chain on spot-graph tracking: inspect the middle rock,
 * follow the Wiki's guaranteed tracks (C from the west -> muddy patch, D from the west -> muddy
 * patch, H from the north -> north-eastern seaweed), take H's exit to the driftwood tunnel, attack
 * it (Hunter 99: 2,461 xp) and harvest the herbiboar with magic secateurs carried. Rolls are pinned:
 * exits by their tracking.tsv order, the fossil roll (0 = numulite, 3499 = nothing), the herb count
 * (3, +1 for secateurs) and the herb chart's first roll (0 = ranarr).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbiboarTrackingTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, SpotTracking::class, block = block))

    @Test
    fun GameTestState.`track and harvest a herbiboar`() = run {
        setLevel("hunter", 99)
        setLevel("herblore", 99)
        give("fairy_enchanted_secateurs")
        var hunter = 0
        var herblore = 0
        server("xp before") {
            hunter = it.statMap.getFineXP(stats.hunter)
            herblore = it.statMap.getFineXP(stats.herblore)
        }
        // Middle rock: exit 0 is 9_0, entering C from the west -> the muddy patch.
        pinRandom(0)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = MIDDLE_ROCK)
        expectVarbit("hunting_trail_state9_0", 3)
        // C's muddy patch: 9_3 into D from the west -> D's muddy patch; the fossil roll is numulite x5.
        pinRandom(0, 0, 5)
        locOp("hunting_trail_clue9_0", "Inspect", near = C_PATCH)
        expectVarbit("hunting_trail_state9_3", 3)
        expectCarrying("fossil_numulite", 5)
        // D's muddy patch: 9_9 into H from the north -> the north-eastern seaweed; no fossil.
        pinRandom(0, 3499)
        locOp("hunting_trail_clue9_3", "Inspect", near = D_PATCH)
        expectVarbit("hunting_trail_state9_9", 3)
        // H's north-eastern seaweed: exit 1 is 10_9 to the driftwood, whose group has no spot: the end.
        pinRandom(1)
        locOp("hunting_trail_clue9_9", "Inspect", near = H_SEAWEED)
        expectVarbit("hunting_trail_state10_9", 3)
        locOp("hunting_trail_end_fossil", "Attack", near = DRIFT_TUNNEL, radius = 0)
        // The attack itself spawns the stunned herbiboar by the tunnel.
        expectNpc("fossil_herbiboar_visible", near = DRIFT_HERBIBOAR, radius = 1)
        pinRandom(3, 0)
        npcOp("fossil_herbiboar_visible", "Harvest", at = DRIFT_HERBIBOAR, expectDialogue = true, scripted = true) // DIAG
        expectCarrying("unidentified_ranarr", 4)
        expectVarbit("hunting_trail_state9_0", 0)
        expectVarbit("hunting_trail_state10_9", 0)
        // 3 inspections x 50 + 2,461 (Hunter 99); 25 Herblore xp per herb after the first.
        server("hunter xp") { p -> assertEquals(26110, p.statMap.getFineXP(stats.hunter) - hunter) }
        server("herblore xp") { p -> assertEquals(750, p.statMap.getFineXP(stats.herblore) - herblore) }
    }

    @Test
    fun GameTestState.`the other spot of the group shows nothing`() = run {
        setLevel("hunter", 80)
        pinRandom(0)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = MIDDLE_ROCK)
        // The tracks from the west land on C's muddy patch, not its smelly mushroom.
        locOp("hunting_trail_clue10_4", "Inspect", near = C_MUSHROOM)
        expectVarbit("hunting_trail_state9_3", 0)
        expectVarbit("hunting_trail_state9_4", 0)
    }

    @Test
    fun GameTestState.`hunter 80 is needed to start`() = run {
        setLevel("hunter", 79)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = MIDDLE_ROCK)
        expectVarbit("hunting_trail_state9_0", 0)
        expectVarbit("hunting_trail_state9_1", 0)
        expectVarbit("hunting_trail_state9_2", 0)
    }

    private companion object {
        val MIDDLE_ROCK = CoordGrid(3686, 3870, 0)
        val C_PATCH = CoordGrid(3699, 3875, 0)
        val C_MUSHROOM = CoordGrid(3697, 3875, 0)
        val D_PATCH = CoordGrid(3708, 3876, 0)
        val H_SEAWEED = CoordGrid(3715, 3851, 0)
        val DRIFT_TUNNEL = CoordGrid(3751, 3849, 0)
        val DRIFT_HERBIBOAR = CoordGrid(3753, 3851, 0)
    }
}
