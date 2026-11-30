package org.rsmod.game.vars

/**
 * A value written to a varbit (player, npc or con) that does not fit its bit width (2026-11-30: The
 * Golem wrote 4 into a 2-bit varbit and the quest stalled). Live, the script-error recovery logs it
 * as a loud SCRIPT_ERROR without kicking the player; under the integration suite
 * ([STRICT_PROPERTY] = true) the recovery rethrows it so the test fails.
 */
public class VarBitOverflowException(message: String) : IllegalArgumentException(message) {
    public companion object {
        public const val STRICT_PROPERTY: String = "rsmod.strictScriptErrors"

        /** True when script-error recovery must rethrow overflows (set by the integration suite). */
        public val strict: Boolean
            get() = System.getProperty(STRICT_PROPERTY) == "true"

        public fun check(value: Int, maxValue: Long, describe: () -> String) {
            if (value < 0 || value > maxValue) throw VarBitOverflowException(describe())
        }
    }
}
