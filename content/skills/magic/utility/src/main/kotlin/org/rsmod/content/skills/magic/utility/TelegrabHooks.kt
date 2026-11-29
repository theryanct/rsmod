package org.rsmod.content.skills.magic.utility

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.obj.Obj

/**
 * Lets another module answer Telekinetic Grab on a particular ground item without a second
 * `OpObjTEvent` listener (this script owns the spell). E.g. The Giant Dwarf: grabbing Dromund's
 * right boot after the boots are done says "You don't need this boot.", and a grabbed boot pairs
 * with the left one into the exquisite boots.
 *
 * Register from a plugin's `startup()`:
 * - [veto]: runs before the cast (no runes used); return `true` when it handled the grab itself
 *   (the first that does wins), `false` to let the spell go ahead;
 * - [taken]: runs after the item was taken into the inventory.
 */
public object TelegrabHooks {
    private val vetoes = CopyOnWriteArrayList<suspend (ProtectedAccess, Obj) -> Boolean>()
    private val takens = CopyOnWriteArrayList<suspend (ProtectedAccess, Obj) -> Unit>()

    public fun veto(hook: suspend (access: ProtectedAccess, obj: Obj) -> Boolean) {
        vetoes += hook
    }

    public fun taken(hook: suspend (access: ProtectedAccess, obj: Obj) -> Unit) {
        takens += hook
    }

    internal suspend fun ProtectedAccess.vetoed(obj: Obj): Boolean {
        for (hook in vetoes) {
            if (hook(this, obj)) return true
        }
        return false
    }

    internal suspend fun ProtectedAccess.afterTaken(obj: Obj) {
        for (hook in takens) hook(this, obj)
    }
}
