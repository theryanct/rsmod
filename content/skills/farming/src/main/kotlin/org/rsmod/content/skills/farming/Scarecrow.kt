package org.rsmod.content.skills.farming

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Making a scarecrow (OSRS Wiki "Hay sack", "Scarecrow"): an empty sack used on a haystack or hay
 * bale becomes a hay sack; the bronze spear and then a watermelon go on it (Farming 23 for either
 * step), the watermelon step giving 25 Farming xp. Placing it is in [Farming] (flower patches).
 * The messages are authored (the Wiki has none).
 */
class Scarecrow @Inject constructor(private val xpMods: XpModifiers) : PluginScript() {
    override fun ScriptContext.startup() {
        for (hay in ScarecrowLocs.hay) onOpLocU(hay, ScarecrowObjs.empty_sack) { fillSack() }
        onOpHeldU(ScarecrowObjs.hay_sack, ScarecrowObjs.bronze_spear) { addSpear() }
        onOpHeldU(ScarecrowObjs.hay_sack_spear, ScarecrowObjs.watermelon) { addWatermelon() }
    }

    private fun ProtectedAccess.fillSack() {
        invDel(inv, ScarecrowObjs.empty_sack)
        invAdd(inv, ScarecrowObjs.hay_sack)
        mes("You fill the sack with straw.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.addSpear() {
        if (!levelOk()) return
        invDel(inv, ScarecrowObjs.bronze_spear)
        invDel(inv, ScarecrowObjs.hay_sack)
        invAdd(inv, ScarecrowObjs.hay_sack_spear)
        mes("You stab the hay sack with the bronze spear.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.addWatermelon() {
        if (!levelOk()) return
        invDel(inv, ScarecrowObjs.watermelon)
        invDel(inv, ScarecrowObjs.hay_sack_spear)
        invAdd(inv, ScarecrowObjs.scarecrow)
        statAdvance(stats.farming, XP * xpMods.get(player, stats.farming))
        mes("You stick the watermelon on top of the spear, finishing your scarecrow.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.levelOk(): Boolean {
        if (player.farmingLvl >= LEVEL) return true
        mes("You need a Farming level of $LEVEL to make a scarecrow.") // Authored (not Wiki).
        return false
    }

    private companion object {
        const val LEVEL = 23
        const val XP = 25.0
    }
}

internal object ScarecrowObjs : ObjReferences() {
    val empty_sack = find("sack_empty")
    val hay_sack = find("scarecrow_torso")
    val hay_sack_spear = find("scarecrow_torso_spear")
    val scarecrow = find("scarecrow_complete")
    val bronze_spear = find("bronze_spear")
    val watermelon = find("watermelon")
}

internal object ScarecrowLocs : LocReferences() {
    /** Wiki "Haystack" / "Hay bale": any haystack and most hay bales fill a sack. */
    val hay =
        listOf(
            find("haystack"), find("haystack2"), find("haystack3"), find("hay_bale"), find("hay_bale_stack"),
            find("hay_bale_thin"), find("hay_bale_stack_thin"),
        )
}
