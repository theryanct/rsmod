package org.rsmod.objtx

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TransactionObjTest {
    /** Any bit set is vars: a full toxic blowpipe's (16,383 scales in bits 18-31) is negative. */
    @Test
    fun `negative vars are vars`() {
        val full = (16383 shl 18) or (16383 shl 4) or 9
        assertTrue(full < 0)
        assertTrue(TransactionObj(1, vars = full).hasVars)
        assertTrue(TransactionObj(1, vars = Int.MIN_VALUE).hasVars)
        assertTrue(TransactionObj(1, vars = 1).hasVars)
        assertFalse(TransactionObj(1, vars = 0).hasVars)
    }
}
