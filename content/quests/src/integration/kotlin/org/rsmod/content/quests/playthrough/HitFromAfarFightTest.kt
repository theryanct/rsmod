package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasureBlood
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/** Dessous (boss spec dessous): whoever hits him from afar finds him beside them; the third time he goes. */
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
    }
}
