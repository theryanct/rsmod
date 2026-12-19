package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.map.CoordGrid

/**
 * Every place the Recipe for Disaster playthroughs put the player by teleport, reached as a player
 * would: on foot from a known place, through the real doors, ladders and gates, with every script
 * loaded as on the live server. Each way also leads back where the quest needs it to.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdWaysTest {
    private sealed interface Leg

    private data class Walk(val to: CoordGrid) : Leg

    /** Clicks [loc]; the player must then stand within 2 tiles of [lands]. */
    private data class Click(val loc: String, val op: String, val lands: CoordGrid, val pick: String = "") : Leg

    /** Uses [npc]'s [op]; the player must then stand within 2 tiles of [lands]. */
    private data class Person(val npc: String, val op: String, val lands: CoordGrid) : Leg

    private data class Wear(val obj: String) : Leg

    /** Uses [loc] where it can be reached; the click itself must work. */
    private data class Reach(val loc: String, val op: String) : Leg

    /** Cuts through the Kharazi Jungle's border, with an axe and machete, until south (or north) of [z]. */
    private data class Cut(val z: Int, val south: Boolean) : Leg

    private data class Way(val name: String, val from: CoordGrid, val legs: List<Leg>, val goblins: Int = RfdGoblins.GOB_INSPECTED)

    @Test
    fun GameTestState.`every place of recipe for disaster can be reached on foot`() {
        PlaythroughMode.reset()
        val wrong = ArrayList<String>()
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val map = checkNotNull(realCollision) { "no real collision" }
                val session = BotSession(this, deps, real, map, File("."))
                for (stat in listOf(stats.hitpoints, stats.agility, stats.woodcutting, stats.mining, stats.fishing, stats.cooking)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                repeat(16) { advance() }
                for (quest in BuiltQuests.all) {
                    if (quest.name !in DONE) continue
                    player.setQuestState(quest, quest.complete)
                    player.applyCompletionVars(quest)
                }
                player.setQuestState(BuiltQuests.all.first { it.name == "Legends' Quest" }, 1)
                player.setQuestState(RecipeForDisaster.RFD_INTRO, RecipeForDisaster.FROZEN)
                repeat(4) { advance() }
                for (way in WAYS) {
                    session.handle("close")
                    player.setCurrentLevel(stats.hitpoints, 99)
                    player.setQuestState(RfdGoblins.RFD_GOBLINS, way.goblins)
                    session.handle("tele ${way.from.x} ${way.from.z} ${way.from.level}")
                    for ((i, leg) in way.legs.withIndex()) {
                        val start = player.coords
                        val said =
                            when (leg) {
                                is Walk -> session.handle("walk ${leg.to.x} ${leg.to.z} ${leg.to.level}")
                                is Click -> session.handle("loc ${leg.loc} \"${leg.op}\"" + if (leg.pick.isEmpty()) "" else " \"${leg.pick}\"")
                                is Person -> session.handle("npc ${leg.npc} ${leg.op}")
                                is Wear -> session.handle("give ${leg.obj}") + "; " + session.handle("wear ${leg.obj}")
                                is Reach -> session.handle("loc ${leg.loc} \"${leg.op}\"")
                                is Cut -> cut(session, leg) { player.coords.z }
                            }.lines().first()
                        if (leg is Click || leg is Person) repeat(SETTLE) { advance() }
                        if (leg is Reach) session.handle("close")
                        val at = player.coords
                        val ok =
                            when (leg) {
                                is Walk -> at == leg.to
                                is Click -> at.level == leg.lands.level && at.chebyshevDistance(leg.lands) <= 2
                                is Person -> at.level == leg.lands.level && at.chebyshevDistance(leg.lands) <= 2
                                is Wear -> "FAIL" !in said
                                is Reach -> said.startsWith("ok")
                                is Cut -> if (leg.south) at.z < leg.z else at.z > leg.z
                            }
                        println("RFD-WAY ${if (ok) "ok" else "WRONG"} ${way.name} leg ${i + 1}: $leg from ${show(start)} to ${show(at)} | ${said.take(400)}")
                        if (!ok) {
                            wrong += "${way.name} leg ${i + 1}: $leg from ${show(start)}, at ${show(at)}: ${said.take(400)}"
                            break
                        }
                    }
                }
            }
        } finally {
            PlaythroughMode.reset() // Also the shared counters: StrictWalkCorsairDeckTest reads them.
        }
        check(wrong.isEmpty()) { "${wrong.size} of ${WAYS.size} ways wrong:\n" + wrong.joinToString("\n") }
    }

    private fun show(c: CoordGrid): String = "${c.x},${c.z},${c.level}"

    /** Clicks the nearest border tree or bush of each kind until the player is through. */
    private fun cut(session: BotSession, leg: Cut, z: () -> Int): String {
        session.handle("give rune_axe")
        session.handle("give machette")
        val said = ArrayList<String>()
        repeat(MAX_CUTS) {
            for (name in BORDER) {
                if (if (leg.south) z() < leg.z else z() > leg.z) return "ok through: $said"
                val before = z()
                val why = session.handle("loc $name Chop-down").lines().first()
                said += "$name z $before -> ${z()} ${why.take(120)}"
            }
        }
        return "STOPPED $said"
    }

    private companion object {
        const val SETTLE = 4
        const val MAX_CUTS = 3
        val BORDER = listOf("kharazi_jungle_plant1", "kharazi_jungle_plant2", "kharazi_jungle_tree1", "kharazi_jungle_tree2")

        /** What a player has finished for all parts (RfdPrerequisites), where it opens a way. */
        val DONE =
            setOf(
                "Cook's Assistant",
                "Fishing Contest",
                "Goblin Diplomacy",
                "Big Chompy Bird Hunting",
                "Lost City",
                "Shilo Village",
                "Jungle Potion",
                "Monkey Madness I",
                "The Grand Tree",
                "Tree Gnome Village",
            )

        private fun at(x: Int, z: Int, level: Int = 0) = CoordGrid(x, z, level)

        val KITCHEN = at(3209, 3214)
        val LUMBRIDGE = at(3222, 3218)
        val DOCK = at(2801, 2706)

        val WAYS =
            listOf(
                Way(
                    "dining hall by the kitchen door, to every statue, and back",
                    KITCHEN,
                    listOf(
                        Click("hundred_lumbridge_door", "Open", RecipeForDisaster.FROM_KITCHEN),
                        Reach("hundred_monkey_base", "Inspect"),
                        Reach("hundred_dwarf_ambassador_base", "Inspect"),
                        Reach("hundred_varze_base", "Inspect"),
                        Reach("hundred_dave_base", "Inspect"),
                        Reach("hundred_pirate_base", "Inspect"),
                        Reach("hundred_guide_base", "Inspect"),
                        Reach("hundred_ogre_base", "Inspect"),
                        Click("hundred_portal_door1", "Pass-through", RecipeForDisaster.KITCHEN_SIDE),
                        Walk(KITCHEN),
                        Walk(LUMBRIDGE),
                    ),
                ),
                Way(
                    "dining hall by the double doors and back",
                    LUMBRIDGE,
                    listOf(
                        Walk(RecipeForDisaster.HALL_SIDE),
                        Click("hundred_lumbridge_doubledoorl", "Open", RecipeForDisaster.FROM_HALL),
                        Click("hundred_portal_door3", "Pass-through", RecipeForDisaster.HALL_SIDE),
                        Walk(LUMBRIDGE),
                    ),
                ),
                Way(
                    "Evil Dave's cellar from Edgeville and back",
                    at(3093, 3490),
                    listOf(
                        Walk(at(3079, 3493)),
                        Click("100_dave_celler_trapdoor_closed", "Open", at(3078, 3493)),
                        Click("100_dave_celler_trapdoor_open", "Go-down", at(3077, 9893)),
                        Walk(at(3078, 9890)),
                        Click("100_dave_celler_stairs", "Climb", at(3078, 3493)),
                        Walk(at(3093, 3490)),
                    ),
                ),
                Way(
                    "goblin kitchen from the village and back",
                    at(2956, 3498),
                    listOf(
                        Walk(at(2960, 3506)),
                        Click("100_goblin_ladder_down", "Climb-down", at(2981, 9915)),
                        Walk(at(2981, 9908)),
                        Click("100_goblin_ladder_up", "Climb-up", at(2960, 3506)),
                        Walk(at(2956, 3498)),
                    ),
                ),
                Way(
                    "burnt goblin kitchen from the village and back",
                    at(2956, 3498),
                    listOf(
                        Walk(at(2960, 3506)),
                        Click("100_goblin_ladder_down", "Climb-down", at(2981, 9875)),
                        Walk(at(2981, 9870)),
                        Click("100_goblin_ladder_up_charred", "Climb-up", at(2960, 3506)),
                        Walk(at(2956, 3498)),
                    ),
                    goblins = RfdGoblins.GOB_EXPLODED,
                ),
                Way("Rising Sun from Falador", at(2964, 3379), listOf(Walk(at(2956, 3370)), Walk(at(2964, 3379)))),
                Way("Rohak from Taverley and back", at(2896, 3440), listOf(Walk(at(2865, 9875)), Walk(at(2896, 3440)))),
                Way("Murphy from Ardougne and back", at(2662, 3305), listOf(Walk(at(2667, 3162)), Walk(at(2662, 3305)))),
                Way(
                    "vanilla plant from Brimhaven and back",
                    at(2760, 3178),
                    listOf(Walk(at(2850, 2941)), Cut(2934, south = true), Walk(at(2815, 2895)), Cut(2938, south = false), Walk(at(2760, 3178))),
                ),
                Way("out of the Evil Chicken's lair", at(2459, 4357), listOf(Click("100_portal_chicken", "Use", at(2453, 4475)))),
                Way("up from the temple dungeon", at(2807, 9201), listOf(Click("mm_climbing_rope_bottom_temple", "Climb", at(2806, 2785)))),
                Way(
                    "into Zanaris by the shed, and to the chicken shrine",
                    LUMBRIDGE,
                    listOf(
                        Wear("dramen_staff"),
                        Walk(at(3204, 3169)),
                        Click("zanarisdoor", "Open", at(2452, 4473)),
                        Walk(at(2453, 4475)),
                    ),
                ),
                Way(
                    "to Ape Atoll with Daero, Waydar and Lumdo, the snake pit, and home",
                    at(2461, 3382),
                    listOf(
                        Walk(at(2483, 3487, 1)),
                        Person("mm_daero", "Travel", at(2392, 9888)),
                        Person("mm_waydar", "Travel", at(2893, 2725)),
                        Person("mm_lumdo", "Travel", DOCK),
                        Person("mm_lumdo", "Travel", at(2893, 2725)),
                        Click("100_ilm_snakepit_entrance", "Enter", at(3023, 5487), pick = "Yes, I'm as hard as nails."),
                        Click("100_ilm_light_streaming_with_rope", "Climb", at(2921, 2720)),
                        Person("mm_waydar", "Travel", at(2393, 3465)),
                        Walk(at(2461, 3382)),
                    ),
                ),
                Way("chicken shrine from Zanaris's bank and back", at(2383, 4458), listOf(Walk(at(2453, 4475)), Walk(at(2383, 4458)))),
                Way("Skrach's beach from Brimhaven and back", at(2760, 3178), listOf(Walk(at(2760, 3084)), Walk(at(2760, 3178)))),
                Way("the Jubbly hunt from Yanille and back", at(2606, 3093), listOf(Walk(at(2648, 2968)), Walk(at(2606, 3093)))),
                Way(
                    "the red banana tree and the temple trapdoor from the dock, and back",
                    DOCK,
                    listOf(
                        Walk(at(2720, 2765)),
                        Click("mm_bamboo_largedoor", "Open", at(2720, 2767)),
                        Walk(at(2700, 2784)),
                        Walk(at(2806, 2785)),
                        Walk(at(2720, 2767)),
                        Click("mm_bamboo_largedoor_left", "Open", at(2720, 2765)),
                        Walk(DOCK),
                    ),
                ),
            )
    }
}
