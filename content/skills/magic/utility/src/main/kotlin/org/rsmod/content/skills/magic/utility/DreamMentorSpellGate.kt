package org.rsmod.content.skills.magic.utility

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.varbit.VarBitReferences

/**
 * Dream Mentor's reward (Wiki): "7 new spells added to your Lunar spells book (Monster Examine,
 * Humidify, Hunter Kit, Stat Spy, Dream, Plank Make, Spellbook Swap)". Each is refused until the
 * quest is complete (Ryan 12-08: quest unlocks stay locked, no early access). Stat Spy is not
 * built yet (no handler to gate). Read from the quest varbit, as the Lunar Diplomacy gates are.
 */
public object DreamMentorSpellGate {
    /** Dream Mentor's complete state (specs/dream_mentor.toml). */
    const val COMPLETE: Int = 28

    /** True (and says why) when Dream Mentor isn't complete. */
    public fun ProtectedAccess.dreamMentorLocked(): Boolean {
        if (player.vars[DreamMentorGateVarBits.dream_prog] >= COMPLETE) return false
        mes("You need to complete Dream Mentor to cast this spell.") // Authored (not Wiki).
        return true
    }
}

public object DreamMentorGateVarBits : VarBitReferences() {
    public val dream_prog = find("dream_prog")
}
