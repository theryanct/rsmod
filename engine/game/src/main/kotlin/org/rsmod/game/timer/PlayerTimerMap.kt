package org.rsmod.game.timer

import it.unimi.dsi.fastutil.objects.ObjectIterator
import it.unimi.dsi.fastutil.ints.Int2LongLinkedOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2LongMap
import it.unimi.dsi.fastutil.ints.IntArraySet
import org.rsmod.annotations.InternalApi
import org.rsmod.game.type.timer.TimerType

/**
 * Keyed on the full timer id: custom timers use 65xxx ids, which a short key wrapped (65616 -> 80,
 * 65508 -> -28) so their scripts never ran.
 */
public class PlayerTimerMap(
    private val timers: Int2LongLinkedOpenHashMap = Int2LongLinkedOpenHashMap()
) : Iterable<Int2LongMap.Entry> {
    @InternalApi public val expiredKeysBuffer: IntArraySet = IntArraySet()

    public val isNotEmpty: Boolean
        get() = timers.isNotEmpty()

    public fun remove(timer: TimerType) {
        timers.remove(timer.id)
    }

    @OptIn(InternalApi::class)
    public fun schedule(timer: TimerType, mapClock: Int, interval: Int) {
        put(timer.id, mapClock, interval)
    }

    @InternalApi
    public fun put(timer: Int, mapClock: Int, interval: Int) {
        val expiry = mapClock + interval
        timers[timer] = (expiry.toLong() shl 32) or interval.toLong()
    }

    @InternalApi public fun extractExpiry(packed: Long): Int = (packed shr 32).toInt()

    @InternalApi public fun extractInterval(packed: Long): Int = packed.toInt()

    @InternalApi
    public operator fun get(timerType: Int): Long? {
        val value = timers.get(timerType)
        return value.takeIf { it != timers.defaultReturnValue() }
    }

    override fun iterator(): ObjectIterator<Int2LongMap.Entry> {
        return timers.int2LongEntrySet().fastIterator()
    }

    override fun toString(): String = timers.toString()
}
