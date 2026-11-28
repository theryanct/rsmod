package org.rsmod.content.skills.crafting

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.obj.ObjType

/**
 * Lets another module answer an obj used on a furnace before the jewellery menu opens, without a
 * second binding on the furnaces (Crafting owns furnace + gold bar). E.g. Between a Rock...: a gold
 * bar on a furnace with an ammo mould asks "Do you wish to make a golden cannonball?".
 *
 * Register from a plugin's `startup()`; a hook returns `true` when it handled the use (the first
 * one that does wins), `false` to fall through to the crafting menu.
 */
public object FurnaceHooks {
    private val hooks = CopyOnWriteArrayList<suspend (ProtectedAccess, ObjType) -> Boolean>()

    public fun register(hook: suspend (access: ProtectedAccess, used: ObjType) -> Boolean) {
        hooks += hook
    }

    internal suspend fun ProtectedAccess.handled(obj: ObjType): Boolean {
        for (hook in hooks) {
            if (hook(this, obj)) return true
        }
        return false
    }
}
