package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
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
                // DIAG 2 (strike 3): past the fresh-clock single-combat window first (Dorgeshuun/WikiAggression wait 10).
                idle(12)
                server("pre") { p -> trail += "pre: clock=${p.currentMapClock} lastcombat=${p.vars[varps.lastcombat]} actionDelay=${p.actionDelay} pvn=${p.isInPvnCombat()}" }
                npcOp("imp", "Attack", at = IMP_SPAWN, expectDialogue = false)
                repeat(10) { i ->
                    server("combat state $i") { p -> trail += "t${i * 3}: clock=${p.currentMapClock} lastcombat=${p.vars[varps.lastcombat]} actionDelay=${p.actionDelay} interaction=${p.interaction} pvn=${p.isInPvnCombat()} xp=${melee(p) - before}" }
                    idle(3)
                }
                // check(): the runner appends recent game messages to an IllegalStateException.
                server("melee xp from real hits") { p -> check(melee(p) > before) { "no melee xp after attacking: ${melee(p)} vs $before\n" + trail.joinToString("\n") } }
            }
        )
    }

    /** DIAG control: the same scripts + modules, no runner (Dorgeshuun's shape). */
    @Test
    fun GameTestState.`control - combat scripts outside the runner hit an imp`() =
        runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES), *CombatScripts.scripts.toTypedArray()) { _ ->
            for (st in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                player.setBaseLevel(st, 70)
                player.setCurrentLevel(st, 70)
            }
            advance(ticks = 10)
            val type = cacheTypes.npcs.values.first { it.internalName == "imp" }
            val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
            val hp = npc.hitpoints
            val trail = ArrayList<String>()
            player.opNpc2(npc)
            repeat(30) {
                advance(ticks = 1)
                trail += "clock=${player.currentMapClock} hp=${npc.hitpoints} actionDelay=${player.actionDelay} interaction=${player.interaction}"
            }
            assertTrue(npc.hitpoints < hp || npc.hitpoints <= 0 || !npc.isSlotAssigned, "control: no hit in 30 ticks:\n" + trail.joinToString("\n"))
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
