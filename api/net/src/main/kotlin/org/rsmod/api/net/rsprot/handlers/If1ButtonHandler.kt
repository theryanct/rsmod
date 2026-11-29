package org.rsmod.api.net.rsprot.handlers

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.buttons.If1Button
import org.rsmod.annotations.InternalApi
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.ui.ifCloseInputDialog
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.ui.Component

/**
 * Old-style (if1, buttontype 1) interface buttons, e.g. the tanner's interface 324: the packet
 * carries only the component, no slot/op/obj, and if1 components have no if3 event flags. They
 * dispatch as the same [IfOverlayButton] / [IfModalButton] events (comsub -1, op1), so existing
 * onIfOverlayButton / onIfModalButton binds work. Unbound clicks log UNHANDLED. (Before this,
 * If1Button had no listener and every if1 click vanished: skilling's tanning report.)
 */
class If1ButtonHandler
@Inject
constructor(
    private val eventBus: EventBus,
    private val interfaceTypes: InterfaceTypeList,
    private val componentTypes: ComponentTypeList,
    private val protectedAccess: ProtectedAccessLauncher,
) : MessageHandler<If1Button> {
    @OptIn(InternalApi::class)
    override fun handle(player: Player, message: If1Button) {
        val packed = Component(message.interfaceId, message.componentId)
        val componentType = componentTypes[packed]
        val interfaceType = interfaceTypes[packed]
        val name = componentType.internalName ?: packed.toString()
        GameplayLog.input(player) { "if1-button=$name" }

        if (player.ui.containsOverlay(interfaceType) || player.ui.containsTopLevel(interfaceType)) {
            val event = IfOverlayButton(player, componentType, -1, null, IfButtonOp.Op1)
            if (!eventBus.publish(event)) {
                GameplayLog.unhandled(player) { "if1-overlay-button=$name" }
            }
            return
        }

        if (player.ui.containsModal(interfaceType)) {
            val event = IfModalButton(componentType, -1, null, IfButtonOp.Op1)
            player.ifCloseInputDialog()
            if (player.isModalButtonProtected) {
                GameplayLog.refused(player) {
                    "if1-modal-button=$name delayed=${player.isDelayed}"
                }
                return
            }
            protectedAccess.launchLenient(player) {
                if (!eventBus.publish(this, event)) {
                    GameplayLog.unhandled(player) { "if1-modal-button=$name" }
                }
            }
            return
        }
        GameplayLog.unhandled(player) { "if1-button=$name (interface not open)" }
    }
}
