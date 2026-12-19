package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit

/**
 * Crash Island's snake pit (Recipe for Disaster: Freeing King Awowogei, OSRS Wiki): in through the
 * hole, out by the rope, and the Big Snakes' corpse, which only drops once the wise monkeys have
 * named the dish. Real deaths of the world-spawned snakes; the drops must be on the floor
 * (`placeIfMissing = false`).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SnakePitTest {
    @Test
    fun GameTestState.`the pit leads down and its rope leads back out`() =
        pit {
            standAt(SnakePit.PIT_MOUTH, teleport = true)
            enter("No, I'm going to run away and cry")
            expectNear(SnakePit.PIT_MOUTH, radius = 1)
            enter("Yes, I'm as hard as nails.")
            expectNear(SnakePit.PIT_FLOOR, radius = 0, walkable = true)
            locOp("100_ilm_light_streaming_with_rope", "Climb", near = ROPE, radius = 1, expectDialogue = true)
            expectHeard("You climb up the rope and out of the pit.")
            expectNear(SnakePit.PIT_MOUTH, radius = 0, walkable = true)
        }

    @Test
    fun GameTestState.`before the monkeys name the dish a big snake drops only bones`() =
        pit {
            setVarbit("hundred_ilm_quest", SnakePit.DISH_KNOWN - 1)
            killSnake()
            pickUp("bones", near = SNAKE, radius = 12, placeIfMissing = false)
            expectCarrying("bones")
            expectNotOnFloor("hundred_ilm_snake_corpse", near = SNAKE)
        }

    @Test
    fun GameTestState.`once the dish is known a big snake drops its corpse too`() =
        pit {
            setVarbit("hundred_ilm_quest", SnakePit.DISH_KNOWN)
            killSnake()
            pickUp("hundred_ilm_snake_corpse", near = SNAKE, radius = 12, placeIfMissing = false)
            pickUp("bones", near = SNAKE, radius = 12, placeIfMissing = false)
            expectCarrying("hundred_ilm_snake_corpse")
            expectCarrying("bones")
        }

    private fun GameTestState.pit(steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_INTRO,
                RecipeForDisaster::class,
                SnakePit::class,
                QuestDropsScript::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                // On by default: plain bones would fall as a note (cert_bones).
                server("noted drops off") { it.setFeature(Feature.NotedDrops, false) }
                steps()
            }
        )

    private fun PlaythroughBuilder.enter(answer: String) =
        locOp(
            "100_ilm_snakepit_entrance",
            "Enter",
            near = HOLE,
            radius = 1,
            options = listOf(answer),
            expectDialogue = true,
        )

    private fun PlaythroughBuilder.killSnake() = kill("hundred_ilm_snake", at = SNAKE)

    private companion object {
        val HOLE = coords("0_45_42_41_33")
        val ROPE = coords("0_47_85_15_48")
        val SNAKE = coords("0_47_85_12_44")
    }
}
