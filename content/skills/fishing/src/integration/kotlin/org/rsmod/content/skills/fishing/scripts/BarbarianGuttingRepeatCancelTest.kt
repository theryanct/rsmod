package org.rsmod.content.skills.fishing.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Barbarian gutting (knife on leaping fish) used a `delay()` loop, so a delayed player's walk/op
 * clicks were dropped until every fish was cut (same fault as Ryan's altar report, 2026-11-29). It
 * now runs on a weak queue, which a walk or any new op clears.
 */
class BarbarianGuttingRepeatCancelTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`walking away stops gutting`() =
        runInjectedGameTest(Deps::class, null, BarbarianGutting::class) { deps ->
            player.teleport(CoordGrid(0, 100, 100, 32, 32))
            val knife = objTypes[objs.knife]
            val trout = firstObjType { it.internalName == "brut_spawning_trout" }
            player.clearInv()
            player.inv[0] = InvObj(knife)
            repeat(FISH) { player.inv[1 + it] = InvObj(trout) }

            player.withProtectedAccess { deps.heldU.interact(this, player.inv, knife, 0, trout, 1) }
            // Right after a cut: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(trout) < FISH }, timeoutTicks = 20)
            val left = player.count(trout)
            assertTrue(left in 1 until FISH, "expected a partial run, $left fish left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(trout), "gutting kept consuming fish after the walk")
        }

    private companion object {
        const val FISH = 5
    }
}
