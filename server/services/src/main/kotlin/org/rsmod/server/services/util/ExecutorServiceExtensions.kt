package org.rsmod.server.services.util

import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

public fun ExecutorService.safeShutdown(timeoutSecs: Long = 15) {
    shutdown()
    awaitOrInterrupt(TimeUnit.SECONDS.toMillis(timeoutSecs))
}

/** Waits up to [timeoutMillis] for an executor that was shut down, then interrupts its threads. */
internal fun ExecutorService.awaitOrInterrupt(timeoutMillis: Long) {
    try {
        if (!awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)) {
            shutdownNow()
        }
    } catch (_: InterruptedException) {
        shutdownNow()
        Thread.currentThread().interrupt()
    }
}
