package org.rsmod.api.player.interact

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.obj.ObjType

/**
 * Worn-item right-click sub-menu picks (rev 243 IF_SUBOP on the equipment tab's slots), by obj: the
 * handler gets the worn slot, the parent op (1-based, as the If3Button op) and the 0-based sub-op
 * index (the client sends it 0-based, as for inventory sub-ops). Return false to fall back to the
 * parent op. Register from a script's startup().
 */
public object WornSubOps {
    private val handlers =
        ConcurrentHashMap<Int, suspend ProtectedAccess.(slot: Int, op: Int, subop: Int) -> Boolean>()

    public fun register(
        obj: ObjType,
        handler: suspend ProtectedAccess.(slot: Int, op: Int, subop: Int) -> Boolean,
    ) {
        handlers[obj.id] = handler
    }

    public fun handler(objId: Int): (suspend ProtectedAccess.(Int, Int, Int) -> Boolean)? =
        handlers[objId]
}
