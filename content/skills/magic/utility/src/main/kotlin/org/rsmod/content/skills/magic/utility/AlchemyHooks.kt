package org.rsmod.content.skills.magic.utility

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.hook.StartupHooks
import org.rsmod.game.type.obj.ObjType

// Authored: hook object (same shape as TelegrabHooks) for minigames that price alchemy themselves.
/**
 * Lets another module answer Low / High Level Alchemy on particular items without a second binding
 * of the spell buttons (this script owns them). E.g. the Mage Training Arena's Alchemists'
 * Playground: its five arena items pay the room's own coins at the room's current value, and one
 * of them is sometimes free to convert (no runes used).
 *
 * Register from a plugin's `startup()` with [override]. A hook returns `null` for items it doesn't
 * care about, so alchemy everywhere else is unchanged. The first non-null answer wins.
 */
public object AlchemyHooks {
    public sealed interface Answer {
        /** Don't cast; tell the player [message] (no runes used). */
        public data class Refuse(val message: String) : Answer

        /**
         * Cast as normal but pay [count] x [coins] instead of the item's alchemy value. When [free]
         * is true no runes are used (the Magic level is still checked and xp still given).
         */
        public data class Pay(val coins: ObjType, val count: Int, val free: Boolean) : Answer
    }

    private val hooks = StartupHooks<(ProtectedAccess, ObjType, Boolean) -> Answer?>()

    /** [hook] gets the access, the targeted item and whether the spell is High Level Alchemy. */
    public fun override(hook: (access: ProtectedAccess, obj: ObjType, high: Boolean) -> Answer?) {
        hooks += hook
    }

    /**
     * The first hook's answer for [obj], or null to alch as normal. Every way to alch asks this: the spells and the
     * Explorer's ring.
     */
    public fun ProtectedAccess.alchemyAnswer(obj: ObjType, high: Boolean): Answer? {
        for (hook in hooks) {
            val answer = hook(this, obj, high)
            if (answer != null) return answer
        }
        return null
    }
}
