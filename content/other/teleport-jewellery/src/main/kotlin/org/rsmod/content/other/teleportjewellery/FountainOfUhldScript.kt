package org.rsmod.content.other.teleportjewellery

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Fountain of Uhld below the Myths' Guild (rsmod-backlog#1578). Wiki "Fountain of Uhld": it charges "the amulet of
 * glory, combat bracelet, and skills necklace in one place"; "Combat bracelets and skills necklaces can be charged while
 * noted; however, amulets of glory cannot be charged while noted"; the ring of wealth can't. Wiki "Amulet of glory",
 * Recharging: using one on the fountain "will charge all the amulets in the player's inventory to 4 charges"; Wiki
 * "Skills necklace" and "Combat bracelet": the Fountain of Uhld gives "four charges". Items already at 4 or more (the
 * Fountain of Rune's 5 and 6) and eternal glory are left as they are. Our choice: one use charges every kind at once.
 * The Wiki says "all" here only for amulets; for the Fountain of Rune it says "Charging a piece of jewellery will
 * charge all applicable jewellery in the player's inventory, as well as those they have equipped, at once" (worn ones
 * are not charged here). The guild's basement is reached only after Dragon
 * Slayer II (the fountain's Wiki requirement), so there is no quest check here. The message is authored: the Wiki gives
 * none.
 */
class FountainOfUhldScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    /** Held obj id -> the obj it becomes (both unnoted, or both noted). */
    private val recharge = HashMap<Int, ObjType>()

    override fun ScriptContext.startup() {
        for (family in FAMILIES) {
            val rows = JewelleryData.items.filter { it.family == family }
            val full = rows.single { it.charges == CHARGES }
            val into = objTypes[full.obj]
            for (row in rows.filter { it.charges in 0 until CHARGES }) {
                val held = objTypes[row.obj]
                recharge[held.id] = into
                if (family in NOTED_OK && held.certlink > 0 && into.certlink > 0) {
                    recharge[held.certlink] = objTypes.getValue(into.certlink)
                }
            }
        }
        for (held in recharge.keys) {
            onOpLocU(UhldLocs.fountain, objTypes.getValue(held)) { rechargeAll() }
        }
    }

    private fun ProtectedAccess.rechargeAll() {
        var charged = 0
        for ((held, into) in recharge) {
            val type = objTypes.getValue(held)
            val count = invTotal(inv, type)
            if (count == 0) continue
            invDel(inv, type, count)
            invAdd(inv, into, count)
            charged += count
        }
        if (charged > 0) mes("You recharge your jewellery in the fountain.") // Authored (the Wiki gives no message).
    }

    private companion object {
        const val CHARGES = 4
        val FAMILIES = listOf("amulet_of_glory", "skills_necklace", "combat_bracelet")
        val NOTED_OK = setOf("skills_necklace", "combat_bracelet")
    }
}

internal object UhldLocs : LocReferences() {
    /** Wiki "Fountain of Uhld": loc 31625. */
    val fountain = find("ds2_guild_fountain")
}
