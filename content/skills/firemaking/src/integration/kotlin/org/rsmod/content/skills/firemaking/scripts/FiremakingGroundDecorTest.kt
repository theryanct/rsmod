package org.rsmod.content.skills.firemaking.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The map's grass tufts and twigs are ground decor (shape 22) with no ops; they used to refuse
 * every fire ("You can't light a fire here."), e.g. in front of Otto's hut during Barbarian
 * Training's bow lesson (strict quest runner). Only interactive decor blocks a fire.
 */
class FiremakingGroundDecorTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`logs light on a grass tuft`() =
        runInjectedGameTest(Deps::class, null, Firemaking::class) { deps ->
            val grass = findLocTypes { it.internalName == "grassland_short_grass_1" }.first()
            placeMapLoc(SQUARE, grass, shape = LocShape.GroundDecor)
            player.teleport(SQUARE)
            val tinderbox = objTypes[objs.tinderbox]
            val logs = objTypes[objs.logs]
            player.clearInv()
            player.inv[0] = InvObj(tinderbox)
            player.inv[1] = InvObj(logs)

            player.withProtectedAccess { deps.heldU.interact(this, player.inv, tinderbox, 0, logs, 1) }
            // Item-on-item ops are processed on a later tick (cf. BarbarianGuttingRepeatCancelTest).
            advanceUntil({ player.count(logs) == 0 }, timeoutTicks = 10)
            assertMessageNotSent("You can't light a fire here.")
            assertMessageSent("You attempt to light the logs.")
        }

    private companion object {
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
