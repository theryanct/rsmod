package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.deserttreasure.DesertTreasureShadow
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/** Desert Treasure's Damis: what his second form does to the prayer, and both forms in a real fight in his lair. */
@Execution(ExecutionMode.SAME_THREAD)
class DamisFightTest {
    /** Wiki: "draining 5% + 1 of your current Prayer points every tick", and "only triggers when Damis is in melee distance". */
    @Test
    fun GameTestState.`his second form drains the prayer every tick, but only next to the player`() =
        onBossField(SECOND, DesertTreasureShadow::class, distance = 8) { boss ->
            val (far, near) = drains(boss, ticks = 40)
            assertTrue(far.isNotEmpty() && far.all { (before, after) -> before == after }, "prayer while he walks up, before and after each tick: $far")
            // He may arrive, or leave, in the middle of a tick: from the second one on he is there.
            val there = near.drop(1)
            assertTrue(there.size >= 15, "ticks next to the player: $near")
            for ((before, after) in there) assertEquals(maxOf(0, before - before * 5 / 100 - 1), after, "prayer after a tick next to him, from $before: $near")
        }

    @Test
    fun GameTestState.`his first form leaves the prayer alone`() =
        onBossField(FIRST, DesertTreasureShadow::class) { boss ->
            val (_, near) = drains(boss, ticks = 20)
            assertTrue(near.size >= 15 && near.all { (before, after) -> before == after }, "prayer before and after each tick: $near")
        }

    /** The prayer before and after each tick: while he is further away, and while he is next to the player. */
    private fun GameTestScope.drains(boss: Npc, ticks: Int): Pair<List<Pair<Int, Int>>, List<Pair<Int, Int>>> {
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        val far = ArrayList<Pair<Int, Int>>()
        val near = ArrayList<Pair<Int, Int>>()
        var before = 99
        fightsPlayer(boss, ticks) {
            val after = player.stat(stats.prayer)
            (if (boss.coords.chebyshevDistance(player.coords) > 1) far else near) += before to after
            before = after
            false
        }
        return far to near
    }

    /** Where he stands; his second form rises where the first one fell, and is fought with what is left of the food. */
    @Test
    fun GameTestState.`both forms are beaten with the medium set`() {
        val at = CoordGrid(2745, 5115, 0)
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val kit = FightKit(CombatGear.MEDIUM_MELEE, "Wiki, Desert Treasure I: combat 70 recommended; the medium set is 89", food = 20)
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(
                DESERT_TREASURE, DesertTreasureShadow::class, Herblore::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class,
            ) {
                combat = true
                forceState(FIND_DIAMONDS)
                setVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.RING)
                with(kit) { pack() }
                standAt(at.translate(-2, 0), teleport = true)
                timedRun("a logout takes him away") {
                    server("he is beaten") {
                        val fight = RealFight(scope, food = kit.gear.food)
                        val first = scope.spawnNpc(at, scope.npcTypes.values.first { type -> type.internalName == FIRST })
                        assertEquals(90, first.hitpoints, "hitpoints of the first form")
                        fight.fight(first, kit.pray, maxTicks = 2000)
                        println("WON-FIGHT $FIRST: ${fight.result}; $kit")
                        for (i in 1..20) if (FinaleSight.npc(SECOND) == null) scope.advance()
                        val second = checkNotNull(FinaleSight.npc(SECOND)) { "his second form never came" }
                        assertEquals(200, second.hitpoints, "hitpoints of the second form")
                        fight.fight(second, kit.pray, maxTicks = 2000)
                        println("WON-FIGHT $SECOND, both forms together: ${fight.result}; $kit")
                    }
                    idle(8)
                }
                expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
                expectCarrying("fd_dark_diamond")
            }
        ) {
            scope = this
            CaveMap.load(map, 2688..2751, 5056..5119)
        }
    }

    private companion object {
        const val FIRST = "fd_damis_normal"
        const val SECOND = "fd_damis_tougher"
    }
}
