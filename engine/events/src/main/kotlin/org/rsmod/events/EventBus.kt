package org.rsmod.events

public class EventBus(
    public val unbound: UnboundEventMap = UnboundEventMap(),
    public val keyed: KeyedEventMap = KeyedEventMap(),
    public val suspend: SuspendEventMap = SuspendEventMap(),
) {
    /**
     * Tier + owner applied to keyed/suspend registrations made now. The server (and the test
     * harness) set it around each plugin script's `startup()`; see [registering].
     */
    public var registrationTier: HandlerTier = HandlerTier.FEATURE
        private set

    public var registrationOwner: String = "unknown"
        private set

    private data class Registration(val tier: HandlerTier, val owner: String, val order: Int)

    private val registrations = HashMap<Class<*>, HashMap<Long, Registration>>()
    private var registrationOrder = 0
    private val _resolutions = mutableListOf<TierResolution>()

    /** Every key bound by more than one script, and how the tiers resolved it. */
    public val resolutions: List<TierResolution>
        get() = _resolutions

    /** Runs [block] with registrations attributed to [owner] at [tier]. */
    public inline fun <T> registering(tier: HandlerTier, owner: String, block: () -> T): T {
        val prevTier = registrationTier
        val prevOwner = registrationOwner
        val prevScope = inRegistrationScope
        setRegistrationScope(tier, owner)
        setInRegistrationScope(true)
        try {
            return block()
        } finally {
            setRegistrationScope(prevTier, prevOwner)
            setInRegistrationScope(prevScope)
        }
    }

    /** True while a script's `startup()` runs inside [registering]. */
    public var inRegistrationScope: Boolean = false
        private set

    @PublishedApi
    internal fun setRegistrationScope(tier: HandlerTier, owner: String) {
        registrationTier = tier
        registrationOwner = owner
    }

    @PublishedApi
    internal fun setInRegistrationScope(value: Boolean) {
        inRegistrationScope = value
    }

    /**
     * Registration-time skip guard (replaces `if (contains(...)) skip`): true if [key] is already
     * bound at the current registering script's tier or higher, i.e. registering would either be
     * ignored or be a same-tier duplicate. A lower-tier binding returns false, so the caller
     * registers and overrides it whatever the boot order. Outside a registration scope it is
     * plain [contains].
     */
    public fun <T : SuspendEvent<*>> isClaimed(type: Class<T>, key: Long): Boolean {
        if (!suspend.contains(type, key)) return false
        if (!inRegistrationScope) return true
        val tier = tierOf(type, key) ?: return true
        return tier >= registrationTier
    }

    /**
     * For registrations that also reserve a second key (held-use pairs register (a,b) and reserve
     * (b,a)): removes the binding on [key] if it is below the current registration tier, recording
     * the resolution. Returns true if it was removed.
     */
    public fun <T : SuspendEvent<*>> evictLowerTier(type: Class<T>, key: Long): Boolean {
        if (!inRegistrationScope) return false
        val byKey = registrations[type] ?: return false
        val existing = byKey[key] ?: return false
        if (existing.tier >= registrationTier) return false
        byKey.remove(key)
        suspend.remove(type, key)
        _resolutions +=
            TierResolution(
                eventType = type.name,
                key = key,
                winnerTier = registrationTier,
                winnerOwner = registrationOwner,
                shadowedTier = existing.tier,
                shadowedOwner = existing.owner,
                changedByTier = true,
            )
        return true
    }

    public fun <T : SuspendEvent<*>> isClaimed(type: Class<T>, key: Int): Boolean =
        isClaimed(type, key.toLong())

    /** The tier of the handler bound to [key] for [type], or null if nothing is bound. */
    public fun tierOf(type: Class<*>, key: Long): HandlerTier? = registrations[type]?.get(key)?.tier

    /** The owner (script class) of the handler bound to [key] for [type], or null. */
    public fun ownerOf(type: Class<*>, key: Long): String? = registrations[type]?.get(key)?.owner

    /**
     * Every key bound for [type], with the owner (script class) of its handler. For whole-world
     * sweeps (e.g. world-spawns' WorldBoundNpcSpawnsTest: every op-bound npc is spawned).
     */
    public fun boundKeys(type: Class<*>): Map<Long, String> =
        registrations[type]?.mapValues { it.value.owner } ?: emptyMap()

    /**
     * Decides whether a new registration for ([type], [key]) should be stored. Higher tier
     * replaces, lower tier is ignored (both recorded in [resolutions]); the same tier twice is an
     * error naming both owners (boot fails, so CI fails).
     */
    private fun admit(type: Class<*>, key: Long, alreadyBound: Boolean): Boolean {
        val byKey = registrations.getOrPut(type) { HashMap() }
        val incoming = Registration(registrationTier, registrationOwner, registrationOrder++)
        val existing = byKey[key]
        if (existing == null) {
            if (alreadyBound) {
                // Bound directly through the map (no tier info); keep the old first-wins rule.
                error("Event with id already registered: id=$key, type=${type.simpleName}")
            }
            byKey[key] = incoming
            return true
        }
        if (incoming.tier == existing.tier) {
            error(
                "Event with id already registered at the same tier: id=$key, " +
                    "type=${type.simpleName}, tier=${incoming.tier}, " +
                    "owners=${existing.owner} and ${incoming.owner}"
            )
        }
        val incomingWins = incoming.tier > existing.tier
        val winner = if (incomingWins) incoming else existing
        val loser = if (incomingWins) existing else incoming
        _resolutions +=
            TierResolution(
                eventType = type.name,
                key = key,
                winnerTier = winner.tier,
                winnerOwner = winner.owner,
                shadowedTier = loser.tier,
                shadowedOwner = loser.owner,
                changedByTier = incomingWins,
            )
        if (incomingWins) {
            byKey[key] = incoming
        }
        return incomingWins
    }

    public fun <T : UnboundEvent> publish(event: T): Boolean {
        val actions = unbound[event::class.java] ?: return false
        for (action in actions) {
            action(event)
        }
        return true
    }

    /**
     * Like [publish], but a throwing subscriber does not stop the others: each failure is passed
     * to [onError] (subscriber class name, throwable). For must-complete events such as logout.
     */
    public inline fun <T : UnboundEvent> publishIsolated(
        event: T,
        onError: (String, Throwable) -> Unit,
    ): Boolean {
        val actions = unbound[event::class.java] ?: return false
        for (action in actions) {
            try {
                action(event)
            } catch (t: Exception) {
                onError(action.javaClass.name, t)
            } catch (t: NotImplementedError) {
                onError(action.javaClass.name, t)
            }
        }
        return true
    }

    /**
     * Like [publish], but reports each subscriber's wall time to [timing] (subscriber class name,
     * nanos). For diagnosing slow one-off events such as logins; not for per-tick events.
     */
    public inline fun <T : UnboundEvent> publishTimed(
        event: T,
        timing: (String, Long) -> Unit,
    ): Boolean {
        val actions = unbound[event::class.java] ?: return false
        for (action in actions) {
            val start = System.nanoTime()
            action(event)
            timing(action.javaClass.name, System.nanoTime() - start)
        }
        return true
    }

    public fun <T : UnboundEvent> subscribeUnbound(type: Class<T>, action: T.() -> Unit) {
        unbound.add(type, action)
    }

    public fun <T : KeyedEvent> publish(event: T): Boolean {
        val action = keyed[event::class.java, event.id] ?: return false
        action(event)
        return true
    }

    public fun <T : KeyedEvent> subscribeKeyed(type: Class<T>, id: Long, action: T.() -> Unit) {
        val bound = keyed[type, id] != null
        if (admit(type, id, alreadyBound = bound)) {
            keyed.put(type, id, action)
        }
    }

    public suspend fun <R, T : SuspendEvent<R>> publish(receiver: R, event: T): Boolean {
        val action = suspend[event::class.java, event.id] ?: return false
        action(receiver, event)
        return true
    }

    public fun <R, T : SuspendEvent<R>> subscribeSuspend(
        type: Class<T>,
        id: Long,
        action: suspend R.(T) -> Unit,
    ) {
        val bound = suspend.contains(type, id)
        if (admit(type, id, alreadyBound = bound)) {
            suspend.put(type, id, action)
        }
    }

    public fun <T : SuspendEvent<*>> contains(type: Class<T>, key: Long): Boolean {
        return suspend.contains(type, key)
    }

    public fun <T : SuspendEvent<*>> contains(type: Class<T>, key: Int): Boolean {
        return suspend.contains(type, key.toLong())
    }

    public companion object {
        public fun composeLongKey(high: Int, low: Int): Long {
            return (high.toLong() shl 32) or low.toLong()
        }
    }
}
