package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.forceDisconnect
import org.rsmod.api.player.queueDeath
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Bananas and peaches are ordinary items that the Creature Graveyard also hands out. Logging out
 * anywhere else must not touch a player's own fruit (rsmod-backlog#1257), and the room's fruit must
 * not leave the room by any route.
 *
 * [assertLeavingSaves] goes through the real logout (PlayerLogoutProcess) and reads the save back;
 * `relog()` publishes the logout event itself, so it can log out in the very tick a player leaves.
 */
class MtaGraveyardLogoutTest {
    @Test
    fun GameTestState.`logging out elsewhere keeps your own fruit`() =
        elsewhere { it.manualLogout = true }

    @Test
    fun GameTestState.`a lost connection elsewhere keeps your own fruit`() =
        elsewhere { it.clientDisconnected.set(true) }

    @Test
    fun GameTestState.`a server shutdown elsewhere keeps your own fruit`() =
        elsewhere { it.pendingShutdown = true }

    @Test
    fun GameTestState.`a kick elsewhere keeps your own fruit`() = elsewhere { it.forceDisconnect() }

    @Test
    fun GameTestState.`fruit picked up after leaving the room is yours`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            player.teleport(LOBBY)
            advance(ticks = 2)
            assertFruit(player, 0)
            giveFruit()
            assertLeavingSaves(fruit = 1) { it.manualLogout = true }
        }

    @Test
    fun GameTestState.`logging out just after leaving the room takes its fruit`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            player.teleport(LOBBY)
            assertLeavingSaves(fruit = 0) { it.manualLogout = true }
        }

    /** An open chat holds up the room's own pass, so the fruit is still held cycles after leaving. */
    @Test
    fun GameTestState.`logging out while the room still has to take its fruit takes it`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            player.teleport(LOBBY)
            player.withProtectedAccess { mesbox("Still talking.") }
            advance(ticks = 3)
            assertFruit(player, 1)
            assertLeavingSaves(fruit = 0) { it.manualLogout = true }
        }

    @Test
    fun GameTestState.`logging out elsewhere pays owed runes and keeps your own fruit`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            allocZoneCollision(LOBBY)
            player.teleport(LOBBY)
            player.clearInv()
            giveFruit()
            player.setVarBit(cacheTypes.varbits.getValue(OWED_RUNES_VARBIT), 3)
            advance(ticks = 2)
            val saved = assertLeavingSaves(fruit = 1) { it.manualLogout = true }
            assertEquals(3, RUNES.sumOf { held(saved, it) })
            assertEquals(0, saved.vars[cacheTypes.varbits.getValue(OWED_RUNES_VARBIT)])
        }

    @Test
    fun GameTestState.`a relog in the tick you leave the room takes its fruit`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            player.teleport(LOBBY)
            relog()
            assertEquals(LOBBY, player.coords)
            assertFruit(player, 0)
        }

    @Test
    fun GameTestState.`a lost connection inside keeps the fruit in the room`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            val saved = assertLeavingSaves(fruit = 1) { it.clientDisconnected.set(true) }
            assertEquals(ROOM, saved.coords)
        }

    @Test
    fun GameTestState.`walking out after a relog inside takes the fruit`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoomWithFruit()
            relog()
            assertEquals(ROOM, player.coords)
            assertFruit(player, 1)
            advance(ticks = 1)
            player.teleport(LOBBY)
            advance(ticks = 2)
            assertFruit(player, 0)
        }

    @Test
    fun GameTestState.`dying in the room takes its fruit`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class, PlayerDeathScript::class) {
            enterRoomWithFruit()
            player.setCurrentLevel(stats.hitpoints, 0)
            player.queueDeath()
            advanceUntil({ player.coords.level != ROOM.level }, timeoutTicks = 20) { "never respawned" }
            advance(ticks = 5)
            assertFruit(player, 0)
        }

    private fun GameTestState.elsewhere(how: (Player) -> Unit) =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            allocZoneCollision(LOBBY)
            player.teleport(LOBBY)
            player.clearInv()
            giveFruit()
            advance(ticks = 2)
            assertLeavingSaves(fruit = 1, how)
        }

    /** Leaves the game by [how]; the save must hold [fruit] bananas and as many peaches. */
    private fun GameTestScope.assertLeavingSaves(fruit: Int, how: (Player) -> Unit): Player {
        val leaving = player
        how(leaving)
        advanceUntil({ leaving.loggingOut }, timeoutTicks = LOGOUT_TICKS) {
            "never logged out in $LOGOUT_TICKS ticks"
        }
        // This test's own save and load: the logout handlers have all run by now.
        characterDatabase.save(leaving)
        val saved = characterDatabase.load()
        assertFruit(saved, fruit)
        return saved
    }

    private fun GameTestScope.assertFruit(of: Player, count: Int) {
        for (name in FRUIT) {
            val held = held(of, name)
            assertTrue(held == count) { "$name: $held held, expected $count" }
        }
    }

    /** Counted over every inventory: a loaded character's `inv` isn't set until it logs in. */
    private fun GameTestScope.held(of: Player, name: String): Int {
        val type = obj(name)
        return of.invMap.values.sumOf { inv -> inv.objs.sumOf { if (it?.id == type.id) it.count else 0 } }
    }

    private fun GameTestScope.enterRoomWithFruit() {
        allocZoneCollision(ROOM)
        allocZoneCollision(LOBBY)
        player.teleport(ROOM)
        player.clearInv()
        player.setBaseLevel(stats.hitpoints, 50)
        player.setCurrentLevel(stats.hitpoints, 50)
        advance(ticks = 1)
        giveFruit()
    }

    private fun GameTestScope.giveFruit() {
        for ((slot, name) in FRUIT.withIndex()) player.inv[slot] = InvObj(obj(name), 1)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private companion object {
        val FRUIT = listOf("banana", "peach")
        val RUNES = listOf("waterrune", "earthrune", "naturerune", "deathrune", "bloodrune")

        /** magictraining_grave_bone1count: the low bits of the runes the room still owes. */
        const val OWED_RUNES_VARBIT = 1500

        /** In the Creature Graveyard (level 1), as MtaGraveyardTest. */
        val ROOM = CoordGrid(3363, 9636, 1)

        /** In front of the Graveyard portal in the lobby. */
        val LOBBY = CoordGrid(3365, 3318, 0)

        /**
         * A lost connection logs out after a 16 tick grace period. In the room the falling bones'
         * hits hold that up (each blocks logging out for 16 ticks), for at most 100 more.
         */
        const val LOGOUT_TICKS = 130
    }
}
