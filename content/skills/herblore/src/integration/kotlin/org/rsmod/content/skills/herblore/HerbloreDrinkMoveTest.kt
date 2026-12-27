package org.rsmod.content.skills.herblore

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.interact.HeldInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.interact.HeldOp
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * A dose and a walk click: drinking leaves the player free to walk at once (only the 3 ticks between doses are a
 * potion's), so a move click sent right after a drink is kept, as after a bite of food.
 *
 * Only the first case goes red with the old one-tick delay after a dose. The other three pass either way: they guard the
 * walk under way and the 3 ticks between doses, to the tick.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreDrinkMoveTest {
    class Deps @Inject constructor(val held: HeldInteractions)

    @Test
    fun GameTestState.`a walk click right after a drink is kept`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            val start = ready()
            drink(deps)
            assertEquals(1, player.count(dose(3)), "the dose was not drunk")
            // Handled in the next tick's input, as a click sent the tick the dose went down.
            player.moveGameClick(start.translateX(-WALK))
            advance(ticks = WALK + 2)
            assertEquals(start.translateX(-WALK), player.coords, "the walk click after the drink was dropped")
        }

    @Test
    fun GameTestState.`a drink while walking takes the dose and the walk goes on`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            val start = ready()
            player.moveGameClick(start.translateX(-WALK))
            advance(ticks = 1)
            drink(deps)
            advance(ticks = WALK + 2)
            assertEquals(start.translateX(-WALK), player.coords, "the walk stopped at the drink")
            assertEquals(1, player.count(dose(3)), "the dose was not drunk")
        }

    @Test
    fun GameTestState.`two drink clicks within 3 ticks take one dose`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            ready()
            drink(deps)
            advance(ticks = 1)
            drink(deps, from = dose(3), taken = false)
            advance(ticks = 1)
            assertEquals(1, player.count(dose(3)), "a second dose went down inside the 3 ticks")
            assertEquals(0, player.count(dose(2)), "a second dose went down inside the 3 ticks")
        }

    @Test
    fun GameTestState.`a second drink is refused 2 ticks after a dose and taken at 3`() =
        runInjectedGameTest(Deps::class, null, Herblore::class) { deps ->
            ready()
            drink(deps)
            advance(ticks = 2)
            drink(deps, from = dose(3), taken = false)
            advance(ticks = 1)
            drink(deps, from = dose(3))
            assertEquals(1, player.count(dose(2)), "the dose 3 ticks on was not drunk")
        }

    private fun GameTestScope.ready(): CoordGrid {
        player.teleport(SQUARE)
        player.clearInv()
        player.inv[0] = InvObj(dose(4))
        // The player's first tick in the world: before it their map clock is still -1 (PlayerInputProcess sets it each
        // tick, before any click of theirs is handled), and a drink then reads as one inside the last dose's 3 ticks.
        advance(ticks = 1)
        return player.coords
    }

    /** The Drink click on [from]; [taken]: whether the dose must go down (checked at once: the drink runs in the click). */
    private fun GameTestScope.drink(deps: Deps, from: UnpackedObjType = dose(4), taken: Boolean = true) {
        val slot = player.inv.indices.first { player.inv[it]?.id == from.id }
        val before = player.count(from)
        player.withProtectedAccess { deps.held.interact(this, player.inv, slot, HeldOp.Op1) }
        val after = player.count(from)
        if (taken) {
            assertEquals(before - 1, after, "the drink click on ${from.internalName} did nothing")
        } else {
            assertEquals(before, after, "a drink click on ${from.internalName} went down inside the 3 ticks")
        }
    }

    private fun GameTestScope.dose(n: Int): UnpackedObjType = firstObjType { it.internalName == "${n}dose1attack" }

    private companion object {
        const val WALK = 3

        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
