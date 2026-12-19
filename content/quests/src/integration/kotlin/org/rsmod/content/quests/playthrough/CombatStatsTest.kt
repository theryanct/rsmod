package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/** Every test fight chooses its [CombatStats], the runner sets them, and a death is called a death. */
@Execution(ExecutionMode.SAME_THREAD)
class CombatStatsTest {
    @Test
    fun `a level out of range is refused by name`() {
        fun refusal(hitpoints: Int = 50, prayer: Int = 50): String? =
            assertThrows(IllegalArgumentException::class.java) {
                    CombatStats(attack = 50, strength = 50, defence = 50, hitpoints = hitpoints, ranged = 50, magic = 50, prayer = prayer)
                }
                .message
        assertEquals("prayer must be 1 to 99, not 0", refusal(prayer = 0))
        assertEquals("prayer must be 1 to 99, not 100", refusal(prayer = 100))
        assertEquals("hitpoints must be 10 to 99, not 9", refusal(hitpoints = 9))
    }

    @OptIn(InternalApi::class)
    @Test
    fun GameTestState.`a fight starts with exactly its levels, also after a login`() {
        val chosen = CombatStats(attack = 41, strength = 42, defence = 43, hitpoints = 44, ranged = 45, magic = 46, prayer = 47)
        var seen: List<Int>? = null
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                setLevel("attack", 80)
                setLevel("prayer", 5)
                relog()
                fightUntil("imp", "one tick is over", chosen, at = IMP_SPAWN, maxTicks = 5) { player, _ ->
                    seen = chosen.levels.map { (stat, _) -> player.statMap.getBaseLevel(stat).toInt() }
                    assertEquals(player.baseHitpointsLvl, player.hitpoints, "full health")
                    true
                }
                server("the levels chosen") { assertEquals(chosen.levels.map { it.second }, seen) }
            }
        )
    }

    /** A new player against a greater demon: the failure must not be about where a dead player wakes up. */
    @Test
    fun GameTestState.`a death in a fight is reported as a death, with the levels`() {
        val weak = CombatStats(attack = 1, strength = 1, defence = 1, hitpoints = 10, ranged = 1, magic = 1, prayer = 1)
        val failure =
            assertThrows(PlaythroughFailure::class.java) {
                runPlaythrough(
                    playthrough(IMP_CATCHER, ImpCatcher::class) {
                        combat = true
                        fightToDeath("greater_demon", weak, at = DEMON)
                    }
                )
            }
        val text = failure.message.orEmpty()
        assertTrue("the player died" in text && "greater_demon" in text && "$weak" in text, text)
    }

    private companion object {
        /** As PlaythroughCombatTest's. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
        /** A greater demon's own spawn (world-spawns npcs.toml). */
        val DEMON = CoordGrid(0, 51, 60, 18, 40)
    }
}
