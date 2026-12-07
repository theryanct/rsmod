package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.slayer.Slayer
import org.rsmod.content.skills.slayer.SlayerRewards
import org.rsmod.content.skills.slayer.SlayerVarps
import org.rsmod.map.CoordGrid

/**
 * Remote Slayer (::features, default on; Authored, Ryan): the enchanted gem's Activate gives the
 * master's menu from anywhere, switching masters mid-task resets the streak (the OSRS Turael-reset
 * rule), and finishing a task gets the next one at once.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RemoteSlayerTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Slayer::class, SlayerRewards::class, block = block)
        )

    private fun PlaythroughBuilder.combat40() {
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 40)
    }

    @Test
    fun GameTestState.`switching master mid-task resets the streak and assigns a new task`() = run {
        combat40()
        give("slayer_gem")
        server("Turael task, streak 5") {
            VarPlayerIntMapSetter.set(it, SlayerVarps.task, stableId("cows"))
            VarPlayerIntMapSetter.set(it, SlayerVarps.count, 10)
            VarPlayerIntMapSetter.set(it, SlayerVarps.streak, 5)
            VarPlayerIntMapSetter.set(it, SlayerVarps.master, stableId("Turael"))
            VarPlayerIntMapSetter.set(it, SlayerVarps.current_master, stableId("Turael"))
        }
        heldOp("slayer_gem", "Activate", options = listOf("I'd like to change Slayer master.", "Mazchna"), expectDialogue = true)
        expectHeard("Your unfinished task has been cancelled and your task streak reset.")
        server("Mazchna's task, streak 0") {
            assertEquals(0, it.vars[SlayerVarps.streak])
            assertEquals(stableId("Mazchna"), it.vars[SlayerVarps.current_master])
            assertEquals(stableId("Mazchna"), it.vars[SlayerVarps.master])
            check(it.vars[SlayerVarps.count] > 0) { "no new task from Mazchna" }
        }
    }

    @Test
    fun GameTestState.`the last kill of a task assigns the next one`() = run {
        give("slayer_gem")
        server("one cow to go for Turael") {
            VarPlayerIntMapSetter.set(it, SlayerVarps.task, stableId("cows"))
            VarPlayerIntMapSetter.set(it, SlayerVarps.count, 1)
            VarPlayerIntMapSetter.set(it, SlayerVarps.master, stableId("Turael"))
            VarPlayerIntMapSetter.set(it, SlayerVarps.current_master, stableId("Turael"))
        }
        kill("cow", at = LUMBRIDGE_COWS)
        expectHeard("Turael has assigned you a new task: kill ")
        server("a new Turael task") {
            check(it.vars[SlayerVarps.count] > 0) { "no task after the last kill" }
            assertEquals(stableId("Turael"), it.vars[SlayerVarps.master])
        }
    }

    @Test
    fun GameTestState.`the gem opens the rewards shop`() = run {
        give("slayer_gem")
        server("1000 points") { VarPlayerIntMapSetter.set(it, SlayerVarps.points, 1000) }
        heldOp("slayer_gem", "Activate", options = listOf("Rewards (points, cancel or block a task)."), expectDialogue = true)
        // The shop is checked by buying from it (a click fails with no interface open).
        ifButton("slayer_rewards:buy_items", sub = 0, op = 2)
        expectHeard("You spend ")
    }

    private companion object {
        val LUMBRIDGE_COWS = CoordGrid(3259, 3275, 0)

        /** SlayerData.stableId (internal to the slayer module). */
        fun stableId(key: String): Int = (key.hashCode() and 0x7FFFFFFF).let { if (it == 0) 1 else it }
    }
}
