package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/**
 * `combat = true` (manager 12-09): the playthrough world loads real PvN combat, weapon styles and
 * the special-attack modules ([CombatScripts]), so an Attack op swings for real (the npc's hitpoints
 * drop: only a real PvN hit does that here).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughCombatTest {
    @Test
    fun GameTestState.`combat true fights an npc for real`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 70)
                fightUntil("imp", "the imp took a real hit", at = IMP_SPAWN, maxTicks = 100) { _, npc -> npc.hitpoints < npc.type.hitpoints }
            }
        )
    }

    /**
     * The same scripts and modules with no runner (DorgeshuunSpecialFightTest's shape): a hit
     * lands. Without WeaponModule's single AttackTypes this threw "lateinit property weaponTypes
     * has not been initialized" on the first swing (CI 48426464387).
     */
    @Test
    fun GameTestState.`combat scripts outside the runner hit an imp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CombatScripts.scripts.toTypedArray()) { _ ->
            for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                player.setBaseLevel(st, 70)
                player.setCurrentLevel(st, 70)
            }
            advance(ticks = 10)
            val type = cacheTypes.npcs.values.first { it.internalName == "imp" }
            val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
            val hp = npc.hitpoints
            val hpXp = player.statMap.getFineXP(stats.hitpoints)
            val trail = ArrayList<String>()
            player.opNpc2(npc)
            repeat(30) {
                if (npc.hitpoints < hp) {
                    // Real hits award xp: Hitpoints always (an unarmed style may give no melee xp).
                    advance(ticks = 1)
                    assertTrue(player.statMap.getFineXP(stats.hitpoints) > hpXp, "a hit landed but no Hitpoints xp")
                    return@runInjectedGameTest
                }
                advance(ticks = 1)
                trail += "clock=${player.currentMapClock} hp=${npc.hitpoints} actionDelay=${player.actionDelay}"
            }
            assertTrue(npc.hitpoints < hp, "no hit in 30 ticks:\n" + trail.joinToString("\n"))
        }

    @Test
    fun `combat scripts and modules all resolve`() {
        assertTrue(CombatScripts.scripts.size >= 10, CombatScripts.scripts.toString())
        for (m in CombatScripts.MODULES) Class.forName(m)
    }

    private companion object {
        /** The imp spawn south of Draynor Manor (world-spawns npcs.toml), as imp_catcher.toml's [item_sources]. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
    }
}
