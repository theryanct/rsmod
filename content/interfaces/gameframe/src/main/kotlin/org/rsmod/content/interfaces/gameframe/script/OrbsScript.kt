package org.rsmod.content.interfaces.gameframe.script

import jakarta.inject.Inject
import org.rsmod.api.player.interact.HeldInteractions
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.poison.isPoisoned
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.game.interact.HeldOp
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Minimap orb buttons nothing handled (unbound-ifbuttons audit):
 * - Hitpoints orb "Cure": drinks a cure from the inventory, as if its Drink op was clicked (so
 *   Herblore's potion effects run). Venom prefers an anti-venom, then an antidote/antipoison
 *   (Herblore: those turn venom into poison); poison takes any of them.
 * - Store: the real button opens Jagex's web store, which a local server doesn't have.
 */
class OrbsScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val held: HeldInteractions,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOverlayButton(OrbComponents.health) { protectedAccess.launch(player) { cure() } }
        onIfOverlayButton(OrbComponents.store) {
            player.mes("The store isn't available on this server.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.cure() {
        if (!player.isPoisoned && !player.isVenomed) return
        val slots = inv.indices.filter { inv[it] != null }
        val venomFirst = player.isVenomed
        val ranked =
            slots
                .mapNotNull { slot -> rank(objTypes[inv[slot]!!], venomFirst)?.let { slot to it } }
                .sortedBy { it.second }
        val (slot, _) =
            ranked.firstOrNull()
                ?: run {
                    mes("You don't have anything to cure yourself with.") // Authored.
                    return
                }
        val type = objTypes[inv[slot]!!]
        val drink = type.iop.indexOfFirst { it.equals("Drink", ignoreCase = true) } + 1
        val op = HeldOp.entries.firstOrNull { it.slot == drink } ?: return
        held.interact(this, inv, slot, op)
    }

    /** Lower is better; null = not a cure. */
    private fun rank(type: UnpackedObjType, venomFirst: Boolean): Int? {
        if (type.iop.none { it.equals("Drink", ignoreCase = true) }) return null
        val name = type.name.lowercase()
        return when {
            "anti-venom" in name || "antivenom" in name -> 0
            "antidote" in name || "antipoison" in name -> if (venomFirst) 1 else 0
            else -> null
        }
    }
}

internal object OrbComponents : ComponentReferences() {
    val health = find("orbs:healthbutton")
    val store = find("orbs:store_button")
}
