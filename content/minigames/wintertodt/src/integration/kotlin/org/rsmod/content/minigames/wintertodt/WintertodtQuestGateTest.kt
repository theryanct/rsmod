package org.rsmod.content.minigames.wintertodt

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj

/**
 * Quest unlock gate on the Wintertodt rejuvenation potion (Druidic Ritual; Ryan 12-08: every quest
 * unlock is locked until the quest is done; unlock_probes.py listed it as never refused in a test).
 * Before the quest: refused with the authored line, nothing mixed. After: a rejuvenation potion.
 */
class WintertodtQuestGateTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`the rejuvenation potion needs druidic ritual`() =
        runInjectedGameTest(Deps::class, null, WintertodtScript::class) { deps ->
            val herb = obj("wint_herb")
            val vial = obj("wint_vial")
            val druid = cacheTypes.varps.values.first { it.internalName == "druidquest" }
            player.clearInv()
            player.inv[0] = InvObj(herb)
            player.inv[1] = InvObj(vial)

            VarPlayerIntMapSetter.set(player, druid, DRUIDIC_RITUAL_COMPLETE - 1)
            client.clearOutgoing()
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, herb, 0, vial, 1) }
            val heard = client.mapOf(MessageGame::message)
            advance(ticks = 2)
            assertTrue(REFUSAL in heard) { "refusal not heard; messages $heard" }
            assertEquals(1, player.count(herb), "herb used before Druidic Ritual")
            assertEquals(0, player.count(obj("wint_potion4")), "potion mixed before Druidic Ritual")

            VarPlayerIntMapSetter.set(player, druid, DRUIDIC_RITUAL_COMPLETE)
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, herb, 0, vial, 1) }
            advance(ticks = 2)
            assertEquals(1, player.count(obj("wint_potion4")), "no potion after Druidic Ritual")
        }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private companion object {
        /** druidquest's complete value (Druidic Ritual). */
        const val DRUIDIC_RITUAL_COMPLETE = 4
        const val REFUSAL = "You need to complete Druidic Ritual to make this; Brew'ma can do it for you."
    }
}
