package org.rsmod.content.skills.cooking.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid

/**
 * Cooking Make-X used a `delay()` loop, so a delayed player's walk/op clicks were dropped and the
 * batch could not be stopped (same fault as Ryan's altar report, 2026-11-29). It now runs on a weak
 * queue, which a walk or any new op clears.
 */
class CookingRepeatCancelTest {
    class Deps @Inject constructor(val locT: LocTInteractions, val componentTypes: ComponentTypeList)

    @Test
    fun GameTestState.`cooking repeats through the chosen amount`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val raw = startCooking(deps)
            advanceUntil({ player.count(raw) == 0 }, timeoutTicks = 40)
        }

    @Test
    fun GameTestState.`walking away stops cooking`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val raw = startCooking(deps)
            // Right after a cook: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(raw) < FISH }, timeoutTicks = 20)
            val left = player.count(raw)
            assertTrue(left in 1 until FISH, "expected a partial run, $left raw left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(raw), "cooking kept consuming raw fish after the walk")
        }

    /** Uses 5 raw shrimps on a range and picks "cook 5" in the skillmulti. */
    private fun GameTestScope.startCooking(deps: Deps): UnpackedObjType {
        // Not the Lumbridge Castle range: it is gated behind Cook's Assistant.
        val type =
            findLocTypes { it.name.equals("Range", ignoreCase = true) && it.internalName != "cooksquestrange" }
                .first()
        val range = placeMapLoc(SQUARE, type)
        player.teleport(range.coords.translateX(-1))
        val raw = firstObjType { it.internalName == "raw_shrimp" }
        player.clearInv()
        repeat(FISH) { player.inv[it] = InvObj(raw) }

        deps.locT.interact(player, range, type, raw, components.inv_items, 0)
        advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
        // What ResumePauseButtonHandler does for a click on the first product with quantity 5.
        val first = deps.componentTypes[Component(SKILLMULTI_INTERFACE, SKILLMULTI_FIRST_PRODUCT)]
        player.ui.queueClose(Component(components.chatbox_chatmodal.packed))
        player.resumeActiveCoroutine(ResumePauseButtonInput(first, FISH))
        return raw
    }

    private companion object {
        const val FISH = 5
        /** `skillmulti` (270) and `skillmulti:a` (270:15), rev 243 symbols. */
        const val SKILLMULTI_INTERFACE = 270
        const val SKILLMULTI_FIRST_PRODUCT = 15
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
