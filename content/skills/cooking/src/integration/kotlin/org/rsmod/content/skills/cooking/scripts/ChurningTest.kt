package org.rsmod.content.skills.cooking.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid

/**
 * Dairy churns (OSRS Wiki "Churning"): bucket of milk into pot of cream (21, 18 xp), pat of butter
 * (38, 40.5 xp) or cheese (48, 64 xp), the bucket handed back; and the Churn op. Without the
 * churn bindings no skillmulti opens and every test times out.
 */
class ChurningTest {
    class Deps @Inject constructor(val locT: LocTInteractions, val componentTypes: ComponentTypeList)

    @Test
    fun GameTestState.`milk churns into a pot of cream`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            churnMilk(deps, productSlot = 0, product = "pot_of_cream", fineXp = 180)
        }

    @Test
    fun GameTestState.`milk churns into a pat of butter`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            churnMilk(deps, productSlot = 1, product = "pot_of_butter", fineXp = 405)
        }

    @Test
    fun GameTestState.`milk churns into cheese`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            churnMilk(deps, productSlot = 2, product = "cheese", fineXp = 640)
        }

    @Test
    fun GameTestState.`the churn op churns cream into butter`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (churn, _) = setUp(level = 38)
            val cream = obj("pot_of_cream")
            val butter = obj("pot_of_butter")
            player.inv[0] = InvObj(cream)
            val xp = player.statMap.getFineXP(stats.cooking)

            player.opLoc1(churn)
            choose(deps, slot = 1) // the op lists cream, butter, cheese; butter is the second
            advanceUntil({ player.count(butter) == 1 }, timeoutTicks = 30)
            assertEquals(0, player.count(cream))
            assertEquals(225, player.statMap.getFineXP(stats.cooking) - xp)
        }

    /**
     * Wiki "Pat of butter" and "Dairy churn" rev 14324272: with a full inventory the empty bucket
     * drops on the ground; the product stays in the milk's slot.
     */
    @Test
    fun GameTestState.`a full inventory drops the empty bucket, not the product`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (churn, type) = setUp(level = 21)
            val milk = obj("bucket_milk")
            val cream = obj("pot_of_cream")
            val bucket = obj("bucket_empty")
            repeat(player.inv.size) { player.inv[it] = InvObj(milk) }

            deps.locT.interact(player, churn, type, milk, components.inv_items, 0)
            choose(deps, slot = 0, quantity = 1)
            advanceUntil({ player.count(cream) == 1 }, timeoutTicks = 30)
            assertEquals(player.inv.size - 1, player.count(milk))
            assertEquals(0, player.count(bucket))
            val floor = objRepo.findAll(player.coords).map { it.type }.toList()
            assertEquals(listOf(bucket.id), floor, "the empty bucket should drop")
        }

    /** The Wiki gives no refusal message; the server-side check's text is authored. */
    @Test
    fun GameTestState.`cream needs Cooking 21`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (churn, type) = setUp(level = 20)
            val milk = obj("bucket_milk")
            player.inv[0] = InvObj(milk)
            val xp = player.statMap.getFineXP(stats.cooking)

            deps.locT.interact(player, churn, type, milk, components.inv_items, 0)
            advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
            choose(deps, slot = 0)
            // advance() clears messages: read it before (sent on resume) or on the tick it is sent.
            val refusal = "You need a Cooking level of 21 to make that."
            val sent = { runCatching { assertMessageSent(refusal) }.isSuccess }
            if (!sent()) advanceUntil(sent, timeoutTicks = 5)
            advance(ticks = 15)
            assertEquals(1, player.count(milk))
            assertEquals(0, player.count(obj("pot_of_cream")))
            assertEquals(xp, player.statMap.getFineXP(stats.cooking))
        }

    private fun GameTestScope.churnMilk(deps: Deps, productSlot: Int, product: String, fineXp: Int) {
        val (churn, type) = setUp(level = 48)
        val milk = obj("bucket_milk")
        val bucket = obj("bucket_empty")
        val made = obj(product)
        player.inv[0] = InvObj(milk)
        player.inv[1] = InvObj(milk)
        val xp = player.statMap.getFineXP(stats.cooking)

        deps.locT.interact(player, churn, type, milk, components.inv_items, 0)
        advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
        choose(deps, productSlot, quantity = 2)
        advanceUntil({ player.count(made) == 2 }, timeoutTicks = 80)
        assertEquals(0, player.count(milk))
        assertEquals(2, player.count(bucket))
        assertEquals(2 * fineXp, player.statMap.getFineXP(stats.cooking) - xp)
    }

    private fun GameTestScope.setUp(level: Int): Pair<BoundLocInfo, UnpackedLocType> {
        val type = findLocTypes { it.internalName == "dairy_churn" }.first()
        val churn = placeMapLoc(SQUARE, type)
        player.teleport(churn.coords.translateX(-1))
        player.clearInv()
        player.setBaseLevel(stats.cooking, level)
        player.setCurrentLevel(stats.cooking, level)
        return churn to type
    }

    /** What ResumePauseButtonHandler does for a click on product [slot] with [quantity]. */
    private fun GameTestScope.choose(deps: Deps, slot: Int, quantity: Int = 1) {
        advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
        val component = deps.componentTypes[Component(SKILLMULTI_INTERFACE, SKILLMULTI_FIRST_PRODUCT + slot)]
        player.ui.queueClose(Component(components.chatbox_chatmodal.packed))
        player.resumeActiveCoroutine(ResumePauseButtonInput(component, quantity))
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private companion object {
        /** `skillmulti` (270); `skillmulti:a`-`c` are 270:15-17 (component.sym). */
        const val SKILLMULTI_INTERFACE = 270
        const val SKILLMULTI_FIRST_PRODUCT = 15
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
