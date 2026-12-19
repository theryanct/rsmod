package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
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
    private data class Click(val loc: String, val op: String, val lands: CoordGrid) : Leg

    private data class Way(val name: String, val from: CoordGrid, val legs: List<Leg>, val goblins: Int = RfdGoblins.GOB_INSPECTED)

    @Test
    fun GameTestState.`every place of recipe for disaster can be reached on foot`() {
        val strict = PlaythroughMode.strict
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
                for (quest in BuiltQuests.all) if (quest.name in DONE) player.setQuestState(quest, quest.complete)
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
                                is Click -> session.handle("loc ${leg.loc} \"${leg.op}\"")
                            }.lines().first()
                        if (leg is Click) repeat(SETTLE) { advance() }
                        val at = player.coords
                        val ok =
                            when (leg) {
                                is Walk -> at == leg.to
                                is Click -> at.level == leg.lands.level && at.chebyshevDistance(leg.lands) <= 2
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
            PlaythroughMode.strict = strict
        }
        check(wrong.isEmpty()) { "${wrong.size} of ${WAYS.size} ways wrong:\n" + wrong.joinToString("\n") }
    }

    private fun show(c: CoordGrid): String = "${c.x},${c.z},${c.level}"

    private companion object {
        const val SETTLE = 4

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
                        Walk(at(1863, 5320)),
                        Walk(at(1863, 5322)),
                        Walk(at(1863, 5327)),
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
                        Walk(at(1863, 5322)),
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
                Way("vanilla plant from Brimhaven and back", at(2760, 3178), listOf(Walk(at(2815, 2895)), Walk(at(2760, 3178)))),
                Way("chicken shrine from Zanaris's bank and back", at(2383, 4458), listOf(Walk(at(2453, 4475)), Walk(at(2383, 4458)))),
                Way("Skrach's beach from Brimhaven and back", at(2760, 3178), listOf(Walk(at(2760, 3084)), Walk(at(2760, 3178)))),
                Way("the Jubbly hunt from Yanille and back", at(2606, 3093), listOf(Walk(at(2648, 2968)), Walk(at(2606, 3093)))),
                Way("the nut cave from the dock and back", DOCK, listOf(Walk(at(2758, 2731)), Walk(DOCK))),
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
