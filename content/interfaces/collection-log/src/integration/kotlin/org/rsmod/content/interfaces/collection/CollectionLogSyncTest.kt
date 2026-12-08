package org.rsmod.content.interfaces.collection

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Ryan 2026-12-07: the angler outfit bought from Murphy (a free reward shop) never reached the
 * collection log, and owned items should be logged at login, each with the normal unlock line.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CollectionLogSyncTest {
    @Test
    fun GameTestState.`a shop purchase logs the obj with one red unlock line`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            client.clearOutgoing()
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            advance(ticks = 1)
            assertTrue((player.collectionLog.obtained[hat.id] ?: 0) == 1) { "not logged: ${player.collectionLog.obtained}" }
            assertTrue(unlockLines() == listOf(line(hat))) { "lines: ${unlockLines()}" }
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            advance(ticks = 1)
            assertTrue(player.collectionLog.obtained[hat.id] == 2) { "count: ${player.collectionLog.obtained}" }
            assertTrue(unlockLines().size == 1) { "a second buy re-announced: ${unlockLines()}" }
        }

    @Test
    fun GameTestState.`login logs owned objs from bank, worn and pack once`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            val top = obj("trawler_reward_top")
            val legs = obj("trawler_reward_legs")
            player.collectionLog.obtained.clear()
            player.invMap.getOrPut(cacheTypes.invs[invs.bank])[0] = InvObj(hat.id, 1)
            player.worn[4] = InvObj(top.id, 1)
            player.inv[0] = InvObj(legs.id, 1)
            client.clearOutgoing()
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 6)
            for (type in listOf(hat, top, legs)) {
                assertTrue((player.collectionLog.obtained[type.id] ?: 0) == 1) { "${type.internalName} not synced" }
            }
            val lines = unlockLines()
            assertTrue(lines.toSet() == listOf(hat, top, legs).map { line(it) }.toSet() && lines.size == 3) {
                "one line per item expected: $lines"
            }
            // A relog with nothing new: no lines, counts unchanged (raised to owned, never added).
            client.clearOutgoing()
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 6)
            assertTrue(unlockLines().isEmpty()) { "second login re-announced: ${unlockLines()}" }
            assertTrue(player.collectionLog.obtained[hat.id] == 1) { "count inflated: ${player.collectionLog.obtained}" }
        }

    @Test
    fun GameTestState.`popup only setting sends the toast and no chat line`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            val option = cacheTypes.varbits.types.values.first { it.internalName == "option_collection_new_item" }
            VarPlayerIntMapSetter.set(player, option, POPUP_ONLY)
            client.clearOutgoing()
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            advance(ticks = 2)
            assertTrue(unlockLines().isEmpty()) { "chat line with popup-only: ${unlockLines()}" }
            assertTrue(toasts() == 1) { "toasts: ${toasts()}" }
        }

    @Test
    fun GameTestState.`the features popup toggle adds the toast to the chat line`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            player.setFeature(Feature.CollectionLogPopup, true)
            client.clearOutgoing()
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            advance(ticks = 2)
            assertTrue(unlockLines().size == 1 && toasts() == 1) { "lines=${unlockLines()} toasts=${toasts()}" }
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        cacheTypes.objs.values.first { it.internalName == name }

    private fun GameTestScope.shopInv(): Inventory = Inventory.create(cacheTypes.invs[invs.bank])

    private fun GameTestScope.unlockLines(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }.filter { it.startsWith(PREFIX) }

    private fun GameTestScope.toasts(): Int = client.filterIsInstance<RunClientScript>().count { it.id == NOTIFICATION_INIT }

    private fun line(type: UnpackedObjType) = "$PREFIX<col=ef1020>${type.name}</col>"

    private companion object {
        const val PREFIX = "New item added to your collection log: "
        const val NOTIFICATION_INIT = 3343
        const val POPUP_ONLY = 2
    }
}
