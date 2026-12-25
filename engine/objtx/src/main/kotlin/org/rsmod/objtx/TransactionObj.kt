package org.rsmod.objtx

public data class TransactionObj(
    public val id: Int,
    public val count: Int = 1,
    public val vars: Int = 0,
) {
    /** Any bit: vars with the top bit set are negative (a toxic blowpipe with 8,192 or more scales). */
    public val hasVars: Boolean
        get() = vars != 0
}
