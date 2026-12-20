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
        FinaleHits.recorded { hits ->
            onBossField(TREUS, HauntedMine::class) { boss ->
                // 2 a hit: he heals 1 now and then (trace 50680327285: a hit of 1 was healed at once).
                boss.hitpoints = QUARTER + 2
                val at = boss.coords
                hitFrom(boss, damage = 2)
                assertEquals(at, boss.coords, "at a quarter he stays (hitpoints ${boss.hitpoints})")
                hitFrom(boss, damage = 2)
                val to = boss.coords
                assertTrue(to != at, "below a quarter he went (hitpoints ${boss.hitpoints})")
                assertTrue(to.chebyshevDistance(at) <= 5, "at most 5 tiles: from $at to $to")
                // Later hits may bring him back beside the player (step_in, run 50680903908), but he flees no more.
                hitFrom(boss, damage = 2)
                hitFrom(boss, damage = 2)
                assertEquals(1, hits.specials.count { it == "treus_dayth:flee" }, "only once: ${hits.specials}")
            }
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
        advance(ticks = 3)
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
