package org.rsmod.server.services

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * On a stop request two threads call [ServiceManager.awaitShutdown]: the main thread, which waits
 * there for the server's whole life, and the JVM's shutdown hook. Java exits as soon as the hook
 * returns, so neither may return while a service is still saving.
 */
@Timeout(60)
class ServiceManagerShutdownTest {
    @Test
    fun `a thread that comes second waits until the services are stopped`() = secondCallersWait(1)

    @Test
    fun `every later caller waits until the services are stopped`() = secondCallersWait(3)

    /**
     * Forces the bad order without timing: the first caller is already inside the service's shutdown
     * before the others call, and the service only finishes once each of them has either returned
     * (the bug) or is parked (the fix).
     */
    private fun secondCallersWait(callers: Int) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val saver =
            object : TestService() {
                override suspend fun shutdown() {
                    entered.countDown()
                    release.await()
                    finished.set(true)
                }
            }
        val manager = ServiceManager.create(setOf(saver))

        val finishedAtReturn = Collections.synchronizedList(mutableListOf<Boolean>())
        fun stop() =
            thread(isDaemon = true) {
                manager.shutdown()
                manager.awaitShutdown()
                finishedAtReturn += finished.get()
            }

        val threads = mutableListOf(stop())
        try {
            assertTrue(entered.await(WAIT_SECS, TimeUnit.SECONDS), "the first caller stops services")
            repeat(callers) { threads += stop() }
            threads.drop(1).forEach(::awaitParkedOrDone)
        } finally {
            release.countDown()
        }
        threads.forEach { it.join(TimeUnit.SECONDS.toMillis(WAIT_SECS)) }

        assertEquals(
            List(callers + 1) { true },
            finishedAtReturn.toList(),
            "had the service finished when each caller returned?",
        )
    }

    @Test
    fun `the database closes after every save and the network after the database`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        // Suspends halfway, as a save that is retried does: the other services get a turn.
        val saver = RecordingService("saved", stage = 0, events) { yield() }
        val database = RecordingService("database closed", stage = 1, events)
        val network = RecordingService("network closed", stage = 2, events)
        val orders =
            listOf(
                linkedSetOf<Service>(saver, database, network),
                linkedSetOf<Service>(network, database, saver),
                linkedSetOf<Service>(database, saver, network),
            )
        for (services in orders) {
            events.clear()
            val manager = ServiceManager.create(services)
            manager.shutdown()
            manager.awaitShutdown()
            assertEquals(listOf("saved", "database closed", "network closed"), events.toList())
        }
    }

    @Test
    fun `a service that fails to stop does not keep the database open`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val saver = RecordingService("saved", stage = 0, events) { error("expected by the test") }
        val database = RecordingService("database closed", stage = 1, events)
        val manager = ServiceManager.create(linkedSetOf<Service>(saver, database))
        manager.shutdown()
        val result = manager.awaitShutdown()
        assertEquals(listOf("database closed"), events.toList())
        assertTrue(result is ServiceManager.ShutdownResult.Report, "got $result")
    }

    @Test
    fun `a service that never stops holds nobody longer than the limit`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stuck =
            object : TestService() {
                override suspend fun shutdown() {
                    entered.countDown()
                    release.await()
                }
            }
        val manager = ServiceManager.create(setOf(stuck))
        manager.shutdown()
        var first: ServiceManager.ShutdownResult? = null
        val firstCaller = thread(isDaemon = true) { first = manager.awaitShutdown(limitSecs = 1) }
        try {
            assertTrue(entered.await(WAIT_SECS, TimeUnit.SECONDS), "the first caller stops services")
            val second = manager.awaitShutdown(limitSecs = 1)
            firstCaller.join(TimeUnit.SECONDS.toMillis(WAIT_SECS))

            assertTrue(first is ServiceManager.ShutdownResult.TimedOut, "first got $first")
            assertTrue(second is ServiceManager.ShutdownResult.TimedOut, "second got $second")
            val timedOut = second as ServiceManager.ShutdownResult.TimedOut
            assertEquals("services", timedOut.phase)
            assertEquals(1, timedOut.stopping.size, "services named: ${timedOut.stopping}")
        } finally {
            release.countDown()
        }
    }

    private fun awaitParkedOrDone(thread: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECS)
        while (thread.state !in PARKED_OR_DONE) {
            check(System.nanoTime() < deadline) { "still ${thread.state}" }
            Thread.onSpinWait()
        }
    }

    private abstract class TestService : Service {
        override suspend fun startup() {}
    }

    private class RecordingService(
        private val event: String,
        stage: Int,
        private val events: MutableList<String>,
        private val before: suspend () -> Unit = {},
    ) : TestService() {
        override val shutdownStage: Int = stage

        override suspend fun shutdown() {
            before()
            events += event
        }
    }

    private companion object {
        const val WAIT_SECS = 30L

        val PARKED_OR_DONE =
            setOf(Thread.State.WAITING, Thread.State.TIMED_WAITING, Thread.State.TERMINATED)
    }
}
