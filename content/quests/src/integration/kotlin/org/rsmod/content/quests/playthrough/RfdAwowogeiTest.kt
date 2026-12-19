package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.food.Eating
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.awowogei.HotRocks
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing King Awowogei, one test per mechanic: each checks what the player ends
 * up with (items, place, saved values), including the ways it is refused. The route itself is
 * [RfdAwowogeiPlaythroughTest]; the hot coals are [HotRocksTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdAwowogeiTest {
    /* Starting, and his audience on Ape Atoll */

    @Test
    fun GameTestState.`his statue needs monkey madness i`() =
        runPlaythrough(
            playthrough(RFD_AWOWOGEI, RfdAwowogei::class, RecipeForDisaster::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                standAt(DINING, teleport = true)
                locOp("hundred_monkey_base", "Inspect", near = STATUE, radius = 1)
                expectMessage("You need to complete Monkey Madness I to help King Awowogei.")
                expectState(0)
                completeOtherQuest(MONKEY_MADNESS_I)
                locOp("hundred_monkey_base", "Inspect", near = STATUE, radius = 1, expectDialogue = true)
                expectState(RfdAwowogei.INSPECTED)
            }
        )

    /** The claim on the guard and the throne must not touch Monkey Madness I while it is running. */
    @Test
    fun GameTestState.`during monkey madness i his subquest changes nothing for the guard or the throne`() =
        audience(MonkeyMadnessI.DISGUISED) {
            disguise(KARAMJAN)
            setVarbit("mm_garkor", 3)
            talk(GUARD, at = GUARD_AT)
            expectHeard("Only the Captain of the Monkey Guard")
            expectNear(GUARD_AT, radius = 2)
            throne(answers = false)
            expectMessage("Awowogei ignores you.")
            expectState(RfdAwowogei.INSPECTED)
        }

    @Test
    fun GameTestState.`after monkey madness i the guard lets a disguised player in and he is asked once`() =
        audience(MonkeyMadnessI.COMPLETE) {
            disguise(KARAMJAN)
            talk(GUARD, at = GUARD_AT)
            expectHeard("Go on through.")
            expectNear(THRONE_ROOM, radius = 2)
            throne()
            expectHeard("Do you have a particular favourite dish?")
            expectState(RfdAwowogei.KING_ASKED)
            throne()
            expectHeard("Go away, I have nothing further to say to you!")
            expectState(RfdAwowogei.KING_ASKED)
        }

    @Test
    fun GameTestState.`without a greegree neither the guard nor the king helps`() =
        audience(MonkeyMadnessI.COMPLETE) {
            give(AMULET)
            wear(AMULET)
            talk(GUARD, at = GUARD_AT)
            expectNear(GUARD_AT, radius = 2)
            throne(answers = false)
            expectMessage("Awowogei ignores you.")
            expectState(RfdAwowogei.INSPECTED)
        }

    /* The wise monkeys */

    @Test
    fun GameTestState.`the wise monkeys say nothing before the king is asked or without the amulet`() =
        atoll(RfdAwowogei.INSPECTED) {
            disguise(KARAMJAN)
            talk(MIZARU, at = MONKEYS)
            expectHeard("too busy arguing with each other")
            expectState(RfdAwowogei.INSPECTED)
            forceState(RfdAwowogei.KING_ASKED)
            unequip(AMULET)
            talk("hundred_ilm_kikazaru", at = MONKEYS)
            expectHeard("Maybe you've forgotten to wear something")
            expectState(RfdAwowogei.KING_ASKED)
        }

    @Test
    fun GameTestState.`every way of asking about the dish leads to the recipe`() {
        val ways =
            listOf(
                listOf("What are you doing here?"),
                listOf("Do you know anything about the King's favourite dish?"),
                listOf("Who are you?", "So What exactly are you doing here?"),
                listOf("Who are you?", "Do you know anything about Awowogei's favourite dish?"),
            )
        for (way in ways) {
            atoll(RfdAwowogei.KING_ASKED) {
                disguise(KARAMJAN)
                talk("hundred_ilm_iwazaru", at = MONKEYS, options = way)
                expectHeard("Roasted Giant Snake stuffed with sliced banana and monkey nut paste")
                expectState(SnakePit.DISH_KNOWN)
            }
        }
    }

    @Test
    fun GameTestState.`leaving the menu without asking tells nothing`() =
        atoll(RfdAwowogei.KING_ASKED) {
            disguise(KARAMJAN)
            talk(MIZARU, at = MONKEYS, options = listOf("Who are you?", "That's all for the moment."))
            expectState(RfdAwowogei.KING_ASKED)
        }

    @Test
    fun GameTestState.`the ordinary nuts and banana are kept and the right ones named`() =
        atoll(SnakePit.DISH_KNOWN) {
            disguise(KARAMJAN)
            give("mm_monkey_nuts")
            give("banana")
            useOnNpc("mm_monkey_nuts", MIZARU, at = MONKEYS)
            expectHeard("They are called Tchiki monkey nuts")
            expectVarbit("hundred_ilm_nuts", RfdAwowogei.NAMED)
            expectVarbit("hundred_ilm_banana", 0)
            talk(MIZARU, at = MONKEYS)
            expectHeard("You need a red one.")
            expectVarbit("hundred_ilm_banana", RfdAwowogei.NAMED)
            expectVarbit("hundred_ilm_red_banana_tree", RfdAwowogei.TREE_NAMED)
            expectCarrying("mm_monkey_nuts")
            expectCarrying("banana")
            talk(MIZARU, at = MONKEYS)
            expectHeard("Where's this tchiki monkey nut bush again?")
        }

    @Test
    fun GameTestState.`mizaru eats the first right ingredient and only the first`() =
        atoll(SnakePit.DISH_KNOWN) {
            disguise(KARAMJAN)
            named()
            for ((obj, flag) in listOf(RED to "hundred_ilm_banana", PASTE to "hundred_ilm_nuts")) {
                give(obj)
                // Talking with it in the pack is safe.
                talk(MIZARU, at = MONKEYS)
                expectCarrying(obj)
                useOnNpc(obj, MIZARU, at = MONKEYS)
                expectNotCarrying(obj)
                expectVarbit(flag, RfdAwowogei.EATEN)
                give(obj)
                useOnNpc(obj, MIZARU, at = MONKEYS)
                expectCarrying(obj)
                expectVarbit(flag, RfdAwowogei.EATEN)
            }
        }

    /* Tchiki monkey nuts */

    @Test
    fun GameTestState.`a ninja and a human get into the nut cave and out again, other monkeys do not`() =
        atoll(SnakePit.DISH_KNOWN) {
            standAt(RfdAwowogei.NUT_CAVE_MOUTH, teleport = true)
            vineHole()
            expectHeard("You slip climbing down the hole")
            expectNear(RfdAwowogei.NUT_CAVE, radius = 0, walkable = true)
            locOp("100_ilm_light_exit_with_rope", "Climb-up", near = CAVE_ROPE, radius = 1)
            expectNear(RfdAwowogei.NUT_CAVE_MOUTH, radius = 0, walkable = true)
            for (refused in listOf(GORILLA, ZOMBIE, KARAMJAN)) {
                hold(refused)
                vineHole()
                expectHeard("Only the stealthiest and most agile monkey")
                // Still on the hill: the hole may be clicked from its far side.
                expectNear(RfdAwowogei.NUT_CAVE_MOUTH, radius = 3)
            }
            for (ninja in listOf(NINJA, "mm_monkey_greegree_for_medium_ninja_monkey", "mm2_kruk_greegree")) {
                hold(ninja)
                vineHole()
                expectHeard("a magnificent Monkey Nut bush")
                expectNear(RfdAwowogei.NUT_CAVE, radius = 0)
                locOp("100_ilm_light_exit_with_rope", "Climb-up", near = CAVE_ROPE, radius = 1)
            }
        }

    @Test
    fun GameTestState.`the bush has nuts once they are named, one at a time`() =
        atoll(SnakePit.DISH_KNOWN) {
            standAt(RfdAwowogei.NUT_CAVE, teleport = true)
            pickNuts()
            expectHeard("There are no nuts on the bush right now.")
            expectNotCarrying(NUTS)
            setVarbit("hundred_ilm_nuts", RfdAwowogei.NAMED)
            pickNuts()
            expectCarrying(NUTS)
            pickNuts()
            expectHeard("better not take another")
            expectCarrying(NUTS)
            // Ground, the next one may be taken (spares: the snake can burn).
            give("pestle_and_mortar")
            useOnHeld("pestle_and_mortar", NUTS, expectDialogue = true)
            expectCarrying(PASTE)
            expectNotCarrying(NUTS)
            setVarbit("hundred_ilm_nuts", RfdAwowogei.EATEN)
            pickNuts()
            expectHeard("I hope Mizaru doesn't find this one!")
            expectCarrying(NUTS)
        }

    @Test
    fun GameTestState.`no nuts or red banana with a full pack`() =
        atoll(SnakePit.DISH_KNOWN) {
            named()
            hold(GORILLA)
            give("rope")
            give("knife", 27)
            pickNuts()
            expectHeard("You do not have space in your inventory")
            expectNotCarrying(NUTS)
            ropeTree(AFTER_NAMING)
            expectHeard("You do not have space in your inventory")
            expectNotCarrying(RED)
            expectVarbit("hundred_ilm_red_banana_tree", RfdAwowogei.TREE_NAMED)
        }

    /* The red banana: the tree is a multiloc, so each look it can have is clicked */

    @Test
    fun GameTestState.`only a gorilla bends the tree, and only once the red banana is named`() =
        atoll(SnakePit.DISH_KNOWN) {
            give("rope")
            ropeTree(BEFORE_NAMING)
            expectHeard("You are not monkey enough to bend that tree!")
            hold(NINJA)
            ropeTree(BEFORE_NAMING)
            expectHeard("You're just not that great an ape!")
            hold(GORILLA)
            ropeTree(BEFORE_NAMING)
            expectHeard("There are no bananas on the tree right now.")
            expectNotCarrying(RED)
            named()
            ropeTree(AFTER_NAMING)
            expectCarrying(RED)
            expectCarrying("rope")
            expectVarbit("hundred_ilm_red_banana_tree", RfdAwowogei.TREE_PICKED)
            ropeTree(AFTER_PICKING)
            expectHeard("You already have one Red Banana")
            expectCarrying(RED)
            give("knife")
            useOnHeld("knife", RED, expectDialogue = true)
            expectCarrying(SLICED)
            expectNotCarrying(RED)
            for (gorilla in listOf("mm_monkey_greegree_for_bearded_gorilla", "mm_monkey_greegree_for_ancient_monkey_skull")) {
                hold(gorilla)
                ropeTree(AFTER_PICKING)
                expectCarrying(RED)
                useOnHeld("knife", RED, expectDialogue = true)
            }
        }

    @Test
    fun GameTestState.`picking the tree by hand gives nothing in any of its looks`() =
        atoll(SnakePit.DISH_KNOWN) {
            val looks =
                listOf(
                    RfdAwowogei.TREE_UNKNOWN to BEFORE_NAMING,
                    RfdAwowogei.TREE_NAMED to AFTER_NAMING,
                    RfdAwowogei.TREE_PICKED to AFTER_PICKING,
                )
            for ((value, tree) in looks) {
                setVarbit("hundred_ilm_red_banana_tree", value)
                locOp(tree, "Pick", near = TREE, radius = 1, expectDialogue = true)
                expectHeard("you'll need to find a way to bring the bananas within reach")
                expectNotCarrying(RED)
            }
        }

    /* The snake */

    @Test
    fun GameTestState.`the snake is stuffed from any two parts, but only with all three`() {
        val pairs = listOf(CORPSE to SLICED, CORPSE to PASTE, SLICED to PASTE)
        for ((a, b) in pairs) {
            atoll(SnakePit.DISH_KNOWN) {
                give(a)
                give(b)
                useOnHeld(a, b)
                expectMessage("You need a snake corpse, a sliced red banana and some tchiki nut paste")
                expectCarrying(a)
                expectCarrying(b)
                expectNotCarrying(STUFFED)
                expectState(SnakePit.DISH_KNOWN)
                give(listOf(CORPSE, SLICED, PASTE).single { it != a && it != b })
                useOnHeld(a, b, expectDialogue = true)
                expectCarrying(STUFFED)
                for (part in listOf(CORPSE, SLICED, PASTE)) expectNotCarrying(part)
                expectState(RfdAwowogei.STUFFED)
            }
        }
    }

    @Test
    fun GameTestState.`cooking needs 70, can burn and pays 180 xp`() =
        atoll(RfdAwowogei.STUFFED) {
            standAt(ROCK_SIDE, teleport = true)
            give(CORPSE)
            cook(CORPSE)
            expectHeard("The snake isn't ready for cooking yet.")
            expectCarrying(CORPSE)
            give(STUFFED)
            setLevel("cooking", 69)
            useOnLoc(STUFFED, ROCK, near = ROCK_AT, radius = 2)
            expectMessage("You need level 70 Cooking to cook the stuffed snake.")
            expectCarrying(STUFFED)
            server("a +1 Cooking boost") { it.statMap.setCurrentLevel(stats.cooking, 70.toByte()) }
            var before = 0
            server("xp baseline at 1x") {
                it.setSkillXpOverride(stats.cooking, 1.0)
                before = it.statMap.getFineXP(stats.cooking)
            }
            // At level 70 a roll of 0.70 cooks and 0.71 burns: the Wiki's 70.7%.
            pinRandom(71)
            cook(STUFFED)
            expectHeard("You burn the stuffed snake.")
            expectCarrying(BURNT)
            expectNotCarrying(STUFFED)
            expectState(RfdAwowogei.STUFFED)
            server("no xp for a burnt snake") { assertEquals(before, it.statMap.getFineXP(stats.cooking)) }
            give(STUFFED)
            pinRandom(70)
            cook(STUFFED)
            expectHeard("You cook the stuffed snake to perfection.")
            expectCarrying(COOKED)
            expectState(RfdAwowogei.COOKED)
            server("180 xp, in tenths") { assertEquals(1800, it.statMap.getFineXP(stats.cooking) - before) }
        }

    @Test
    fun GameTestState.`eating the cooked snake asks first, the ingredients do not`() =
        atoll(RfdAwowogei.COOKED) {
            setLevel("hitpoints", 60)
            server("hurt") { it.statMap.setCurrentLevel(stats.hitpoints, 10.toByte()) }
            give(COOKED)
            heldOp(COOKED, "Eat", options = listOf("No"), expectDialogue = true)
            expectCarrying(COOKED)
            server("not healed") { check(it.hitpoints < 20) { "ate it anyway: ${it.hitpoints}" } }
            heldOp(COOKED, "Eat", options = listOf("Yes"), expectDialogue = true)
            expectNotCarrying(COOKED)
            expectMessage("It tastes like chicken.")
            server("healed 20") { check(it.hitpoints >= 30) { "hitpoints ${it.hitpoints}" } }
            val lines =
                listOf(
                    RED to "They're tastier than your average banana.",
                    SLICED to "You eat the sliced red banana. Yum.",
                    NUTS to "They taste nutty.",
                )
            for ((obj, line) in lines) {
                give(obj)
                idle(3)
                heldOp(obj, "Eat")
                expectNotCarrying(obj)
                expectMessage(line)
            }
            give(PASTE)
            heldOp(PASTE, "Eat", expectDialogue = true)
            expectNotCarrying(PASTE)
            expectHeard("It sticks to the roof of your mouth.")
        }

    /* The end */

    @Test
    fun GameTestState.`he only eats the cooked snake from a player who wears the amulet`() =
        atoll(RfdAwowogei.COOKED) {
            standAt(DINING, teleport = true)
            give(COOKED)
            useOnLoc(COOKED, "hundred_monkey_base", near = STATUE, radius = 1, expectDialogue = true)
            expectHeard("Maybe you should wear your amulet of Monkeyspeak")
            expectCarrying(COOKED)
            expectState(RfdAwowogei.COOKED)
        }

    @Test
    fun GameTestState.`once he is freed the island gives no more ingredients`() =
        atoll(RFD_AWOWOGEI.complete) {
            disguise(GORILLA)
            named()
            give("rope")
            ropeTree(AFTER_NAMING)
            expectHeard("You have already made the King's meal")
            expectNotCarrying(RED)
            pickNuts()
            expectHeard("You have already made the King's meal")
            expectNotCarrying(NUTS)
            talk(MIZARU, at = MONKEYS)
            expectHeard("Mizaru is singing.")
        }

    /** [atoll] marks Monkey Madness I done without playing it, like the admin command does. */
    @Test
    fun GameTestState.`Zooknock makes greegrees for anyone who finished Monkey Madness I`() =
        atoll(RfdAwowogei.INSPECTED) {
            standAt(ZOOKNOCK, teleport = true)
            give("mm_monkey_talisman")
            give("mm_normal_monkey_bones")
            useOnNpc("mm_monkey_talisman", "mm_zooknock")
            useOnNpc("mm_normal_monkey_bones", "mm_zooknock")
            expectNotCarrying("mm_monkey_talisman")
            expectNotCarrying("mm_normal_monkey_bones")
            expectCarrying(KARAMJAN)
        }

    private fun GameTestState.atoll(state: Int, steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                RFD_AWOWOGEI,
                RfdAwowogei::class,
                HotRocks::class,
                RecipeForDisaster::class,
                MonkeyMadnessI::class,
                Eating::class,
            ) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                completeOtherQuest(MONKEY_MADNESS_I)
                forceState(state)
                steps()
            }
        )

    /** [atoll] with Monkey Madness I at [mm1], his statue inspected. */
    private fun GameTestState.audience(mm1: Int, steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(RFD_AWOWOGEI, RfdAwowogei::class, RecipeForDisaster::class, MonkeyMadnessI::class) {
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                setOtherQuestState(MONKEY_MADNESS_I, mm1)
                forceState(RfdAwowogei.INSPECTED)
                steps()
            }
        )

    private fun PlaythroughBuilder.throne(answers: Boolean = true) {
        standAt(THRONE_ROOM, teleport = true)
        locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = answers)
    }

    private fun PlaythroughBuilder.disguise(greegree: String) {
        give(AMULET)
        wear(AMULET)
        hold(greegree)
    }

    private fun PlaythroughBuilder.hold(greegree: String) {
        give(greegree)
        heldOp(greegree, "Hold")
    }

    /** Both right ingredients have been named. */
    private fun PlaythroughBuilder.named() {
        setVarbit("hundred_ilm_nuts", RfdAwowogei.NAMED)
        setVarbit("hundred_ilm_banana", RfdAwowogei.NAMED)
        setVarbit("hundred_ilm_red_banana_tree", RfdAwowogei.TREE_NAMED)
    }

    private fun PlaythroughBuilder.vineHole() =
        locOp("100_ilm_vine_hole", "Enter", near = VINE_HOLE, radius = 1, expectDialogue = true)

    private fun PlaythroughBuilder.pickNuts() =
        locOp("100_ilm_monkey_nut_bush_01", "Pick", near = BUSH, radius = 1, expectDialogue = true)

    private fun PlaythroughBuilder.ropeTree(look: String) = useOnLoc("rope", look, near = TREE, radius = 1)

    private fun PlaythroughBuilder.cook(snake: String) =
        useOnLoc(snake, ROCK, near = ROCK_AT, radius = 2, expectDialogue = true)

    private companion object {
        /** A tile beside him (MonkeyMadnessIPlaythroughTest's). */
        val ZOOKNOCK = CoordGrid(0, 43, 142, 53, 57)
        const val GUARD = "mm_elder_guard_1"
        const val MIZARU = "hundred_ilm_mizaru"
        const val AMULET = "mm_amulet_of_monkey_speak"
        const val KARAMJAN = "mm_monkey_greegree_for_normal_monkey"
        const val NINJA = "mm_monkey_greegree_for_small_ninja_monkey"
        const val GORILLA = "mm_monkey_greegree_for_normal_gorilla"
        const val ZOMBIE = "mm_monkey_greegree_for_small_zombie_monkey"
        const val RED = "hundred_ilm_red_banana"
        const val SLICED = "hundred_ilm_sliced_red_banana"
        const val NUTS = "hundred_ilm_tchiki_monkey_nuts"
        const val PASTE = "hundred_ilm_tchiki_monkey_nut_paste"
        const val CORPSE = "hundred_ilm_snake_corpse"
        const val STUFFED = "hundred_ilm_correctly_stuffed_snake"
        const val COOKED = "hundred_ilm_cooked_stuffed_snake"
        const val BURNT = "100_ilm_snake_burnt"
        const val ROCK = "100_ilm_long_hot_rock_empty"
        const val BEFORE_NAMING = "100_ilm_banana_tree_super_before"
        const val AFTER_NAMING = "100_ilm_banana_tree_before"
        const val AFTER_PICKING = "100_ilm_banana_tree_after"

        val DINING = CoordGrid(1863, 5320, 0)
        val STATUE = CoordGrid(1865, 5319, 0)
        val GUARD_AT = coords("0_43_43_50_7")
        val THRONE_ROOM = CoordGrid(2802, 2763, 0)
        val MONKEYS = CoordGrid(2788, 2795, 0)
        val VINE_HOLE = CoordGrid(2758, 2729, 0)
        val CAVE_ROPE = CoordGrid(3025, 5457, 0)
        val BUSH = CoordGrid(3020, 5457, 0)
        val TREE = CoordGrid(2696, 2785, 0)
        val ROCK_AT = CoordGrid(3056, 5484, 0)
        val ROCK_SIDE = CoordGrid(3058, 5485, 0)
    }
}
