package org.rsmod.api.player.events

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess

/**
 * Lets a quest take a boss arena's entry op (content/bosses BossArenaScript) while the quest needs
 * it, without a second handler on the same loc op. Keyed by boss spec key (e.g. "brutus"); the
 * override returns true when it handled the click. Ides of Milk: the pen gate releases the quest
 * bull at BULL_TALK / BULL_TASK; afterwards it is the boss arena's Release.
 */
public object BossEntryOverrides {
    private val overrides = ConcurrentHashMap<String, suspend ProtectedAccess.() -> Boolean>()

    /** Sets (replaces) the override for [key]: one per boss, re-registered on each boot. */
    public operator fun set(key: String, override: suspend ProtectedAccess.() -> Boolean) {
        overrides[key] = override
    }

    /** True when an override for [key] handled the entry click. */
    public suspend fun claim(key: String, access: ProtectedAccess): Boolean =
        overrides[key]?.invoke(access) ?: false
}
