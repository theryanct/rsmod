package org.rsmod.content.interfaces.bank.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.interfaces.bank.bankCapacity
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * No bank space limit (Ryan 12-07): login gives every character the whole bank inv (the most the
 * client's bank layer shows), so deposits go past the old 800 and stop only at the inv's size.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BankCapacityTest {
    @Test
    fun GameTestState.`deposits go past 800 up to the full bank`() =
        runGameTest(BankInvScript::class) {
            val bank = openBank(player)
            assertEquals(bank.size, player.bankCapacity, "capacity is the whole bank inv")
            check(bank.size > 800) { "bank inv is only ${bank.size}" }

            val objs = bankable(bank.size + 2)
            // 900 slots used: the old members' cap was 800.
            for (slot in 0 until 900) bank[slot] = InvObj(objs[slot], 1)
            player.bankTabSizeMain = 900
            player.clearInv()
            player.inv[0] = InvObj(objs[900], 1)
            player.ifButton(bank_components.side_inventory, comsub = 0, op = SIDE_INV_DEPOSIT_1)
            advance()
            assertNull(player.inv[0], "deposited past 800")
            assertEquals(901, bank.occupiedSpace())

            // Fill to one short of the inv size: the last slot still takes a deposit.
            for (slot in 901 until bank.size - 1) bank[slot] = InvObj(objs[slot], 1)
            player.bankTabSizeMain = bank.size - 1
            player.inv[0] = InvObj(objs[bank.size - 1], 1)
            player.ifButton(bank_components.side_inventory, comsub = 0, op = SIDE_INV_DEPOSIT_1)
            advance()
            assertNull(player.inv[0], "the last slot filled")
            assertEquals(bank.size, bank.occupiedSpace())

            // Full: the real maximum is the bank inv size.
            player.inv[0] = InvObj(objs[bank.size], 1)
            player.ifButton(bank_components.side_inventory, comsub = 0, op = SIDE_INV_DEPOSIT_1)
            advance()
            assertEquals(InvObj(objs[bank.size], 1), player.inv[0], "a full bank refuses")
        }

    /** [count] distinct objs a bank keeps as they are (no notes, placeholders or dummies). */
    private fun GameTestState.bankable(count: Int): List<UnpackedObjType> {
        val all = cacheTypes.objs.values.toList()
        // Templates are "none" as 0 or -1 depending on the codec path: accept both.
        val objs =
            all.filter {
                    !it.isCert &&
                        !it.isPlaceholder &&
                        it.certtemplate <= 0 &&
                        it.placeholdertemplate <= 0 &&
                        it.dummyitem <= 0
                }
                .take(count)
        val certs = all.count { it.isCert }
        val placeholders = all.count { it.isPlaceholder }
        check(objs.size == count) {
            "only ${objs.size} bankable objs of ${all.size} ($certs certs, $placeholders placeholders)"
        }
        return objs
    }
}
