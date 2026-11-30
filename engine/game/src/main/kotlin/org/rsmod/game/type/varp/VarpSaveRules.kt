package org.rsmod.game.type.varp

import java.util.concurrent.ConcurrentHashMap

/**
 * Perm varps that must not be saved anyway: client pointers whose value only means something in
 * the session that set it, e.g. `follower_npc` (447), the npc slot of the player's follower. A
 * saved slot would point at whatever npc holds that slot after the next login. The owner sets
 * them again at login.
 *
 * A runtime rule instead of a cache edit (cf. NpcWanderRules): editing the varp types would
 * change their identity hashes.
 */
public object VarpSaveRules {
    /** Cache Perm varps that are client pointers (by internal name, so no startup order). */
    private val clientPointers: Set<String> = setOf("follower_npc")

    private val notSaved: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** Never save varp [id] (content with its own client pointer varp). */
    public fun neverSave(id: Int) {
        notSaved += id
    }

    /** True when [type] is saved on logout (and restored at login). */
    public fun isSaved(type: VarpType): Boolean =
        type.scope == VarpLifetime.Perm && type.id !in notSaved && type.internalName !in clientPointers
}
