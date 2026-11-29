package org.rsmod.api.net.rsprot.player

import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.ui.UserInterfaceMap

internal object InterfaceEvents {
    fun isEnabled(
        ui: UserInterfaceMap,
        component: UnpackedComponentType,
        comsub: Int,
        event: IfEvent,
    ): Boolean {
        val verifyStaticEvents = comsub == -1
        return if (verifyStaticEvents) {
            // A plain (non-list) button can also be enabled by the server: if_setevents with the
            // range -1..-1 (Dwarf Cannon's toolkit has no static events; every click was dropped).
            // (ComponentEventMap stores -1..-1 as 0..MAX, so look it up at sub 0.)
            component.hasEvent(event) || ui.hasEvent(component, 0, event)
        } else {
            ui.hasEvent(component, comsub, event)
        }
    }
}
