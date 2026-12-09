package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/**
 * The arena helper on the Giant Mole's lair (specs/giant_mole.toml: reset on enter-if-empty,
 * leave, death, logout): a damaged mole is back to full health on her spawn once the arena empties,
 * and entering an empty lair resets her.
 */
class BossArenaTest {
    @Test
    fun GameTestState.`leaving the arena resets the boss`() =
        runGameTest(BossArenaScript::class) {
            val mole = setUp()
            BossArenas.enter(player, "giant_mole")
            mole.hitpoints = 50
            player.placeAt(OUTSIDE)
            advance(ticks = 6)
            assertTrue(mole.hitpoints == mole.baseHitpointsLvl) { "not reset after leaving: hp=${mole.hitpoints}" }
            assertTrue(mole.coords == SPAWN) { "not back on her spawn: ${mole.coords}" }
        }

    @Test
    fun GameTestState.`entering an empty arena resets the boss`() =
        runGameTest(BossArenaScript::class) {
            val mole = setUp()
            mole.hitpoints = 50
            BossArenas.enter(player, "giant_mole")
            assertTrue(mole.hitpoints == mole.baseHitpointsLvl) { "not reset on entering: hp=${mole.hitpoints}" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (c in listOf(SPAWN, LANDING, OUTSIDE)) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
        }
        player.placeAt(LANDING)
        val type = npcTypes.values.first { it.internalName == "mole_giant" }
        // Spawned off her spawn tile so the reset's move back is visible.
        return spawnNpc(SPAWN.translate(4, 0), type)
    }

    private companion object {
        /** From specs/giant_mole.toml. */
        val SPAWN = CoordGrid(1759, 5189)
        val LANDING = CoordGrid(1752, 5237)
        val OUTSIDE = CoordGrid(2985, 3316)
    }
}
