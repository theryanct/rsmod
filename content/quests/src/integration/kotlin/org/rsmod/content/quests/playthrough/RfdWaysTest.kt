package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Every place the Recipe for Disaster playthroughs put the player by teleport, reached as a player
 * would: on foot from a known place, through the real doors, ladders, gates and boats, with every script
 * loaded as on the live server and no teleport handed out on the way (fares are). Each way also leads back
 * where the quest needs it to. The hot coals are RfdRealFightsTest's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdWaysTest {
    private sealed interface Leg

    /** [slack]: someone may stand on the tile itself; the next leg shows the place is reached. */
    private data class Walk(val to: CoordGrid, val slack: Int = 0) : Leg

    /** Clicks [loc]; the player must then stand within 2 tiles of [lands]. */
    private data class Click(val loc: String, val op: String, val lands: CoordGrid, val pick: String = "") : Leg

    /** Uses [npc]'s [op]; the player must then stand within 2 tiles of [lands]. */
    private data class Person(val npc: String, val op: String, val lands: CoordGrid) : Leg

    private data class Wear(val obj: String) : Leg

    /** Uses [loc] where it can be reached; the click itself must work. */
    private data class Reach(val loc: String, val op: String) : Leg

    /** Cuts through the Kharazi Jungle's border, with an axe and machete, to where [to] can be walked to. */
    private data class Cut(val to: CoordGrid) : Leg

    private data class Way(val name: String, val from: CoordGrid, val legs: List<Leg>, val goblins: Int = RfdGoblins.GOB_INSPECTED)

    @Test
    fun GameTestState.`every place of recipe for disaster can be reached on foot`() {
        PlaythroughMode.reset()
        PlaythroughMode.walkTeleports = false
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
                                // A fresh runner takes the person nearest the player, not the last one used.
                                is Person -> session.handle("quest \"Monkey Madness I\"").let { session.handle("npc ${leg.npc} ${leg.op}") }
                                is Wear -> session.handle("give ${leg.obj}") + "; " + session.handle("wear ${leg.obj}")
                                is Reach -> session.handle("loc ${leg.loc} \"${leg.op}\"")
                                is Cut -> cut(session, wayThrough(map, real, player.coords, leg.to))
                            }.lines().first()
                        if (leg is Click || leg is Person) repeat(SETTLE) { advance() }
                        if (leg is Reach) session.handle("close")
                        val at = player.coords
                        val ok =
                            when (leg) {
                                is Walk -> at.level == leg.to.level && at.chebyshevDistance(leg.to) <= leg.slack
                                is Click -> at.level == leg.lands.level && at.chebyshevDistance(leg.lands) <= 2
                                is Person -> at.level == leg.lands.level && at.chebyshevDistance(leg.lands) <= 2
                                is Wear -> "FAIL" !in said
                                is Reach -> said.startsWith("ok") || said.startsWith("MENU open")
                                is Cut -> said.startsWith("ok")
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

    /** A border tree or bush ([size] tiles square) and where cutting it from [stand] puts the player. */
    private data class Hedge(val name: String, val at: CoordGrid, val size: Int, val stand: CoordGrid, val lands: CoordGrid)

    /** Walks to each bush of the [plan], cuts it with real clicks, and checks where the player lands. */
    private fun GameTestScope.cut(session: BotSession, plan: List<Hedge>?): String {
        if (plan == null) return "STOPPED no way through the border on the map"
        session.handle("give rune_axe")
        session.handle("give machette")
        for (hedge in plan) {
            val stand = hedge.stand
            if (player.coords != stand) session.handle("walk ${stand.x} ${stand.z} ${stand.level}")
            if (player.coords != stand) return "STOPPED at ${show(player.coords)}, not beside $hedge"
            val why = session.handle("locat ${hedge.name} Chop-down ${hedge.at.x} ${hedge.at.z}").lines().first()
            repeat(CUT_TICKS) { advance() }
            if (player.coords != hedge.lands) return "STOPPED at ${show(player.coords)} after $hedge: $why"
        }
        return "ok cut ${plan.map { "${it.name} ${show(it.at)} from ${show(it.stand)} to ${show(it.lands)}" }}"
    }

    /** The fewest steps from [from] to [to] over the real map, cutting border trees and bushes on the way. */
    private fun GameTestScope.wayThrough(map: CollisionFlagMap, real: LocRegistry, from: CoordGrid, to: CoordGrid): List<Hedge>? {
        val hedges = ArrayList<Triple<String, CoordGrid, Int>>()
        for (x in JUNGLE_X step 8) for (z in JUNGLE_Z step 8) {
            for (loc in real.findAll(ZoneKey.from(CoordGrid(x, z, 0)))) {
                val type = locTypes[loc]
                val name = type.internalName ?: continue
                if (name in BORDER) hedges += Triple(name, loc.coords, type.width)
            }
        }
        val beside = HashMap<CoordGrid, MutableList<Hedge>>()
        for ((name, at, size) in hedges) {
            for (dx in -1..size) for (dz in -1..size) {
                val stand = at.translate(dx, dz)
                if (!map.isZoneAllocated(stand.x, stand.z, stand.level)) continue
                val reached =
                    ReachStrategy.reached(
                        flags = map,
                        level = stand.level,
                        srcX = stand.x,
                        srcZ = stand.z,
                        destX = at.x,
                        destZ = at.z,
                        destWidth = size,
                        destLength = size,
                        srcSize = 1,
                        locShape = LocShape.CentrepieceStraight.id,
                    )
                if (!reached) continue
                // JungleCutting.farSide: past the far edge along z.
                val fromSouth = stand.z < (at.z + at.z + size) / 2.0
                val lands = CoordGrid(stand.x.coerceIn(at.x, at.x + size - 1), if (fromSouth) at.z + size else at.z - 1, 0)
                beside.getOrPut(stand) { ArrayList() } += Hedge(name, at, size, stand, lands)
            }
        }
        val steps = StepValidator(map)
        val cameFrom = hashMapOf<CoordGrid, Pair<CoordGrid, Hedge?>?>(from to null)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && to !in cameFrom) {
            val at = queue.removeFirst()
            for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val next = at.translate(dx, dz)
                if (next in cameFrom || next.x !in JUNGLE_X || next.z !in JUNGLE_Z) continue
                if (!map.isZoneAllocated(next.x, next.z, next.level) || !steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                cameFrom[next] = at to null
                queue += next
            }
            for (hedge in beside[at].orEmpty()) {
                if (hedge.lands in cameFrom) continue
                cameFrom[hedge.lands] = at to hedge
                queue += hedge.lands
            }
        }
        if (to !in cameFrom) {
            println("RFD-HEDGE no way ${show(from)} -> ${show(to)}: ${hedges.size} trees and bushes, seen ${cameFrom.size} tiles, z ${cameFrom.keys.minOf { it.z }}..${cameFrom.keys.maxOf { it.z }}")
            return null
        }
        val plan = ArrayList<Hedge>()
        var at = to
        while (true) {
            val (before, hedge) = cameFrom[at] ?: break
            if (hedge != null) plan += hedge
            at = before
        }
        return plan.reversed()
    }

    private companion object {
        const val SETTLE = 4
        const val CUT_TICKS = 12

        /** The Kharazi Jungle and the land north of its border. */
        val JUNGLE_X = 2744..2991
        val JUNGLE_Z = 2872..2967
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
                        // Nobody can stand on a statue's seat: the walk ends beside it.
                        Walk(at(1863, 5320), slack = 1),
                        Walk(at(1863, 5322), slack = 1),
                        Walk(at(1863, 5327), slack = 1),
                        Reach("hundred_monkey_base", "Inspect"),
                        Reach("hundred_dwarf_ambassador_base", "Inspect"),
                        Reach("hundred_varze_base", "Inspect"),
                        Reach("hundred_dave_base", "Inspect"),
                        Reach("hundred_pirate_base", "Inspect"),
                        Reach("hundred_guide_base", "Inspect"),
                        Reach("hundred_ogre_base", "Inspect"),
                        Click("hundred_portal_door1", "Pass-through", RecipeForDisaster.KITCHEN_SIDE),
                        Walk(KITCHEN, slack = 1),
                        Walk(LUMBRIDGE),
                    ),
                ),
                Way(
                    "dining hall by the double doors and back",
                    LUMBRIDGE,
                    listOf(
                        Walk(RecipeForDisaster.HALL_SIDE),
                        Click("hundred_lumbridge_doubledoorl", "Open", RecipeForDisaster.FROM_HALL),
                        Walk(at(1866, 5323)),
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
                Way(
                    "from Traiborn in the Wizards' Tower to the castle kitchen and back",
                    at(3112, 3157, 1),
                    listOf(Walk(KITCHEN, slack = 1), Walk(at(3112, 3157, 1), slack = 2)),
                ),
                Way("Rising Sun from Falador", at(2964, 3379), listOf(Walk(at(2956, 3370)), Walk(at(2964, 3379)))),
                Way("Rohak from Taverley and back", at(2896, 3440), listOf(Walk(at(2865, 9875)), Walk(at(2896, 3440)))),
                Way("Murphy from Ardougne and back", at(2662, 3305), listOf(Walk(at(2667, 3162)), Walk(at(2662, 3305)))),
                Way(
                    "vanilla plant from Brimhaven and back",
                    at(2760, 3178),
                    listOf(Walk(at(2850, 2941)), Cut(at(2815, 2895)), Walk(at(2815, 2895)), Cut(at(2850, 2941)), Walk(at(2850, 2941)), Walk(at(2760, 3178))),
                ),
                Way("out of the Evil Chicken's lair", at(2459, 4357), listOf(Click("100_portal_chicken", "Use", at(2453, 4475)))),
                Way("up from the temple dungeon", at(2807, 9201), listOf(Click("mm_climbing_rope_bottom_temple", "Climb", at(2806, 2785)))),
                Way(
                    "into Zanaris by the shed, and to the chicken shrine",
                    LUMBRIDGE,
                    listOf(
                        Wear("dramen_staff"),
                        Walk(at(3204, 3169), slack = 2),
                        Click("zanarisdoor", "Open", at(2452, 4473)),
                        Walk(at(2453, 4475)),
                    ),
                ),
                Way(
                    "to Daero on foot from the Gnome Stronghold's gate",
                    at(2461, 3382),
                    listOf(
                        Click("gnome_areagate", "Open", at(2461, 3385)),
                        Walk(at(2465, 3491), slack = 1),
                        Click("treedoorl", "Open", at(2465, 3493)),
                        Click("grandtree_ladderbottom", "Climb-up", at(2466, 3494, 1)),
                        Walk(at(2483, 3487, 1), slack = 1),
                        Person("mm_daero", "Travel", at(2392, 9888)),
                    ),
                ),
                Way(
                    "from the Grand Tree's glider to Ape Atoll with Daero, Waydar and Lumdo, the snake pit, and home",
                    at(2465, 3501, 3),
                    listOf(
                        Click("grandtree_laddertop", "Climb-down", at(2466, 3494, 2)),
                        Click("grandtree_laddermiddle_top", "Climb-down", at(2466, 3494, 1)),
                        Walk(at(2483, 3487, 1), slack = 1),
                        Person("mm_daero", "Travel", at(2392, 9888)),
                        Person("mm_waydar", "Travel", at(2893, 2725)),
                        Person("mm_lumdo", "Travel", DOCK),
                        Person("mm_lumdo", "Travel", at(2893, 2725)),
                        Walk(at(2921, 2720), slack = 1),
                        Click("100_ilm_snakepit_entrance", "Enter", at(3023, 5487), pick = "Yes, I'm as hard as nails."),
                        Click("100_ilm_light_streaming_with_rope", "Climb", at(2921, 2720)),
                        Walk(at(2893, 2725), slack = 1),
                        Person("mm_waydar", "Travel", at(2393, 3465)),
                        Walk(at(2461, 3444), slack = 2),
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
