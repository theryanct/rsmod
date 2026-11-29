package org.rsmod.game.timer

import it.unimi.dsi.fastutil.objects.ObjectIterator
import it.unimi.dsi.fastutil.objects.ObjectIterators
import it.unimi.dsi.fastutil.ints.Int2LongLinkedOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2LongMap
import org.rsmod.annotations.InternalApi
import org.rsmod.game.type.timer.TimerType

/** Keyed on the full timer id (see [PlayerTimerMap]). */
public class NpcTimerMap(private var timers: Int2LongLinkedOpenHashMap? = null) :
    Iterable<Int2LongMap.Entry> {
    public val isNotEmpty: Boolean
        get() = timers?.isNotEmpty() == true

    public fun remove(timer: TimerType) {
        timers?.remove(timer.id)
    }

    @OptIn(InternalApi::class)
    public fun schedule(timer: TimerType, interval: Int) {
        put(timer.id, clockCounter = 0, interval = interval)
    }

    @InternalApi
    public fun put(timerType: Int, clockCounter: Int, interval: Int) {
        val timers = getOrCreate()
        timers[timerType] = packValues(clockCounter, interval)
    }

    @OptIn(InternalApi::class)
    private fun getOrCreate(): Int2LongLinkedOpenHashMap {
        val timers = timers ?: Int2LongLinkedOpenHashMap()
        if (this.timers == null) {
            this.timers = timers
        }
        return timers
    }

    @InternalApi public fun extractClockCounter(packed: Long): Int = (packed shr 32).toInt()

    @InternalApi public fun extractInterval(packed: Long): Int = packed.toInt()

    @InternalApi
    public fun packValues(clockCounter: Int, interval: Int): Long {
        return (clockCounter.toLong() shl 32) or interval.toLong()
    }

    @InternalApi
    public operator fun get(timerType: Int): Long? {
        val timers = this.timers ?: return null
        val value = timers.get(timerType)
        return value.takeIf { it != timers.defaultReturnValue() }
    }

    override fun iterator(): ObjectIterator<Int2LongMap.Entry> {
        return timers?.int2LongEntrySet()?.fastIterator() ?: ObjectIterators.emptyIterator()
    }

    override fun toString(): String = timers?.toString() ?: "null"
}
