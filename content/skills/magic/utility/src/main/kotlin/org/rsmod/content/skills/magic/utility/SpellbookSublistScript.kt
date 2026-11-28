package org.rsmod.content.skills.magic.utility

import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The standard spellbook's "Jewellery Enchantments" folder (log: `UNHANDLED overlay-button=
 * magic_spellbook:enchant_jewellery` / `back_button`). The client opens and closes the sub-list
 * itself (cs2 magic_spellbook_op sets varbit spellbook_sublist from the folder spell obj's param
 * 1883 and clears it on Back) and also sends the click. The enchant spells inside are
 * MagicUtilityScript's enchant_1..7.
 *
 * The server only updates its own copy, without transmitting: the varp (alternate_spells_2) also
 * holds client-only bits (alchemy_warning_forinventory_disabled, set by cs2 3965) that a server
 * write would wipe. Keeping the copy current means a later server write to that varp (prayer
 * filters) no longer snaps the sub-list shut.
 */
class SpellbookSublistScript : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOverlayButton(SublistComponents.enchant_jewellery) { player.mirrorSublist(JEWELLERY) }
        onIfOverlayButton(SublistComponents.back_button) { player.mirrorSublist(0) }
    }

    private fun Player.mirrorSublist(value: Int) {
        val varbit = SublistVarBits.spellbook_sublist
        val base = varbit.baseVar
        val bits = varbit.bits
        val mask = ((1 shl (bits.last - bits.first + 1)) - 1) shl bits.first
        vars.backing[base.id] = (vars[base] and mask.inv()) or ((value shl bits.first) and mask)
    }

    private companion object {
        /** Param 1883 of the folder spell obj (27089, "Jewellery Enchantments"). */
        const val JEWELLERY = 1
    }
}

internal object SublistComponents : ComponentReferences() {
    val enchant_jewellery = find("magic_spellbook:enchant_jewellery")
    val back_button = find("magic_spellbook:back_button")
}

internal object SublistVarBits : VarBitReferences() {
    val spellbook_sublist = find("spellbook_sublist")
}
