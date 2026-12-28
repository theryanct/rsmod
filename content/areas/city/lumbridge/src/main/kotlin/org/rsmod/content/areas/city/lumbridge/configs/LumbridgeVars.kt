package org.rsmod.content.areas.city.lumbridge.configs

import org.rsmod.api.player.vars.boolVarBit
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player

internal var Player.clueScrollDisableVessels by boolVarBit(LumbridgeVarBits.vesseled_clues_disabled)

internal object LumbridgeVarBits : VarBitReferences() {
    val vesseled_clues_disabled = find("vesseled_clues_disabled", 56930885826258)
    /** Hans's op3 "Age" is hidden while this is 0 (cache npc 3105, conditional op 3: varbit 16792 in 0..0). */
    val hans_age_checked = find("hans_age_checked")
}
