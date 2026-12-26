@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Galvek's battle deck (Dragon Slayer II) on the real map, before his spec: the ship in square 25_89, level 2, inside the
 * Wiki's fight box (Tsunami page: x 1625-1637, z 5703-5741). From the landing beside the deck's entry (1635,5710) the
 * walkable deck stays in that box; his four places (Wiki "Galvek": the bow, the west side, the east side, the middle)
 * are loaded, take him and keep him; beside the deck each has deck tiles next to him and deck tiles in his sight; in the
 * middle his 7x7 is deck and nobody is shut in by him. Prints GALVEK-ARENA lines (coordinates only) for the spec.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class GalvekArenaTest {
    @BeforeEach
    fun watch() {
        check(ScriptErrors.install()) { "script errors can't be noticed" }
    }

    /** Any script error in a test of his deck makes it red (GalvekFightTest's rule). */
    @AfterEach
    fun reset() {
        val errors = ScriptErrors.take()
        PlaythroughMode.reset()
        check(errors.isEmpty()) { "script errors in the test: $errors" }
    }

    /** The deck walkable from the landing: inside the Wiki's box; where it runs out (a player leaving the deck). */
    @Test
    fun GameTestState.`his deck is walkable from the landing and stays in the wiki's fight box`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val deck = fill(flags, LANDING, blocked = emptySet())
        val xs = deck.map { it.x }
        val zs = deck.map { it.z }
        println("GALVEK-ARENA deck ${deck.size} tiles from $LANDING, x ${xs.min()}..${xs.max()}, z ${zs.min()}..${zs.max()}")
        val outside = deck.filterNot(::inBox)
        println("GALVEK-ARENA leaving the deck: ${outside.size} walkable tiles outside the box, e.g. ${outside.take(10)}")
        val edge = deck.filter { c -> CARDINALS.any { (dx, dz) -> c.translate(dx, dz) !in deck } }
        println("GALVEK-ARENA deck edge ${edge.size} tiles: ${edge.sortedWith(compareBy({ it.z }, { it.x }))}")
        assertTrue(deck.size in MIN_DECK until MAX_FILL) { "${deck.size} deck tiles from the landing" }
        assertTrue(outside.isEmpty()) { "the deck runs out of the Wiki's box: ${outside.take(10)}" }
    }

    /** His four places: loaded, deck tiles next to him and in his sight (beside the deck); the middle 7x7 on deck. */
    @Test
    fun GameTestState.`each of his places is loaded with deck beside him and in his sight`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val lines = RayCastValidator(flags)
        val deck = fill(flags, LANDING, blocked = emptySet())
        val problems = ArrayList<String>()
        for ((name, at) in PLACES) {
            val body = footprint(at)
            val unloaded = body.filterNot { flags.isZoneAllocated(it.x, it.z, it.level) }
            val beside = deck.filter { c -> c !in body && body.any { b -> b.chebyshevDistance(c) == 1 && (b.x == c.x || b.z == c.z) } }
            val seen = deck.filter { c -> c !in body && !bossHiddenFrom(lines, at, SIZE, c) }
            // A melee op's reach, as the engine judges it for an entity (RouteFactory: locShape -2, the rectangle
            // without its own tiles): the deck tile beside him, no wall between (the rail).
            val reach = beside.filter { c -> ReachStrategy.reached(flags, LEVEL, c.x, c.z, at.x, at.z, SIZE, SIZE, srcSize = 1, locShape = ENTITY_SHAPE) }
            val onDeck = body.count { it in deck }
            println("GALVEK-ARENA $name at $at: unloaded ${unloaded.size}, on deck $onDeck of ${body.size}, beside ${beside.size}, melee reach ${reach.size} ${reach.sortedWith(compareBy({ it.z }, { it.x }))}, sight ${seen.size} of ${deck.size}")
            // Beside the deck he is partly over the sea, where the level has no map (an unallocated zone reads as every
            // flag set: nothing walks or sees through it). A nomove npc is placed there all the same, and a player's way to
            // him (the route to a tile beside him, the line to his nearest tile) runs over the deck: what counts is that
            // deck tiles are next to him and see him, and that his edge touches the loaded map.
            if (unloaded.size == body.size) problems += "$name: none of his tiles on the loaded map"
            if (beside.isEmpty()) problems += "$name: no deck tile next to him"
            if (reach.isEmpty()) problems += "$name: no deck tile reaches him in melee"
            if (seen.isEmpty()) problems += "$name: no deck tile in his sight"
            if (name == "middle") {
                if (onDeck != body.size) problems += "middle: ${body.size - onDeck} of his tiles off the deck"
                val around = fill(flags, LANDING.takeIf { it !in body } ?: OTHER_LANDING, blocked = body.toSet())
                val shutIn = deck.filter { it !in body && it !in around }
                println("GALVEK-ARENA middle: free around him ${beside.size}; walkable with him there ${around.size}; shut in ${shutIn.size} ${shutIn.take(20)}")
                if (shutIn.isNotEmpty()) problems += "middle: ${shutIn.size} deck tiles shut in by him"
            } else if (onDeck > 0) {
                problems += "$name: $onDeck of his tiles on the deck (he stands beside it)"
            }
        }
        assertTrue(problems.isEmpty()) { problems.joinToString("; ") }
    }

    /** Spawned at each place in the world with every script, he is placed there and still there ten ticks on. */
    @Test
    fun GameTestState.`strict - he can be placed at each of his places and stays there`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(LANDING, teleport = true)
                server("Galvek placed at each of his places") { _ ->
                    val scope = checkNotNull(world)
                    val type = scope.npcTypes.values.first { it.internalName == GALVEK }
                    val wrong = ArrayList<String>()
                    for ((name, at) in PLACES) {
                        val npc = scope.spawnNpc(at, type)
                        val placed = npc.coords
                        scope.advance(ticks = STAY_TICKS)
                        println("GALVEK-ARENA placed $name: asked $at, placed $placed, after $STAY_TICKS ticks ${npc.coords}")
                        if (placed != at) wrong += "$name placed at $placed, not $at"
                        scope.npcRepo.del(npc, Int.MAX_VALUE)
                        scope.advance(ticks = 1)
                    }
                    check(wrong.isEmpty()) { wrong.joinToString("; ") }
                }
            }
        ) {
            world = this
        }
    }

    /** The tiles walkable from [from] (cardinal steps, the engine's step rules), [blocked] taken as walls. */
    private fun fill(flags: CollisionFlagMap, from: CoordGrid, blocked: Set<CoordGrid>): Set<CoordGrid> {
        val steps = StepValidator(flags)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && seen.size < MAX_FILL) {
            val at = queue.removeFirst()
            for ((dx, dz) in CARDINALS) {
                val next = at.translate(dx, dz)
                if (next in seen || next in blocked || next.chebyshevDistance(from) > FILL_RADIUS) continue
                if (!flags.isZoneAllocated(next.x, next.z, next.level) || !steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                seen += next
                queue += next
            }
        }
        return seen
    }

    private fun footprint(at: CoordGrid): List<CoordGrid> = (0 until SIZE).flatMap { dx -> (0 until SIZE).map { dz -> at.translate(dx, dz) } }

    private fun inBox(c: CoordGrid): Boolean = c.level == LEVEL && c.x in BOX_X && c.z in BOX_Z

    private companion object {
        const val GALVEK = "galvek_fire"
        /** Wiki "Galvek": size 7. Places are his south-west tiles. */
        const val SIZE = 7
        const val LEVEL = 2
        /** Beside ds2_battle_entry (1635,5710, level 2), on the deck. */
        val LANDING = CoordGrid(1635, 5711, LEVEL)
        /** A second deck tile, for the middle's fill if [LANDING] were under him. */
        val OTHER_LANDING = CoordGrid(1627, 5711, LEVEL)
        /** Wiki Tsunami page's fight box. */
        val BOX_X = 1625..1637
        val BOX_Z = 5703..5741
        /**
         * Wiki "Galvek": the bow (phase 1), the west side (2), the east side (3), the middle (4). Our own tiles (the Wiki
         * gives none), each edge touching the walkable deck (x 1626-1636, z 5711-5732, run 51946403997): west and east
         * with their inner column on 1625 and 1637, the bow's south row on 5733, just past the deck's north end.
         */
        val PLACES =
            listOf(
                "bow" to CoordGrid(1628, 5733, LEVEL),
                "west" to CoordGrid(1619, 5720, LEVEL),
                "east" to CoordGrid(1637, 5720, LEVEL),
                "middle" to CoordGrid(1628, 5718, LEVEL),
            )
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        const val FILL_RADIUS = 40
        const val MAX_FILL = 2000
        const val MIN_DECK = 200
        const val STAY_TICKS = 10
        /** RouteFactory's RECTANGLE_EXCLUSIVE_STRATEGY: how a route to an npc or player is reached. */
        const val ENTITY_SHAPE = -2
    }
}
