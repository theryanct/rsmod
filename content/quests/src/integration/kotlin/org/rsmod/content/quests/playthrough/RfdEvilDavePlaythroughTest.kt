package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing Evil Dave, per the OSRS Wiki walkthrough: Inspect Evil Dave, ask
 * Dave in his mum's cellar what he ate, Doris's spices, the cat catches a hell-rat (Chase), season
 * a stew one dose of each spice (the recipe pinned to 1 each), Dave tastes it, and the stew goes on
 * the frozen Dave.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdEvilDavePlaythroughTest {
    @Test
    fun GameTestState.`freeing evil dave playthrough`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class, GertrudesCat::class, Pets::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                rfdPrerequisites()
                daveSteps { world!! }
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`evil dave eats a wrong stew and leaves the bowl`() =
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdDave.SPICES)
                for (spice in listOf("red", "yellow", "brown", "orange")) {
                    setVarbit("hundred_dave_${spice}_target", 1)
                }
                // Two doses of red where Dave wants one.
                give("stew")
                give("hundred_dave_spice_red_2")
                useOnHeld("hundred_dave_spice_red_2", "stew")
                useOnHeld("hundred_dave_spice_red_1", "hundred_dave_stew")
                for (spice in listOf("yellow", "brown", "orange")) {
                    give("hundred_dave_spice_${spice}_1")
                    useOnHeld("hundred_dave_spice_${spice}_1", "hundred_dave_stew")
                }
                expectVarbit("hundred_dave_red", 2)
                standAt(CELLAR, teleport = true)
                useOnNpc("hundred_dave_stew", "hundred_evil_dave", at = DAVE, scripted = true)
                expectState(RfdDave.SPICES)
                expectNotCarrying("hundred_dave_stew")
                expectCarrying("bowl_empty")
                expectVarbit("hundred_dave_red", 0)
            }
        )

    /** rsmod-backlog#1274: a lost stew's doses (red at the limit of 3) don't refuse the next stew's first dose. */
    @Test
    fun GameTestState.`evil dave a new stew after a lost one takes its spice`() =
        runPlaythrough(
            playthrough(RFD_DAVE, RfdDave::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                forceState(RfdDave.SPICES)
                give("stew")
                give("hundred_dave_spice_red_3")
                useOnHeld("hundred_dave_spice_red_3", "stew")
                useOnHeld("hundred_dave_spice_red_2", "hundred_dave_stew")
                useOnHeld("hundred_dave_spice_red_1", "hundred_dave_stew")
                expectVarbit("hundred_dave_red", 3)
                server("the stew is lost") { player ->
                    val id = PlaythroughNames.obj("hundred_dave_stew")
                    for (slot in player.inv.indices) if (player.inv[slot]?.id == id) player.inv[slot] = null
                }
                give("stew")
                give("hundred_dave_spice_red_1")
                useOnHeld("hundred_dave_spice_red_1", "stew")
                expectCarrying("hundred_dave_stew")
                expectVarbit("hundred_dave_red", 1)
            }
        )

    internal companion object {
        /** The whole part, with its prerequisites done; also played by RfdFullPlaythroughTest. */
        fun PlaythroughBuilder.daveSteps(world: () -> GameTestScope) {
            standAt(DINING, teleport = true)
            locOp("hundred_dave_base", "Inspect", near = STATUE, radius = 1, expectDialogue = true)
            expectState(RfdDave.DAVE_INSPECTED)

            standAt(CELLAR, teleport = true)
            talk(
                "hundred_evil_dave",
                at = DAVE,
                options = listOf("What did you eat at the secret council meeting?", "You've got to tell me because the magic requires it!"),
            )
            expectState(RfdDave.TOLD_STEW)

            // Doris rolls Dave's recipe: 0 each is one dose of every spice.
            pinRandom(0, 0, 0, 0)
            talk("hundred_dave_mum", at = DORIS)
            expectState(RfdDave.SPICES)

            standAt(CELLAR, teleport = true)
            give(CAT)
            heldOp(CAT, "Drop", expectDialogue = false)
            idle(2)
            server("a hell-rat beside the cat") { _ ->
                val scope = world()
                val rat = scope.npcTypes.values.first { it.internalName == "hundred_dave_hellrat" }
                scope.allocZoneCollision(RAT)
                scope.spawnNpc(RAT, rat)
            }
            // The catch roll (0 catches), the spice (0 is red) and its doses (0 is one).
            pinRandom(0, 0, 0)
            npcOp("growncat", "Chase", at = CELLAR, scripted = true, expectDialogue = false)
            idle(4)
            expectCarrying("hundred_dave_spice_red_1")
            // The other three spices: more hell-rats, same catch.
            give("hundred_dave_spice_yellow_1")
            give("hundred_dave_spice_brown_1")
            give("hundred_dave_spice_orange_1")

            give("stew")
            useOnHeld("hundred_dave_spice_red_1", "stew")
            expectCarrying("hundred_dave_stew")
            useOnHeld("hundred_dave_spice_yellow_1", "hundred_dave_stew")
            useOnHeld("hundred_dave_spice_brown_1", "hundred_dave_stew")
            useOnHeld("hundred_dave_spice_orange_1", "hundred_dave_stew")
            useOnNpc("hundred_dave_stew", "hundred_evil_dave", at = DAVE, scripted = true)
            expectState(RfdDave.CONFIRMED)
            expectCarrying("hundred_dave_stew")

            standAt(DINING, teleport = true)
            useOnLoc("hundred_dave_stew", "hundred_dave_base", near = STATUE, radius = 1, expectDialogue = true)
            expectComplete()
        }

        const val CAT = "growncatobject"
        val STATUE = CoordGrid(1865, 5323, 0)
        val DINING = CoordGrid(1863, 5322, 0)
        val CELLAR = CoordGrid(3078, 9890, 0)
        val DAVE = coords("0_48_154_8_34")
        val DORIS = coords("0_48_54_7_36")
        val RAT = CoordGrid(3078, 9888, 0)
    }
}
