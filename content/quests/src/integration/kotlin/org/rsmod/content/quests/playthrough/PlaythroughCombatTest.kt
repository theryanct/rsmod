package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/**
 * `combat = true` (manager 12-09): the playthrough world loads real PvN combat, weapon styles and
 * the special-attack modules ([CombatScripts]), so an Attack op swings for real (melee xp is the
 * proof: only PvNCombat's hits award it).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughCombatTest {
    @Test
    fun GameTestState.`combat true attacks an npc for real`() {
        var before = 0
        val trail = ArrayList<String>()
        fun melee(p: org.rsmod.game.entity.Player) =
            p.statMap.getFineXP(stats.attack) + p.statMap.getFineXP(stats.strength) + p.statMap.getFineXP(stats.defence)
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                combat = true
                for (s in listOf("attack", "strength", "defence", "hitpoints")) setLevel(s, 70)
                server("melee xp before") { p -> before = melee(p) }
                npcOp("imp", "Attack", at = IMP_SPAWN, expectDialogue = false)
                // DIAG (CI 48421278880: no xp): what the player is doing each few ticks.
                repeat(10) { i ->
                    server("combat state $i") { p ->
                        val imps = PlaythroughWorld.npcs().filter { it.type.internalName == "imp" && it.coords.chebyshevDistance(p.coords) <= 8 }
                        trail += "t${i * 3}: at=${p.coords} interaction=${p.interaction} pvn=${p.isInPvnCombat()} xp=${melee(p) - before} " +
                            "imps=" + imps.joinToString { n -> "${n.coords} hp=${n.hitpoints}/${n.type.hitpoints} ops=${n.visType.op.toList()} mode=${n.mode}" } +
                            " worn=${p.worn.mapNotNull { it?.id }} queues=${p.queueList.size}"
                    }
                    idle(3)
                }
                server("melee xp from real hits") { p -> assertTrue(melee(p) > before, "no melee xp after attacking: ${melee(p)} vs $before\n" + trail.joinToString("\n")) }
            }
        )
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
