package org.rsmod.api.net.rsprot.handlers

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.buttons.IfSubOp
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.ui.IfOverlaySubOp
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.ui.Component

/**
 * Rev 243 right-click sub-menus (IF_SUBOP): inventory Rub > Burthorpe on a games necklace sends
 * this instead of an If3Button. It had no handler, so the click vanished without a log line
 * (Ryan 2026-11-29 10:08). Every one is logged; overlay ones publish [IfOverlaySubOp].
 */
class IfSubOpHandler
@Inject
constructor(
    private val eventBus: EventBus,
    private val interfaceTypes: InterfaceTypeList,
    private val componentTypes: ComponentTypeList,
    private val objTypes: ObjTypeList,
) : MessageHandler<IfSubOp> {
    override fun handle(player: Player, message: IfSubOp) {
        val packed = Component(message.interfaceId, message.componentId)
        val componentType = componentTypes[packed]
        val interfaceType = interfaceTypes[packed]
        val name = componentType.internalName ?: packed.toString()
        GameplayLog.input(player) {
            "subop button=$name sub=${message.sub} op=${message.op} subop=${message.subop} " +
                "obj=${message.obj}"
        }
        val op = buttonOp(message.op)
        val overlay =
            player.ui.containsOverlay(interfaceType) || player.ui.containsTopLevel(interfaceType)
        if (op == null || !overlay) {
            GameplayLog.unhandled(player) {
                "subop=$name sub=${message.sub} op=${message.op} subop=${message.subop} " +
                    "overlay=$overlay"
            }
            return
        }
        val obj = objTypes[message.obj]
        val event = IfOverlaySubOp(player, componentType, message.sub, obj, op, message.subop)
        if (!eventBus.publish(event)) {
            GameplayLog.unhandled(player) {
                "overlay-subop=$name sub=${message.sub} op=${message.op} subop=${message.subop}"
            }
        }
    }

    private fun buttonOp(op: Int): IfButtonOp? =
        when (op) {
            1 -> IfButtonOp.Op1
            2 -> IfButtonOp.Op2
            3 -> IfButtonOp.Op3
            4 -> IfButtonOp.Op4
            5 -> IfButtonOp.Op5
            6 -> IfButtonOp.Op6
            7 -> IfButtonOp.Op7
            8 -> IfButtonOp.Op8
            9 -> IfButtonOp.Op9
            10 -> IfButtonOp.Op10
            else -> null
        }
}
