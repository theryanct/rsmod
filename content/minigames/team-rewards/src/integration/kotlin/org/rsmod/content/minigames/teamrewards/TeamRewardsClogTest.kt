package org.rsmod.content.minigames.teamrewards

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Ryan (12-07, P1) at the LMS free shop: Deadman's chest, legs and cape didn't unlock in the
 * collection log (the shop sold `deadman_*`; the LMS page counts the `br_deadman_*` objs), and the
 * golden godsword special attacks weren't sold or unlockable.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TeamRewardsClogTest {
    @Test
    fun `the shops sell what the collection log pages count`() {
        val items = rewardItems()
        for (name in LOGGED) assertTrue(name in items) { "rewards.tsv is missing $name" }
        for (name in listOf("deadman_body", "deadman_legs", "deadman_cape")) {
            assertTrue(name !in items) { "rewards.tsv still sells $name (not on the LMS page)" }
        }
    }

    @Test
    fun GameTestState.`a Deadman's chest buy logs the LMS piece`() =
        runGameTest(TeamRewardsScript::class, CollectionLogScript::class) {
            val body = obj("br_deadman_body")
            player.collectionLog.obtained.clear()
            eventBus.publish(ShopBoughtEvent(player, shopInv(), body, 1))
            advance()
            assertEquals(1, player.collectionLog.obtained[24189]) { "log: ${player.collectionLog.obtained}" }
        }

    @Test
    fun GameTestState.`a golden spec buy unlocks the varbit, takes the obj back and logs it`() =
        runGameTest(TeamRewardsScript::class, CollectionLogScript::class) {
            val varbit = cacheTypes.varbits.types.values.first { it.internalName == "bh_unlocks_ags_spec" }
            for ((name, bit) in GOLDEN) {
                val type = obj(name)
                val flag = cacheTypes.varbits.types.values.first { it.internalName == bit }
                player.collectionLog.obtained.clear()
                player.inv[0] = InvObj(type, 1)
                eventBus.publish(ShopBoughtEvent(player, shopInv(), type, 1))
                advance()
                assertEquals(1, player.vars[flag]) { "$bit not set" }
                assertTrue(player.inv.objs.none { it?.id == type.id }) { "$name left in the pack: ${player.inv.objs.toList()}" }
                assertEquals(1, player.collectionLog.obtained[type.id]) { "$name not logged: ${player.collectionLog.obtained}" }
            }
            // A second buy: still taken back, the unlock stays.
            val ags = obj("bh_ags_spec")
            player.inv[0] = InvObj(ags, 1)
            eventBus.publish(ShopBoughtEvent(player, shopInv(), ags, 1))
            advance()
            assertEquals(1, player.vars[varbit])
            assertTrue(player.inv.objs.none { it?.id == ags.id }) { "second buy left in the pack" }
        }

    private fun rewardItems(): Set<String> {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream(RESOURCE)) { "$RESOURCE not on the classpath" }
        return stream.bufferedReader().readLines()
            .map { it.split('\t') }
            .filter { it.size >= 2 && it[0] == "item" }
            .mapTo(HashSet()) { it[1].trim() }
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType =
        objTypes.values.first { it.internalName == name }

    private fun GameTestScope.shopInv(): Inventory = Inventory.create(player.inv.type)

    private companion object {
        const val RESOURCE = "org/rsmod/content/minigames/teamrewards/rewards.tsv"
        val GOLDEN =
            listOf(
                "bh_ags_spec" to "bh_unlocks_ags_spec",
                "bh_bgs_spec" to "bh_unlocks_bgs_spec",
                "bh_sgs_spec" to "bh_unlocks_sgs_spec",
                "bh_zgs_spec" to "bh_unlocks_zgs_spec",
            )
        val LOGGED =
            listOf("br_deadman_body", "br_deadman_legs", "br_deadman_cape", "soul_cape_blue") + GOLDEN.map { it.first }
    }
}
