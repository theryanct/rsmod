package org.rsmod.content.skills.firemaking.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Feeding logs onto a fire used a `delay()` loop, so a delayed player's walk/op clicks were dropped
 * until the logs ran out (same fault as Ryan's altar report, 2026-11-29). It now runs on a weak
 * queue, which a walk or any new op clears.
 */
class FiremakingRepeatCancelTest {
    class Deps @Inject constructor(val locT: LocTInteractions)

    @Test
    fun GameTestState.`walking away stops feeding the fire`() =
        runInjectedGameTest(Deps::class, null, Firemaking::class, LocUOpScript::class) { deps ->
            val type = findLocTypes { it.internalName == "fire" }.first()
            val fire = placeMapLoc(SQUARE, type)
            player.teleport(fire.coords.translateX(-1))
            player.clearInv()
            repeat(LOGS) { player.inv[it] = InvObj(objs.logs) }

            deps.locT.interact(player, fire, type, objs.logs, components.inv_items, 0)
            // Right after a log: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(objs.logs) < LOGS }, timeoutTicks = 20)
            val left = player.count(objs.logs)
            val xp = player.statMap.getFineXP(stats.firemaking)
            assertTrue(left in 1 until LOGS, "expected a partial run, $left logs left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(objs.logs), "feeding kept consuming logs after the walk")
            assertEquals(xp, player.statMap.getFineXP(stats.firemaking), "feeding kept giving xp after the walk")
        }

    private companion object {
        const val LOGS = 5
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
