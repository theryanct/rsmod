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
            val first = collect(ticks = 1)
            assertTrue((player.collectionLog.obtained[hat.id] ?: 0) == 1) { "not logged: ${player.collectionLog.obtained}" }
            assertTrue(unlockLines(first) == listOf(line(hat))) { "lines: ${unlockLines(first)}" }
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            val second = collect(ticks = 1)
            assertTrue(player.collectionLog.obtained[hat.id] == 2) { "count: ${player.collectionLog.obtained}" }
            assertTrue(unlockLines(second).isEmpty()) { "a second buy re-announced: ${unlockLines(second)}" }
        }

    @Test
    fun GameTestState.`login logs owned objs from bank, worn and pack once`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            val top = obj("trawler_reward_top")
            val legs = obj("trawler_reward_legs")
            player.collectionLog.obtained.clear()
            player.invMap.getOrPut(cacheTypes.invs[invs.bank])[0] = InvObj(hat, 1)
            player.worn[4] = InvObj(top, 1)
            player.inv[0] = InvObj(legs, 1)
            client.clearOutgoing()
            eventBus.publish(SessionStateEvent.Login(player))
            val lines = unlockLines(collect(ticks = 6))
            for (type in listOf(hat, top, legs)) {
                val count = player.collectionLog.obtained[type.id] ?: 0
                assertTrue(count == 1) { "${type.internalName} synced as $count" }
            }
            assertTrue(lines.toSet() == listOf(hat, top, legs).map { line(it) }.toSet() && lines.size == 3) {
                "one line per item expected: $lines"
            }
            // A relog with nothing new: no lines, counts unchanged (raised to owned, never added).
            client.clearOutgoing()
            eventBus.publish(SessionStateEvent.Login(player))
            val again = unlockLines(collect(ticks = 6))
            assertTrue(again.isEmpty()) { "second login re-announced: $again" }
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
            val sent = collect(ticks = 2)
            assertTrue(unlockLines(sent).isEmpty()) { "chat line with popup-only: ${unlockLines(sent)}" }
            assertTrue(toasts(sent) == 1) { "toasts: ${toasts(sent)}" }
        }

    @Test
    fun GameTestState.`the features popup toggle adds the toast to the chat line`() =
        runGameTest(CollectionLogScript::class) {
            val hat = obj("trawler_reward_hat")
            player.setFeature(Feature.CollectionLogPopup, true)
            client.clearOutgoing()
            eventBus.publish(ShopBoughtEvent(player, shopInv(), hat, 1))
            val sent = collect(ticks = 2)
            assertTrue(unlockLines(sent).size == 1 && toasts(sent) == 1) { "lines=${unlockLines(sent)} toasts=${toasts(sent)}" }
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.shopInv(): Inventory = Inventory.create(player.inv.type)

    /**
     * What the client got now and over the next [ticks]: `advance` clears the capture client
     * before every tick, so a check after it only sees the last tick.
     */
    private fun GameTestScope.collect(ticks: Int): List<Any> {
        val sent = ArrayList<Any>(client.outgoingMessages)
        repeat(ticks) {
            advance()
            sent.addAll(client.outgoingMessages)
        }
        return sent
    }

    private fun unlockLines(sent: List<Any>): List<String> =
        sent.filterIsInstance<MessageGame>().map { it.message }.filter { it.startsWith(PREFIX) }

    private fun toasts(sent: List<Any>): Int = sent.filterIsInstance<RunClientScript>().count { it.id == NOTIFICATION_INIT }

    private fun line(type: UnpackedObjType) = "$PREFIX<col=ef1020>${type.name}</col>"

    private companion object {
        const val PREFIX = "New item added to your collection log: "
        const val NOTIFICATION_INIT = 3343
        const val POPUP_ONLY = 2
    }
}
