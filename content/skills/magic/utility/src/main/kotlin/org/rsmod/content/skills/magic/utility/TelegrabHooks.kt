package org.rsmod.content.skills.magic.utility

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Npc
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
 *
 * Authored: npcs. Telekinetic Grab on an npc does nothing unless a module owns that npc with
 * [npc]. E.g. the Mage Training Arena's Maze Guardian statue, which slides towards the caster.
 * The owner's `refuse` runs before the cast (no runes used; return `true` when it said why
 * nothing happens); `grabbed` runs once the cast went through (runes used, xp given), after the
 * projectile lands. The first owner wins.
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

    // Authored: Telekinetic Grab on npcs (see the class doc).
    public class NpcGrab
    internal constructor(
        internal val owns: (Npc) -> Boolean,
        internal val refuse: suspend (ProtectedAccess, Npc) -> Boolean,
        internal val grabbed: suspend (ProtectedAccess, Npc) -> Unit,
    )

    private val npcGrabs = CopyOnWriteArrayList<NpcGrab>()

    public fun npc(
        owns: (npc: Npc) -> Boolean,
        refuse: suspend (access: ProtectedAccess, npc: Npc) -> Boolean = { _, _ -> false },
        grabbed: suspend (access: ProtectedAccess, npc: Npc) -> Unit,
    ) {
        npcGrabs += NpcGrab(owns, refuse, grabbed)
    }

    internal fun npcOwner(npc: Npc): NpcGrab? = npcGrabs.firstOrNull { it.owns(npc) }
}
