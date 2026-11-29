package org.rsmod.content.travel.fairyrings

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.map.CoordGrid

/**
 * Hooks for content that changes where a fairy ring code leads (Fairytale II: the code sequence
 * AIR, DLR, DJQ, AJS leads to the Fairy Resistance Hideout). Every dialled code goes through the
 * listeners, codes without a destination (DJQ) included, before the ring checks its destination.
 */
public object FairyRingHooks {
    private val listeners = ConcurrentHashMap<String, (ProtectedAccess, String, CoordGrid?) -> CoordGrid?>()

    /**
     * Adds (or, on a re-boot, replaces) [owner]'s listener. It gets the dialled code (e.g. "AJS")
     * and the ring's own destination (null when the code leads nowhere), and returns a different
     * destination to send the player there instead, or null to keep the ring's own.
     */
    public fun register(owner: String, listener: (ProtectedAccess, String, CoordGrid?) -> CoordGrid?) {
        listeners[owner] = listener
    }

    /** The first listener's override for [code], or null (every listener sees every dial). */
    internal fun ProtectedAccess.dialled(code: String, destination: CoordGrid?): CoordGrid? {
        var override: CoordGrid? = null
        for (listener in listeners.values) {
            val result = listener(this, code, destination)
            if (override == null) override = result
        }
        return override
    }
}
