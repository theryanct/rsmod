package org.rsmod.content.interfaces.bank.scripts

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.content.interfaces.bank.bankCapacity
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * A bank booth's "Deposit-box" op (Wiki "Bank booth": the Deadman Mode booths) opens the same
 * deposit box as a deposit box loc, and its deposit-inventory button banks the items. The Grand
 * Exchange booth form with the op (exchange_bank_wall_bank_3ops) is placed directly: it is the
 * child the GE booth multiloc shows under deadman_mode. Without the bind, op4 opens nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DepositBoxBoothTest {
    @Test
    fun GameTestState.`a booth's deposit-box op deposits the inventory`() =
        runGameTest(DepositBoxScript::class) {
            val booth = cacheTypes.locs.types.values.first { it.internalName == "exchange_bank_wall_bank_3ops" }
            val op = booth.op.indexOfFirst { it.equals("Deposit-box", ignoreCase = true) } + 1
            assertTrue(op == 4) { "GE booth: Deposit-box op slot $op" }
            val start = CoordGrid(0, 50, 50, 21, 18)
            allocZoneCollision(start)
            player.teleport(start)
            val loc = placeMapLoc(start.translateX(2), booth)
            val bank = bank(player)
            // bank_capacity is set by the bank's login/open path, which this test doesn't run: at 0 the
            // deposit's invMoveInv divides by zero (BankCapacityTest: capacity is the whole bank inv).
            player.bankCapacity = bank.size
            val logs = cacheTypes.objs.values.first { it.internalName == "logs" }
            player.clearInv()
            player.inv[0] = InvObj(logs, 1)
            player.opLoc4(loc)
            advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = 10) { "no deposit box opened" }
            player.ifButton(DepositBoxTestComponents.deposit_inv)
            advance()
            assertTrue(player.inv[0] == null) { "logs not deposited: ${player.inv[0]}" }
            assertTrue(bank.any { it?.id == logs.id }) { "logs not in the bank" }
        }
}

/** The deposit box's buttons (DepositBoxScript's own refs are internal to main). */
object DepositBoxTestComponents : ComponentReferences() {
    val deposit_inv = find("bank_depositbox:deposit_inv")
}
