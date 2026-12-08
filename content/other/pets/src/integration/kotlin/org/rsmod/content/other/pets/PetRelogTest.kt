package org.rsmod.content.other.pets

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * A follower still knows its owner after a relog onto another slot (Ratcatchers' playthrough: after
 * the runner's mid-sequence relog, Chase on the player's own cat said "This is not your pet.").
 * Followers are kept per [org.rsmod.game.entity.Player.userId], which a relog keeps; the slot uid
 * changes.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PetRelogTest {
    @Test
    fun GameTestState.`a cat let out before a new-slot relog is still the player's own`() =
        runGameTest(Pets::class) {
            openSquare()
            val cat = PetFormObjs.byName.getValue("growncatobject_brown").id
            player.inv[0] = InvObj(objTypes.getValue(cat))
            player.withProtectedAccess { opHeld5(0) }
            advance(ticks = 2)
            assertTrue(cats().size == 1) { "No cat let out: ${cats()}" }

            // The userId path, not the petKey fallback: set here and kept by the relog (real logins
            // set it in AccountLoadResponseHook.createPlayer, before SessionStateEvent.Login).
            val userId = player.userId
            assertEquals(userId, player.petKey)
            relog(newSlot = true)
            advance(ticks = 2)
            assertEquals(userId, player.userId)
            assertEquals(userId, player.petKey)
            val after = cats()
            assertTrue(after.size == 1) { "Expected one cat after the relog, found ${after.map { it.coords }}" }

            player.opNpc3(after.single())
            advance(ticks = 3)
            assertMessageNotSent("This is not your pet.")
        }

    private fun GameTestScope.openSquare() {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(START.translate(dx, dz))
        player.teleport(START)
        player.clearInv()
        advance(ticks = 2)
    }

    private fun GameTestScope.cats(): List<Npc> =
        npcRepo.findAll(ZoneKey.from(player.coords), 2).filter { it.id == BROWN_CAT_NPC }.toList()

    private companion object {
        /** An open map square with no cache map data (as CallFollowerTest). */
        val START = CoordGrid(0, 100, 100, 32, 32)
        const val BROWN_CAT_NPC = 1621
    }
}
