package org.rsmod.events

/**
 * Precedence of a keyed/suspend handler (op, event) registration. When two scripts bind the same
 * key, the higher tier wins regardless of boot order; the same tier binding twice is a boot error.
 *
 * The tier is inferred from the registering script's package (see [forPackage]); a script can
 * override it with `PluginScript.tier`.
 */
public enum class HandlerTier {
    /** Generic fallbacks: doors, gates, ladders, drop, take, label/cache-scan binders. */
    GENERIC,
    /** Skill content (`org.rsmod.content.skills`). */
    SKILL,
    /** Everything else: minigames, areas, interfaces, other features, api scripts. */
    FEATURE,
    /** Quest content (`org.rsmod.content.quests`). */
    QUEST;

    public companion object {
        public fun forPackage(packageName: String): HandlerTier =
            when {
                packageName.startsWith("org.rsmod.content.quests") -> QUEST
                packageName.startsWith("org.rsmod.content.skills") -> SKILL
                packageName.startsWith("org.rsmod.content.generic") -> GENERIC
                else -> FEATURE
            }

        public fun forClass(type: Class<*>): HandlerTier = forPackage(type.packageName)
    }
}

/** One key that more than one script bound: who won by tier, who was shadowed. */
public data class TierResolution(
    val eventType: String,
    val key: Long,
    val winnerTier: HandlerTier,
    val winnerOwner: String,
    val shadowedTier: HandlerTier,
    val shadowedOwner: String,
    /** True when the old boot-order rule (first registrant wins) would have picked the other one. */
    val changedByTier: Boolean,
)
