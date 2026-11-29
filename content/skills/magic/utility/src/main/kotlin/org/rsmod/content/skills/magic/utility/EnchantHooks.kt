package org.rsmod.content.skills.magic.utility

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.type.obj.ObjType

// Authored: hook object (same shape as AlchemyHooks) for minigames that enchant their own items.
/**
 * Lets another module answer the Lvl-1 .. Lvl-7 Enchant spells on particular items without a
 * second binding of the spell buttons (this script owns them). E.g. the Mage Training Arena's
 * Enchanting Chamber: its shapes and dragonstones become orbs with any enchant level, and the room
 * credits Pizazz Points for each conversion.
 *
 * Register from a plugin's `startup()` with [override]. A hook returns `null` for items it doesn't
 * care about, so enchanting everywhere else is unchanged. The first non-null answer wins.
 */
public object EnchantHooks {
    public sealed interface Answer {
        /** Don't cast; tell the player [message] (no runes used). */
        public data class Refuse(val message: String) : Answer

        /**
         * Cast as normal (level check, runes, visuals, xp) but turn the item into [into]. [onCast]
         * runs only after the cast went through and the item was converted.
         */
        public data class Convert(val into: ObjType, val onCast: (ProtectedAccess) -> Unit = {}) : Answer
    }

    private val hooks = CopyOnWriteArrayList<(ProtectedAccess, ObjType, Int) -> Answer?>()

    /** [hook] gets the access, the targeted item and the spell's enchant level (1..7). */
    public fun override(hook: (access: ProtectedAccess, obj: ObjType, level: Int) -> Answer?) {
        hooks += hook
    }

    internal fun ProtectedAccess.enchantAnswer(obj: ObjType, level: Int): Answer? {
        for (hook in hooks) {
            val answer = hook(this, obj, level)
            if (answer != null) return answer
        }
        return null
    }
}
