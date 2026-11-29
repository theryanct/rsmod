package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.witchspotion.WitchsPotion
import org.rsmod.content.quests.witchspotion.WitchsPotion.Companion.WITCHS_POTION
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Witch's Potion, one step per OSRS Wiki Quick guide step: Hetty in Rimmington, a rat's tail from
 * a rat in the archery shop west of her house (only drops once the quest is started), an eye of
 * newt, burnt meat and an onion, then Hetty's cauldron. Npc coords are the world spawns
 * (`npcs.toml`); the cauldron is the Wiki map's.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WitchsPotionPlaythroughTest {
    @Test
    fun GameTestState.`witchs potion playthrough`() =
        runPlaythrough(
            playthrough(WITCHS_POTION, *SCRIPTS) {
                toIngredients()
                // Finishing up 1: Hetty takes all four.
                talk("hetty")
                ingredientsTaken()
                // Finishing up 2: drink from the cauldron.
                locOp("hettycauldron", "Drink-from", near = CAULDRON, radius = 3)
                expectComplete()
            }
        )

    /**
     * Interruption: the ingredients leave and state 2 is set before Hetty's section runs, so
     * closing at the hand-in box keeps the progress; she then asks you to drink and the cauldron
     * finishes it.
     */
    @Test
    fun GameTestState.`witchs potion close the hand-in then talk again`() =
        runPlaythrough(
            playthrough(WITCHS_POTION, *SCRIPTS) {
                toIngredients()
                talk("hetty", closeAt = CloseAt.Box)
                ingredientsTaken()
                talk("hetty")
                expectState(GIVEN)
                locOp("hettycauldron", "Drink-from", near = CAULDRON, radius = 3)
                expectComplete()
            }
        )

    /** Starting off, then every ingredient carried. */
    private fun PlaythroughBuilder.toIngredients() {
        // Starting off: Hetty in her house in Rimmington.
        talk("hetty", at = HETTY, options = listOf("I am in search of a quest.", "Yes."))
        expectState(STARTED)
        // Collecting 1: a rat's tail (the quest drops it on the rat's tile). If the drop is
        // missing, pickUp places one itself and logs a WARN; check the report for it.
        kill("rat", at = RAT)
        pickUp("rats_tail", near = RAT, radius = 2)
        expectCarrying("rats_tail")
        // Collecting 2-4: eye of newt (Betty's shop), burnt meat, onion (not under test).
        give("eye_of_newt")
        give("burnt_meat")
        give("onion")
    }

    private fun PlaythroughBuilder.ingredientsTaken() {
        expectState(GIVEN)
        for (obj in INGREDIENTS) expectNotCarrying(obj)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                WitchsPotion::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        /** The `hetty` varp's stages (WitchsPotion's KDoc: 1 started, 2 ingredients given). */
        const val STARTED = 1
        const val GIVEN = 2

        val HETTY = coords("0_46_50_24_6")
        /** A rat in Brian's archery shop, west of Hetty (world-spawns npcs.toml). */
        val RAT = coords("0_46_50_15_2")
        /** Hetty's cauldron (Wiki map 2967,3205). */
        val CAULDRON = CoordGrid(2967, 3205, 0)
        val INGREDIENTS = listOf("rats_tail", "eye_of_newt", "burnt_meat", "onion")
    }
}
