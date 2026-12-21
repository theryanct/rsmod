package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A potion drunk from the backpack during a fight step, as the player clicks it (the inventory's Drink op), for a
 * fightUntil condition that runs every tick (the fight step itself only eats its food). Load it with the playthrough's
 * scripts.
 */
internal class FightSips @Inject constructor(private val eventBus: EventBus, private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@FightSips
    }

    companion object {
        private lateinit var current: FightSips

        /** Drinks a dose of the first of [names] the player carries; false when they carry none. */
        fun drink(player: Player, names: List<String>): Boolean {
            for (name in names) {
                val type = current.objTypes.types.getValue(PlaythroughNames.obj(name))
                val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == type.id } ?: continue
                val op = type.iop.indexOfFirst { it.equals("Drink", true) }
                if (op < 0) error("$name has no Drink op (iops=${type.iop.toList()})")
                current.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, OPS[op]))
                return true
            }
            return false
        }

        /** The inventory's buttons for iops 1-5 (PlaythroughRunner's HELD_BUTTON_OPS). */
        private val OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)
    }
}
