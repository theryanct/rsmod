package org.rsmod.server.app

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.lang.management.ManagementFactory
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.measureNanoTime
import kotlinx.coroutines.delay
import org.rsmod.api.game.process.CycleTimings
import org.rsmod.game.GameProcess
import org.rsmod.server.services.concurrent.ScheduledListenerService

class GameService @Inject constructor(private val process: GameProcess) : ScheduledListenerService {
    private val logger = InlineLogger()

    /** Before the saving service: the game may still hand it players who were not logged out. */
    override val shutdownStage: Int = -1

    private var excessCycleNanos = 0L
    private var lastSlowWarnNanos = 0L
    private val shutdownSignaled = AtomicBoolean(false)

    override suspend fun run() {
        // After `signalShutdown`, `run` may be invoked one final time - return early to avoid
        // redundant processing.
        if (shutdownSignaled.get()) {
            return
        }
        val elapsedNanos = measureNanoTime { process.cycle() } + excessCycleNanos
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(elapsedNanos)
        val overdue = elapsedMillis > GAME_TICK_INTERVAL
        val sleepTime =
            if (overdue) {
                val elapsedCycleCount = elapsedMillis / GAME_TICK_INTERVAL
                val upcomingCycleDelay = (elapsedCycleCount + 1) * GAME_TICK_INTERVAL
                upcomingCycleDelay - elapsedMillis
            } else {
                GAME_TICK_INTERVAL - elapsedMillis
            }
        if (overdue) {
            logger.error {
                "Cycle took too long (elapsed=${elapsedMillis}ms, sleep=${sleepTime}ms) " +
                    phaseBreakdown(elapsedMillis)
            }
        } else if (elapsedMillis > SLOW_CYCLE_WARN_MS) {
            val now = System.nanoTime()
            if (now - lastSlowWarnNanos >= SLOW_WARN_INTERVAL_NANOS) {
                lastSlowWarnNanos = now
                logger.warn {
                    "Slow cycle (elapsed=${elapsedMillis}ms, sleep=${sleepTime}ms) " +
                        phaseBreakdown(elapsedMillis)
                }
            }
        } else {
            logger.trace { "Cycle took ${elapsedMillis}ms, sleep=${sleepTime}ms" }
        }
        excessCycleNanos = elapsedNanos - TimeUnit.MILLISECONDS.toNanos(elapsedMillis)
        if (++cyclesSinceHeapLine >= HEAP_LINE_CYCLES) {
            cyclesSinceHeapLine = 0
            logHeapLine()
        }
        delay(sleepTime)
    }

    /**
     * "phases: npc=820 playerpost=310 ... outside=40". `outside` is cycle time not spent in any
     * phase: a large value means the game thread was stalled (GC/safepoint or OS paging).
     */
    private fun phaseBreakdown(elapsedMillis: Long): String {
        val outside = (elapsedMillis - CycleTimings.totalMillis()).coerceAtLeast(0)
        return "phases: ${CycleTimings.summary()} outside=$outside"
    }

    private var cyclesSinceHeapLine = 0
    private var lastGcCount = 0L
    private var lastGcMillis = 0L

    /** Every ~5 minutes: heap used/committed/max and GC count/time since the previous line. */
    private fun logHeapLine() {
        val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        var gcCount = 0L
        var gcMillis = 0L
        for (gc in ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += gc.collectionCount.coerceAtLeast(0)
            gcMillis += gc.collectionTime.coerceAtLeast(0)
        }
        val mb = 1024 * 1024
        logger.warn {
            "HEAP used=${heap.used / mb}MB committed=${heap.committed / mb}MB " +
                "max=${heap.max / mb}MB gc+${gcCount - lastGcCount} " +
                "(${gcMillis - lastGcMillis}ms) total gc=$gcCount (${gcMillis}ms)"
        }
        lastGcCount = gcCount
        lastGcMillis = gcMillis
    }

    override fun createExecutor(): ExecutorService {
        val threadFactory = ThreadFactory { runnable ->
            Thread(runnable, GAME_THREAD_NAME).apply { isDaemon = false }
        }
        return Executors.newSingleThreadExecutor(threadFactory)
    }

    override suspend fun setup() {
        // Intentionally call `process.startup` on the game thread instead of in `startup`,
        // which runs on the main application thread.
        process.startup()
    }

    override suspend fun signalStartup() {}

    override suspend fun signalShutdown() {
        shutdownSignaled.set(true)
        process.preShutdown()
    }

    override suspend fun startup() {}

    override suspend fun shutdown() {
        logger.info { "Attempting to shut down game service." }
        try {
            process.shutdown()
            logger.info { "Game service successfully shut down." }
        } catch (t: Throwable) {
            logger.error(t) { "Game service failed to shut down." }
        }
    }

    private companion object {
        private const val GAME_TICK_INTERVAL = 600L
        private const val GAME_THREAD_NAME = "game"
    }
}

/** 500 cycles x 600 ms = 5 minutes between HEAP lines (WARN, so they land in gameplay-problems). */
private const val HEAP_LINE_CYCLES = 500

/** Cycles slower than this (but under the tick) are logged at WARN, at most once per 10 s. */
private const val SLOW_CYCLE_WARN_MS = 50L
private val SLOW_WARN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10)
