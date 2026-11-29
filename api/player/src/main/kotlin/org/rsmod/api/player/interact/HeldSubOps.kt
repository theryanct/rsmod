package org.rsmod.api.player.interact

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.obj.ObjType

/**
 * Inventory right-click sub-menu picks (rev 243 IF_SUBOP on inv_items), by obj: the handler gets
 * the inventory slot and the picked sub-op's label (the obj's isubopN entry). Return false to fall
 * back to the parent op (e.g. the Rub menu). Register from a script's startup().
 */
public object HeldSubOps {
    private val handlers =
        ConcurrentHashMap<Int, suspend ProtectedAccess.(slot: Int, label: String) -> Boolean>()

    public fun register(
        obj: ObjType,
        handler: suspend ProtectedAccess.(slot: Int, label: String) -> Boolean,
    ) {
        handlers[obj.id] = handler
    }

    public fun handler(objId: Int): (suspend ProtectedAccess.(Int, String) -> Boolean)? =
        handlers[objId]
}
