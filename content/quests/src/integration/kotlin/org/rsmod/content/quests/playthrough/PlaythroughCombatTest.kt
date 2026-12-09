package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * `combat = true` (manager 12-09): the playthrough world loads real PvN combat, weapon styles and
 * the special-attack modules ([CombatScripts]), so an Attack op swings for real (melee xp is the
 * proof: only PvNCombat's hits award it).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughCombatTest {
    @Test
    fun GameTestState.`combat true fights an npc for real`() {
        var before = 0
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 70)
                server("melee xp before") { p -> before = melee(p) }
                fightUntil("imp", "melee xp from a real hit", at = IMP_SPAWN, maxTicks = 100) { p -> melee(p) > before }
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
            val xp = melee(player)
            val trail = ArrayList<String>()
            player.opNpc2(npc)
            repeat(30) {
                if (melee(player) > xp) return@runInjectedGameTest
                advance(ticks = 1)
                trail += "clock=${player.currentMapClock} hp=${npc.hitpoints} actionDelay=${player.actionDelay} interaction=${player.interaction}"
            }
            assertTrue(melee(player) > xp, "no melee xp in 30 ticks:\n" + trail.joinToString("\n"))
        }

    @Test
    fun `combat scripts and modules all resolve`() {
        assertTrue(CombatScripts.scripts.size >= 10, CombatScripts.scripts.toString())
        for (m in CombatScripts.MODULES) Class.forName(m)
    }

    private companion object {
        /** The imp spawn south of Draynor Manor (world-spawns npcs.toml), as imp_catcher.toml's [item_sources]. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)

        fun melee(p: Player): Int =
            p.statMap.getFineXP(stats.attack) + p.statMap.getFineXP(stats.strength) + p.statMap.getFineXP(stats.defence)
    }
}
