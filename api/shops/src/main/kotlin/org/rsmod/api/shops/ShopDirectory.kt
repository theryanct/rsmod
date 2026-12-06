package org.rsmod.api.shops

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess

/**
 * Shops by their Wiki store title, so a dialogue's "opens=<store>" can open a shop another module
 * defines (e.g. Dusuri's "Of course." opens the generated Dusuri's Star Shop). Shop modules
 * register on startup (a re-boot replaces the entry).
 */
public object ShopDirectory {
    private val openers = ConcurrentHashMap<String, ProtectedAccess.() -> Unit>()

    public fun register(title: String, opener: ProtectedAccess.() -> Unit) {
        openers[title] = opener
    }

    /** Opens the shop titled [title] for this player; false when no module registered it. */
    public fun open(access: ProtectedAccess, title: String): Boolean {
        val opener = openers[title] ?: return false
        access.opener()
        return true
    }
}
