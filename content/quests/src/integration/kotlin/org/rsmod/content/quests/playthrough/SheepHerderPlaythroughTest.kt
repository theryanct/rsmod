package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.sheepherder.SheepHerder
import org.rsmod.content.quests.sheepherder.SheepHerder.Companion.SHEEP_HERDER

/**
 * Sheep Herder. The full route pens the four sheep by varbit (one runner npc per name, so a
 * prodded sheep can't also be the one fed in the pen); the prod itself has its own case.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SheepHerderPlaythroughTest {
    @Test
    fun GameTestState.`sheep herder playthrough`() =
        runPlaythrough(
            playthrough(SHEEP_HERDER, SheepHerder::class) {
                val halgrive = coords("0_40_51_57_36")
                val pen = coords("0_40_52_37_34") // 2597,3362: inside the enclosure
                // Quick guide 1: Councillor Halgrive, Ardougne: the poisoned feed.
                talk("councillor_halgrive", at = halgrive, options = listOf("What's wrong?", "Yes."))
                expectState(1)
                expectCarrying("poisoned_feed")
                // 2: Doctor Orbon's protective suit (100 coins).
                give("coins", 100)
                talk("doctor_orbon", options = listOf("Okay, I'll take it."))
                expectCarrying("plague_jacket")
                expectCarrying("plague_trousers")
                expectNotCarrying("coins")
                wear("plague_jacket")
                wear("plague_trousers")
                // 3-5: each sheep penned, fed in the pen, its bones burned.
                val sheep = listOf("a", "b", "c", "d")
                for ((i, letter) in sheep.withIndex()) {
                    setVarbit("sheepherder_sheep_$letter", 1)
                    useOnNpc("poisoned_feed", "herder_plaguesheep_${i + 1}", at = pen, expectDialogue = false, scripted = true)
                    expectCarrying("sheepbones$letter")
                    useOnLoc("sheepbones$letter", "plaguesheep_furnace", near = coords("0_40_52_46_32"))
                    expectNotCarrying("sheepbones$letter")
                    expectVarbit("sheepherder_sheep_$letter", 3)
                }
                // 6: back to Halgrive.
                talk("councillor_halgrive", at = halgrive)
                expectComplete()
                expectCarrying("coins", 3100)
            }
        )

    /** Suited, with the cattleprod: one prod sends a sheep into the enclosure. */
    @Test
    fun GameTestState.`sheep herder prod`() =
        runPlaythrough(
            playthrough(SHEEP_HERDER, SheepHerder::class) {
                forceState(1)
                give("plague_jacket")
                give("plague_trousers")
                wear("plague_jacket")
                wear("plague_trousers")
                give("cattleprod")
                npcOp("herder_plaguesheep_1", "Prod", expectDialogue = false)
                expectVarbit("sheepherder_sheep_a", 1)
            }
        )
}
