package org.rsmod.content.skills.magic.utility

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.obj.ObjType

// Authored: hook object (same shape as EnchantHooks) for minigames with their own bones.
/**
 * Lets another module add its own bones to Bones to Bananas / Bones to Peaches without a second
 * binding of the spell buttons (this script owns them). E.g. the Mage Training Arena's Creature
 * Graveyard: its four bone types give 1, 2, 3 or 4 fruit each, and the room's fruit only scores
 * there.
 *
 * Register from a plugin's `startup()`:
 * - [fruitPerBone]: return how many fruit one [ObjType] bone becomes, or `null` for objs the hook
 *   doesn't own (the first non-null answer wins; plain bones are always 1 fruit);
 * - [afterCast]: runs after a cast went through, with the fruit made and whether it was peaches.
 */
public object BonesHooks {
    private val counts = CopyOnWriteArrayList<(ObjType) -> Int?>()
    private val casts = CopyOnWriteArrayList<(ProtectedAccess, Int, Boolean) -> Unit>()

    public fun fruitPerBone(hook: (obj: ObjType) -> Int?) {
        counts += hook
    }

    public fun afterCast(hook: (access: ProtectedAccess, fruit: Int, peaches: Boolean) -> Unit) {
        casts += hook
    }

    internal fun fruitFor(obj: ObjType): Int? {
        for (hook in counts) {
            val count = hook(obj)
            if (count != null) return count
        }
        return null
    }

    internal fun ProtectedAccess.castDone(fruit: Int, peaches: Boolean) {
        for (hook in casts) hook(this, fruit, peaches)
    }
}
