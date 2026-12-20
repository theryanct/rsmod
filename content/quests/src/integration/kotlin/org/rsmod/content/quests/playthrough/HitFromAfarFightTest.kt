package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasureBlood
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/**
 * Dessous and Treus Dayth (boss specs dessous, treus_dayth): whoever hits them from afar finds them beside them; Dessous
 * goes the third time; Treus once goes elsewhere below 25% of his hitpoints; Protect from Missiles leaves 10 of his 15.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HitFromAfarFightTest {
    @Test
    fun GameTestState.`a hit from afar brings Dessous next to the player, one from beside him doesn't move him`() =
        FinaleHits.recorded { hits ->
            onBossField(DESSOUS, DesertTreasureBlood::class, distance = 5) { boss ->
                hitFrom(boss)
                println("TRACE-AFAR specials ${hits.specials}")
                assertEquals(1, tiles(boss), "tiles from the player after a hit from 5")
                val at = boss.coords
                hitFrom(boss)
                assertEquals(at, boss.coords, "a hit from beside him")
                assertEquals(listOf("dessous:toying"), hits.specials, "specials")
            }
        }

    /** Wiki: "if Dessous teleports three times he will get 'bored of toying with you' and go back to his grave". */
    @Test
    fun GameTestState.`the third time Dessous is hit from afar he goes`() =
        onBossField(DESSOUS, DesertTreasureBlood::class, distance = 5) { boss ->
            for (time in 1..2) {
                stepAway(boss)
                hitFrom(boss)
                assertEquals(1, tiles(boss), "time $time: tiles from the player")
                assertTrue(boss.isSlotAssigned, "time $time: still there")
            }
            stepAway(boss)
            hitFrom(boss)
            assertEquals(false, boss.isSlotAssigned, "the third time: he went")
        }

    @Test
    fun GameTestState.`a hit from afar brings Treus Dayth next to the player`() =
        onBossField(TREUS, HauntedMine::class, distance = 6) { boss ->
            hitFrom(boss)
            assertEquals(1, tiles(boss), "tiles from the player after a hit from 6")
        }

    /** Ours: once, below 25% of his hitpoints, to a free tile at most 5 from where he stood. */
    @Test
    fun GameTestState.`below a quarter of his hitpoints Treus Dayth goes elsewhere once`() =
        onBossField(TREUS, HauntedMine::class) { boss ->
            boss.hitpoints = QUARTER + 1
            val at = boss.coords
            hitFrom(boss, damage = 1)
            assertEquals(at, boss.coords, "at a quarter he stays")
            hitFrom(boss, damage = 1)
            val to = boss.coords
            assertTrue(to != at, "below a quarter he went")
            assertTrue(to.chebyshevDistance(at) <= 5, "at most 5 tiles: from $at to $to")
            hitFrom(boss, damage = 1)
            hitFrom(boss, damage = 1)
            assertEquals(to, boss.coords, "only once")
        }

    /** Wiki: Protect from Missiles cuts his pickaxes to 10 of 15, and they still hit. */
    @Test
    fun GameTestState.`Protect from Missiles leaves 10 of Treus Dayth's pickaxes`() =
        FinaleHits.recorded { hits ->
            onBossField(TREUS, HauntedMine::class, distance = 5) { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                fightsPlayer(boss, ticks = 400)
                val pickaxes = hits.all.filter { it.type == HitType.Ranged }.map { it.damage }
                assertTrue(pickaxes.size >= 20, "pickaxes thrown: $pickaxes")
                assertTrue(pickaxes.all { it <= 10 }, "under the prayer: $pickaxes")
                assertTrue(pickaxes.any { it > 0 }, "some hit: $pickaxes")
            }
        }

    private fun GameTestScope.tiles(boss: Npc): Int = boss.coords.chebyshevDistance(player.coords)

    /** A hit of the player's on [boss], from where the player stands. */
    private fun GameTestScope.hitFrom(boss: Npc, damage: Int = 5) {
        boss.queueHit(player, 1, HitType.Ranged, damage, FightWorld.modifier)
        // TRACE (two reds on 50679294468): where he is, tick by tick, after the hit.
        for (tick in 1..3) {
            advance()
            println("TRACE-AFAR tick $tick: boss ${boss.coords} hp ${boss.hitpoints} player ${player.coords} slot ${boss.isSlotAssigned} interaction ${boss.interaction}")
        }
    }

    /** The player steps 5 tiles from him. */
    private fun GameTestScope.stepAway(boss: Npc) {
        player.teleport(boss.coords.translate(5, 0))
        advance()
    }

    private companion object {
        const val DESSOUS = "blooddiamond_vampirewarrior"
        const val TREUS = "hauntedmine_boss_ghost"
        /** A quarter of Treus's 100. */
        const val QUARTER = 25
    }
}
