package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.teamrewards.TeamRewardsScript
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.awowogei.HotRocks
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.content.skills.agility.Agility
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing King Awowogei, per the OSRS Wiki walkthrough: Inspect him, ask him on
 * Ape Atoll, the three wise monkeys name the dish and then the right nuts and banana, tchiki nuts from
 * the cave as a ninja, a red banana as a gorilla, a snake from Crash Island's pit, stuff it, cook it on
 * the long hot rock behind the coals as a zombie, and feed the king.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdAwowogeiPlaythroughTest {
    @Test
    fun GameTestState.`freeing king awowogei playthrough`() =
        runPlaythrough(
            playthrough(
                RFD_AWOWOGEI,
                RfdAwowogei::class,
                HotRocks::class,
                SnakePit::class,
                RecipeForDisaster::class,
                MonkeyMadnessI::class,
                TeamRewardsScript::class,
                Agility::class,
            ) {
                // Another Cook's Quest done, the council frozen, Monkey Madness I complete.
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                rfdPrerequisites()
                setLevel("cooking", 70)
                awowogeiSteps()
            }
        )

    internal companion object {
        /** The whole part, with its prerequisites done; also played by RfdFullPlaythroughTest. */
        fun PlaythroughBuilder.awowogeiSteps() {
            strictTeleportArea(3050..3062, 5477..5492, "behind the coals: the script carries players over them (HotRocksTest)")
            // Made in Monkey Madness I or with Zooknock after it.
            give("mm_amulet_of_monkey_speak")
            for (greegree in listOf(NINJA, GORILLA, ZOMBIE)) give(greegree)

            standAt(DINING, teleport = true)
            locOp("hundred_monkey_base", "Inspect", near = STATUE, radius = 1, expectDialogue = true)
            expectState(RfdAwowogei.INSPECTED)

            wear("mm_amulet_of_monkey_speak")
            heldOp(NINJA, "Hold")
            standAt(APE_ATOLL_DOCK, teleport = true) // Lumdo's boat; from there on foot through Marim's gate.
            locOp("mm_bamboo_largedoor", "Open", near = MARIM_GATE, radius = 3, side = Side.South)
            expectNear(BEHIND_GATE, radius = 1, walkable = true)
            talk("mm_elder_guard_1", at = GUARD)
            expectNear(THRONE_ROOM, radius = 2, walkable = true)
            locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = true)
            expectState(RfdAwowogei.KING_ASKED)
            talk("hundred_ilm_mizaru", at = MONKEYS, options = listOf("What are you doing here?"))
            expectState(SnakePit.DISH_KNOWN)

            // Picked on the island, as anywhere: not this quest's content.
            give("mm_monkey_nuts")
            give("banana")
            talk("hundred_ilm_mizaru", at = MONKEYS)
            expectVarbit("hundred_ilm_nuts", RfdAwowogei.NAMED)
            talk("hundred_ilm_mizaru", at = MONKEYS)
            expectVarbit("hundred_ilm_banana", RfdAwowogei.NAMED)

            // Wiki: over the agility course as a ninja, to the hut right after the rope swing.
            standAt(COURSE_START)
            for ((obstacle, end) in COURSE) {
                val (loc, op, at) = obstacle
                locOp(loc, op, near = at, radius = 3)
                idle(8)
                expectNear(end, radius = 0, walkable = true)
            }
            standAt(RfdAwowogei.NUT_CAVE_MOUTH)
            locOp("100_ilm_vine_hole", "Enter", near = VINE_HOLE, radius = 1, expectDialogue = true)
            expectNear(RfdAwowogei.NUT_CAVE, radius = 0, walkable = true)
            locOp("100_ilm_monkey_nut_bush_01", "Pick", near = BUSH, radius = 1, expectDialogue = true)
            expectCarrying("hundred_ilm_tchiki_monkey_nuts")
            locOp("100_ilm_light_exit_with_rope", "Climb-up", near = CAVE_ROPE, radius = 1)
            expectNear(RfdAwowogei.NUT_CAVE_MOUTH, radius = 0, walkable = true)
            locOp("100_ilm_agility_tree_base", "Climb-down", near = COURSE_LAST_TREE, radius = 2)
            idle(8)
            expectNear(COURSE_END, radius = 0, walkable = true)

            give("rope")
            heldOp(GORILLA, "Hold")
            standAt(BY_THE_TREE)
            useOnLoc("rope", "100_ilm_banana_tree_before", near = TREE, radius = 1)
            expectCarrying("hundred_ilm_red_banana")

            // To Lumdo's boat for Crash Island, and back.
            locOp("mm_bamboo_largedoor_left", "Open", near = MARIM_GATE, radius = 3, side = Side.North)
            expectNear(BEFORE_GATE, radius = 1, walkable = true)
            standAt(APE_ATOLL_DOCK)
            locOp("mm_bamboo_largedoor", "Open", near = MARIM_GATE, radius = 3, side = Side.South)
            expectNear(BEHIND_GATE, radius = 1, walkable = true)

            // Killed in Crash Island's pit: the drop is SnakePitTest's (by one test hit), the real fight RfdRealFightsTest's.
            give("hundred_ilm_snake_corpse")
            give("pestle_and_mortar")
            give("knife")
            useOnHeld("pestle_and_mortar", "hundred_ilm_tchiki_monkey_nuts", expectDialogue = true)
            useOnHeld("knife", "hundred_ilm_red_banana", expectDialogue = true)
            useOnHeld("hundred_ilm_sliced_red_banana", "hundred_ilm_snake_corpse", expectDialogue = true)
            expectCarrying("hundred_ilm_correctly_stuffed_snake")
            expectState(RfdAwowogei.STUFFED)
            talk("hundred_ilm_mizaru", at = MONKEYS)
            expectState(RfdAwowogei.COOKING_TOLD)

            locOp("mm_temple_trapdoor", "Open", near = TRAPDOOR, radius = 1)
            expectNear(MonkeyMadnessI.TEMPLE_DUNGEON, radius = 0, walkable = true)
            locOp("100_ilm_zombie_cave_crack", "Enter", near = TEMPLE_CRACK, radius = 1, expectDialogue = true)
            expectNear(HotRocks.CAVE_SIDE, radius = 0, walkable = true)
            heldOp(ZOMBIE, "Hold")
            standAt(ROCK_SIDE, teleport = true)
            pinRandom(0) // The cooking roll: it can burn.
            useOnLoc(
                "hundred_ilm_correctly_stuffed_snake",
                "100_ilm_long_hot_rock_empty",
                near = ROCK,
                radius = 2,
                expectDialogue = true,
            )
            expectCarrying("hundred_ilm_cooked_stuffed_snake")
            expectState(RfdAwowogei.COOKED)

            standAt(DINING, teleport = true)
            useOnLoc("hundred_ilm_cooked_stuffed_snake", "hundred_monkey_base", near = STATUE, radius = 1, expectDialogue = true)
            expectComplete()
            expectState(50)
            expectNotCarrying("hundred_ilm_cooked_stuffed_snake")
        }

        const val NINJA = "mm_monkey_greegree_for_small_ninja_monkey"
        const val GORILLA = "mm_monkey_greegree_for_normal_gorilla"
        const val ZOMBIE = "mm_monkey_greegree_for_small_zombie_monkey"

        val DINING = CoordGrid(1863, 5320, 0)
        val STATUE = CoordGrid(1865, 5319, 0)
        val GUARD = coords("0_43_43_50_7")
        val APE_ATOLL_DOCK = CoordGrid(2801, 2706, 0)
        val MARIM_GATE = CoordGrid(2720, 2766, 0)
        val BEHIND_GATE = CoordGrid(2720, 2767, 0)
        val BEFORE_GATE = CoordGrid(2720, 2765, 0)
        val THRONE_ROOM = CoordGrid(2802, 2763, 0)
        val MONKEYS = CoordGrid(2788, 2795, 0)
        val VINE_HOLE = CoordGrid(2758, 2729, 0)
        val BUSH = CoordGrid(3020, 5457, 0)
        val CAVE_ROPE = CoordGrid(3025, 5457, 0)
        val TREE = CoordGrid(2696, 2785, 0)
        val BY_THE_TREE = CoordGrid(2700, 2784, 0)
        /** The agility course (WesternDiaryHardTest): each obstacle with where it ends. */
        val COURSE_START = CoordGrid(2755, 2742, 0)
        val COURSE =
            listOf(
                Triple("100_ilm_stepping_stone", "Jump-to", CoordGrid(2754, 2742, 0)) to CoordGrid(2753, 2742, 0),
                Triple("100_ilm_climbable_tree", "Climb", CoordGrid(2753, 2741, 0)) to CoordGrid(2752, 2741, 2),
                Triple("100_ilm_monkeybars_start", "Swing across|Swing Across", CoordGrid(2752, 2741, 2)) to CoordGrid(2747, 2741, 0),
                Triple("100_ilm_cliff_climb_1", "Climb-up", CoordGrid(2746, 2741, 0)) to CoordGrid(2742, 2741, 0),
                Triple("100_ilm_rope_swing", "Swing", CoordGrid(2752, 2731, 0)) to CoordGrid(2756, 2731, 0),
            )
        val COURSE_LAST_TREE = CoordGrid(2757, 2734, 0)
        val COURSE_END = CoordGrid(2770, 2747, 0)
        val TRAPDOOR = CoordGrid(2807, 2785, 0)
        val TEMPLE_CRACK = CoordGrid(2805, 9199, 0)
        val ROCK = CoordGrid(3056, 5484, 0)
        val ROCK_SIDE = CoordGrid(3058, 5485, 0)
    }
}
