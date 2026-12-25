package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.gemstonecrab.GemstoneCrabState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Gemstone Crab's three nests on the real map (bosses gemstonecrab/GemstoneCrab.kt, GemstoneCrabState.NESTS;
 * specs/gemstone_crab.toml says why the first nest is moved off the Wiki's pin): every tile of each nest's 5x5 and each
 * cave's landing is free; and with every live script, the player walks from each cave's landing to the middle of its
 * nest on foot, and each cave's Crawl-through lands beside the nest he is at (the first, at the server's start).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class GemstoneCrabNestRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`every tile of each nest and each cave landing is free on the real map`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        for ((i, nest) in GemstoneCrabState.NESTS.withIndex()) {
            val blocked =
                (0 until SIZE).flatMap { dx -> (0 until SIZE).map { dz -> nest.southWest.translate(dx, dz) } }.filterNot { walkable(real, it) }
            assertTrue(blocked.isEmpty()) { "nest $i (south-west ${nest.southWest}): blocked tiles $blocked" }
            assertTrue(walkable(real, nest.landing)) { "nest $i: its cave's landing ${nest.landing} is blocked" }
        }
    }

    @Test
    fun GameTestState.`strict - from each cave a walk into its nest, and each cave leads beside his nest`() {
        PlaythroughMode.strict = true
        val first = GemstoneCrabState.NESTS[0]
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                for (nest in GemstoneCrabState.NESTS) {
                    standAt(nest.landing, teleport = true)
                    expectNear(nest.landing, radius = 0, walkable = true)
                    // On foot to the middle of his 5x5.
                    standAt(nest.southWest.translate(SIZE / 2, SIZE / 2))
                    expectNear(nest.southWest.translate(SIZE / 2, SIZE / 2), radius = 0, walkable = true)
                    // He is at the first nest from the server's start: every cave leads there.
                    locOp(CAVE, "Crawl-through", near = nest.cave, radius = CAVE_RADIUS)
                    expectNear(first.landing, radius = LANDING_RADIUS, walkable = true)
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0

    private companion object {
        const val CAVE = "cave_rock02_entrance01_gemstone"
        /** His size (specs/gemstone_crab.toml). */
        const val SIZE = 5
        /** The cave is 4x3 (loc.dump): its tile in NESTS is one of its own. */
        const val CAVE_RADIUS = 3
        /** telejumpNear takes the nearest free tile within 3 of the landing. */
        const val LANDING_RADIUS = 3
    }
}
