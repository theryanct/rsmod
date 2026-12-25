package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hespori.HesporiScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The way to Hespori on the real map with every live script (bosses specs/hespori.toml [arena], hespori/Hespori.kt's
 * cave entrance): from outside the Farming Guild's cave entrance (where his arena's exit lands) through its Enter,
 * which lands in his cave ([HesporiScript.CAVE_IN]); the patch shows grown and its Harvest raises him (on_entry) with
 * his four flowers; the cave's Exit leads back out to the tile the walk started from.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class HesporiRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into his cave, his Harvest raises him and his flowers, and back out`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(OUTSIDE, teleport = true)
                locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
                expectNear(HesporiScript.CAVE_IN, radius = 0, walkable = true)
                locOp(PATCH, "Harvest", near = PATCH_AT, radius = 0)
                server("one Hespori on the patch and four open flowers") { _ ->
                    val scope = checkNotNull(world)
                    val near = scope.npcRepo.findAll(ZoneKey.from(PATCH_AT), 2).toList()
                    val bosses = near.filter { it.type.internalName == HesporiScript.MAIN && it.hitpoints > 0 }
                    check(bosses.size == 1 && bosses[0].coords == PATCH_AT) { "want one Hespori at $PATCH_AT: ${bosses.map { it.coords }}" }
                    val flowers = near.filter { it.type.internalName == FLOWER && it.hitpoints > 0 }
                    check(flowers.size == 4) { "want 4 open flowers: ${flowers.map { it.coords }}" }
                }
                locOp(EXIT, "Exit", near = EXIT_AT, radius = 1)
                expectNear(OUTSIDE, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val ENTRANCE = "kebos_farming_guild_hespori_entrance"
        const val PATCH = "hespori_patch"
        const val EXIT = "hespori_cave_exit"
        const val FLOWER = "hespori_healer_active"
        /** The cache's map: the entrance (1231,3728), the patch (1246,10086, his spawn), the cave's exit (1242,10081). */
        val ENTRANCE_AT = CoordGrid(1231, 3728, 0)
        val PATCH_AT = CoordGrid(1246, 10086, 0)
        val EXIT_AT = CoordGrid(1242, 10081, 0)
        /** specs/hespori.toml exit land and safe_logout: just south of the entrance. */
        val OUTSIDE = CoordGrid(1231, 3727, 0)
    }
}
