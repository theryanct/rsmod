package org.rsmod.events

public class EventBus(
    public val unbound: UnboundEventMap = UnboundEventMap(),
    public val keyed: KeyedEventMap = KeyedEventMap(),
    public val suspend: SuspendEventMap = SuspendEventMap(),
) {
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
        val previous = keyed.putIfAbsent(type, id, action)
        if (previous != null) {
            error("Event with id already registered: id=$id, type=${type.simpleName}")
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
        val previous = suspend.putIfAbsent(type, id, action)
        if (previous != null) {
            error("Event with id already registered: id=$id, type=$type")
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
