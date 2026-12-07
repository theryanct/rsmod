package org.rsmod.api.player.hit.processor

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

class StandardPlayerHitProcessorTest {
    /**
     * Melee-based hits undergo special validation during processing (when the hitsplat is
     * displayed) to ensure that the hit's source is still alive.
     *
     * Currently, we have only confirmed this behavior for hits originating from an
     * [org.rsmod.game.entity.Npc]. If future evidence shows that the same applies to players, a
     * separate test should be added.
     */
    @Test
    fun GameTestState.`invalidate melee hits when npc source is dead`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 0, 50, 50, 0), npcTypeFactory.create())
            player.stats[stats.hitpoints] = 99

            player.queueHit(npc, delay = 1, HitType.Melee, damage = 1)

            // Ensure hits are actually going through for test validity.
            advance(ticks = 1)
            check(player.hitpoints == 98) { "Unexpected player hitpoints: ${player.hitpoints}" }

            // Reset state and queue a new hit.
            player.stats[stats.hitpoints] = 99
            player.queueHit(npc, delay = 1, HitType.Melee, damage = 1)

            // Set npc to 0 hitpoints, mimicking its death.
            npc.hitpoints = 0

            // Hit should have been invalidated due to npc being "dead."
            advance(ticks = 1)
            assertEquals(99, player.hitpoints)
        }

    /**
     * Wiki "Redemption": a hit leaving the player under 10% of Hitpoints drains prayer to zero and
     * heals floor(base Prayer / 4). 99 Hitpoints, 49 Prayer: hit from 20 to 9 (under 9.9), healed by
     * 12 to 21, with the prayer switched off.
     */
    @Test
    fun GameTestState.`redemption heals a quarter of prayer under ten percent hitpoints`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 0, 50, 50, 0), npcTypeFactory.create())
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 20)
            player.setBaseLevel(stats.prayer, 49)
            player.setCurrentLevel(stats.prayer, 49)
            VarPlayerIntMapSetter.set(player, varbits.redemption, 1)

            player.queueHit(npc, delay = 1, HitType.Melee, damage = 11)
            advance(ticks = 1)

            assertEquals(21, player.hitpoints)
            assertEquals(0, player.prayerLvl)
            assertEquals(0, player.vars[varbits.redemption])
        }

    /** Above 10% of Hitpoints nothing happens. */
    @Test
    fun GameTestState.`redemption waits until under ten percent`() =
        runGameTest(PlayerHitScript::class) {
            val npc = spawnNpc(CoordGrid(0, 0, 50, 50, 0), npcTypeFactory.create())
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 20)
            player.setBaseLevel(stats.prayer, 49)
            player.setCurrentLevel(stats.prayer, 49)
            VarPlayerIntMapSetter.set(player, varbits.redemption, 1)

            player.queueHit(npc, delay = 1, HitType.Melee, damage = 10)
            advance(ticks = 1)

            assertEquals(10, player.hitpoints)
            assertEquals(49, player.prayerLvl)
        }
}
