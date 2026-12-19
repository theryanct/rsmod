package org.rsmod.server.services

import com.github.michaelbull.logging.InlineLogger
import java.util.Queue
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.rsmod.server.services.concurrent.ScheduledListenerService
import org.rsmod.server.services.concurrent.ScheduledService
import org.rsmod.server.services.util.awaitOrInterrupt
import org.rsmod.server.services.util.safeShutdown

/**
 * Manages the lifecycle of a collection of [Service] and [ScheduledService] instances.
 *
 * [ServiceManager] is responsible for orchestrating the startup, scheduling, and graceful shutdown
 * of all registered services. It provides error handling, service failure propagation, and resource
 * cleanup guarantees during shutdown.
 *
 * Services are started in parallel when [awaitStartup] is invoked. If any service fails during
 * startup, all previously initialized services will be shut down in parallel, and the error will be
 * returned to the caller.
 *
 * Scheduled services implement [ScheduledService] and are scheduled on dedicated [ExecutorService]
 * instances returned by each implementation's [ScheduledService.createExecutor]. These executors
 * are owned and shut down by the manager.
 *
 * To trigger shutdown, call [shutdown], which will unblock [awaitShutdown] and begin shutting down
 * all services. Errors during scheduled service execution are automatically caught and will also
 * initiate the shutdown of all services.
 *
 * @see [Service]
 * @see [ScheduledService]
 */
public class ServiceManager
private constructor(
    private val services: List<Service>,
    private val listeners: List<ListenerService>,
    private val scheduled: List<ScheduledService>,
    private val scheduledListeners: List<ScheduledListenerService>,
) {
    private val logger = InlineLogger()

    private val activeExecutors = mutableListOf<ExecutorService>()
    private val activeScopes = mutableMapOf<ScheduledService, CoroutineScope>()
    private val scheduledErrors = ConcurrentLinkedQueue<Throwable>()

    private val shutdownLatch = CountDownLatch(1)
    private val shutdownRequest = AtomicBoolean(false)
    private val shutdownInProgress = AtomicBoolean(false)
    private val shutdownComplete = CountDownLatch(1)
    private val stoppingServices = ConcurrentLinkedQueue<Service>()

    @Volatile private var shutdownPhase = "not started"

    /**
     * Starts all registered [Service] and [ScheduledService] instances.
     *
     * This method blocks the current thread until startup has either:
     * - Completed successfully, in which case it returns [StartResult.Healthy], or
     * - Failed during service startup, scheduled service initialization, startup signaling, or
     *   service scheduling, in which case it returns an appropriate [StartResult.Error].
     *
     * Services are started concurrently using coroutines. If any service throws during its
     * [Service.startup] call, all previously started services will be shut down to ensure proper
     * cleanup. Any failure during shutdown will be captured and reported as part of
     * [StartResult.Error.Lingering].
     *
     * If all services start successfully, [ScheduledService] instances will be scheduled on their
     * dedicated [ExecutorService] instances as returned by [ScheduledService.createExecutor]. These
     * executors are managed and shut down automatically by the manager.
     *
     * @return [StartResult] indicating whether startup completed successfully or failed.
     */
    public suspend fun awaitStartup(): StartResult {
        val started = ConcurrentLinkedQueue<Service>()

        suspend fun safeShutdownResult(t: Throwable): StartResult.Error {
            val startedCopy = started.toList()
            val shutdownJobs = supervisorScope { startedCopy.map { stopService(it, started) } }
            val shutdownResult =
                try {
                    shutdownJobs.awaitAll()
                    StartResult.Error.Clean(t)
                } catch (shutdownEx: Throwable) {
                    StartResult.Error.Lingering(t, shutdownEx, started)
                }
            return shutdownResult
        }

        // Start all core services.
        val startupJobs = supervisorScope { services.map { startService(it, started) } }
        try {
            startupJobs.awaitAll()
        } catch (t: Throwable) {
            val shutdownResult = safeShutdownResult(t)
            return shutdownResult
        }

        // Send the startup signal to all standard listener services.
        val listenerSignals = supervisorScope { listeners.map { signalStartup(it) } }
        try {
            listenerSignals.awaitAll()
        } catch (t: Throwable) {
            val shutdownResult = safeShutdownResult(t)
            return shutdownResult
        }

        // Create and cache executor services and coroutine scopes for scheduled services.
        val tmpExecutors = mutableListOf<ExecutorService>()
        try {
            for (service in scheduled) {
                val executor = service.createExecutor()
                tmpExecutors += executor
                cacheCoroutineScope(service, executor)
            }
            activeExecutors += tmpExecutors
        } catch (t: Throwable) {
            tmpExecutors.forEach(::safeShutdown)
            val shutdownResult = safeShutdownResult(t)
            return shutdownResult
        }

        // Send the startup signal to all scheduled listener services.
        val scheduledSignals = supervisorScope { scheduledListeners.map { signalStartup(it) } }
        try {
            scheduledSignals.awaitAll()
        } catch (t: Throwable) {
            activeExecutors.forEach(::safeShutdown)
            val shutdownResult = safeShutdownResult(t)
            return shutdownResult
        }

        // Finally, schedule the main `run` loops for scheduled services.
        try {
            for (service in scheduled) {
                scheduleService(service)
            }
        } catch (t: Throwable) {
            activeExecutors.forEach(::safeShutdown)
            val shutdownResult = safeShutdownResult(t)
            return shutdownResult
        }

        return StartResult.Healthy
    }

    /**
     * Blocks the current thread until a shutdown signal is received via [shutdown].
     *
     * Once triggered, this method will:
     * - Cancel all active [ScheduledService] coroutine jobs.
     * - Shut down all [ScheduledService] executors.
     * - Send the shutdown signal to [ScheduledListenerService] and [ListenerService].
     * - Call [Service.shutdown] on all registered services, one [Service.shutdownStage] after the
     *   other.
     *
     * If any service throws an exception during its shutdown calls, the error will be captured and
     * returned as part of the resulting [ShutdownResult.Report].
     *
     * The work is done once, on its own thread, whoever asks first. **No caller returns before it is
     * done**: on a stop request the JVM's shutdown hook and the main thread both call this method, and
     * Java exits as soon as the hook returns, saved or not. The first caller gets the outcome, later
     * ones [ShutdownResult.AlreadyShutDown]. If the work takes longer than [limitSecs], every caller
     * gets [ShutdownResult.TimedOut] instead, so that a stuck service cannot block an exit for ever.
     *
     * @param signalTimeoutSecs the maximum time to wait for active listener services to acknowledge
     *   a shutdown signal. This phase allows services to perform immediate preparations (e.g., a
     *   game service fast-forwarding player processing before disconnecting players, allowing a
     *   player-saving service to persist their data).
     * @param cleanupTimeoutSecs the maximum time to wait for active [ScheduledService] coroutine
     *   jobs to be canceled and their executors to be shut down.
     * @param shutdownTimeoutSecs the maximum time to wait for all registered services to complete
     *   their [Service.shutdown] logic. Later stages get at least [MIN_STAGE_MILLIS] each.
     * @param limitSecs the maximum time one caller waits. It must be longer than the three phases
     *   together, and shorter than the time whoever stops the process allows before killing it.
     * @return [ShutdownResult] representing the outcome of the shutdown process.
     */
    public fun awaitShutdown(
        signalTimeoutSecs: Int = 30,
        cleanupTimeoutSecs: Int = 30,
        shutdownTimeoutSecs: Int = 30,
        limitSecs: Int = 105,
    ): ShutdownResult {
        shutdownLatch.await()

        val firstCaller = shutdownInProgress.compareAndSet(false, true)
        if (firstCaller) {
            val work = {
                try {
                    logNewErrors("before the shutdown", 0)
                    shutdownPhase("signal") { signalShutdown(signalTimeoutSecs * 1000L) }
                    shutdownPhase("cleanup") { cleanupThreads(cleanupTimeoutSecs * 1000L) }
                    shutdownPhase("services") { shutdownServices(shutdownTimeoutSecs * 1000L) }
                } finally {
                    shutdownComplete.countDown()
                }
            }
            try {
                thread(name = SHUTDOWN_THREAD_NAME, isDaemon = true, block = work)
            } catch (t: Throwable) {
                // No new thread (out of memory): without the time limit is better than not at all.
                logger.error(t) { "Could not start the shutdown thread." }
                work()
            }
        }

        if (!shutdownComplete.await(limitSecs.toLong(), TimeUnit.SECONDS)) {
            val stopping = stoppingServices.map { it.javaClass.simpleName }
            return ShutdownResult.TimedOut(limitSecs, shutdownPhase, stopping)
        }
        if (!firstCaller) {
            return ShutdownResult.AlreadyShutDown
        }

        val errors = scheduledErrors
        return if (errors.isNotEmpty()) {
            ShutdownResult.Report(errors)
        } else {
            ShutdownResult.Clean
        }
    }

    /**
     * Initiates the shutdown process for all services.
     *
     * This method signals the manager to begin shutting down. It unblocks any thread waiting on
     * [awaitShutdown] and triggers the cleanup process, which includes:
     * - Canceling active coroutine jobs.
     * - Shutting down executor services.
     * - Shutting down all registered services.
     *
     * If shutdown has already been requested, subsequent calls to this method will no-op.
     *
     * This method is safe to call multiple times, but shutdown will only be performed once.
     */
    public fun shutdown() {
        val requestShutdown = shutdownRequest.compareAndSet(false, true)
        if (requestShutdown) {
            shutdownLatch.countDown()
        }
    }

    /** Runs one phase. Its errors are logged here: Java may exit before a caller can report them. */
    private fun shutdownPhase(name: String, block: () -> Unit) {
        shutdownPhase = name
        val errorsBefore = scheduledErrors.size
        try {
            block()
        } catch (t: Throwable) {
            scheduledErrors += t
        }
        logNewErrors(name, errorsBefore)
    }

    private fun logNewErrors(phase: String, errorsBefore: Int) {
        for (error in scheduledErrors.drop(errorsBefore)) {
            val stopping = stoppingServices.map { it.javaClass.simpleName }
            logger.error(error) {
                "SHUTDOWN ERROR, players may not be saved! (phase=$phase, still stopping=$stopping)"
            }
        }
    }

    private fun CoroutineScope.startService(service: Service, started: Queue<Service>) = async {
        started.add(service)
        service.startup()
    }

    private fun CoroutineScope.stopService(service: Service, started: Queue<Service>) = async {
        service.shutdown()
        started.remove(service)
    }

    private fun CoroutineScope.signalStartup(service: ListenerService) = async {
        service.signalStartup()
    }

    private fun cacheCoroutineScope(service: ScheduledService, executor: ExecutorService) {
        val coroutineScope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        activeScopes[service] = coroutineScope
    }

    private fun signalStartup(service: ScheduledListenerService): Deferred<Unit> {
        val coroutineScope = activeScopes.getValue(service)
        return coroutineScope.async { service.signalStartup() }
    }

    private fun scheduleService(service: ScheduledService) {
        val coroutineScope = activeScopes.getValue(service)
        coroutineScope.launch {
            try {
                service.setup()
                while (isActive && !shutdownRequest.get()) {
                    service.run()
                }
            } catch (_: CleanupException) {
                // Noop - This is a controlled shutdown signal.
            } catch (t: Throwable) {
                scheduledErrors += t
                shutdown()
            }
        }
    }

    private fun signalShutdown(timeoutMillis: Long) = runBlocking {
        try {
            withTimeout(timeoutMillis) {
                supervisorScope {
                    try {
                        signalListenerShutdown()
                    } catch (t: Throwable) {
                        scheduledErrors += t
                    }
                    try {
                        signalScheduledShutdown()
                    } catch (t: Throwable) {
                        scheduledErrors += t
                    }
                }
            }
        } catch (t: TimeoutCancellationException) {
            scheduledErrors += t
        }
    }

    private suspend fun CoroutineScope.signalListenerShutdown() {
        val signalJobs = listeners.map { service -> async { service.signalShutdown() } }
        signalJobs.awaitAll()
    }

    private suspend fun signalScheduledShutdown() {
        val signalJobs =
            scheduledListeners.map { service ->
                val serviceScope = activeScopes.getValue(service)
                serviceScope.async { service.signalShutdown() }
            }
        signalJobs.awaitAll()
    }

    private fun cleanupThreads(timeoutMillis: Long) = runBlocking {
        val activeScopes = activeScopes.values
        val activeJobs = activeScopes.mapNotNull { it.coroutineContext[Job] }.filter(Job::isActive)
        activeJobs.forEach(::safeCancel)
        // One deadline for all executors and jobs together, so that this phase ends in time.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        fun remainingMillis() = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        activeExecutors.forEach(ExecutorService::shutdown)
        for (executor in activeExecutors) {
            executor.awaitOrInterrupt(remainingMillis().coerceIn(0, EXECUTOR_TIMEOUT_MILLIS))
        }
        try {
            withTimeout(remainingMillis().coerceAtLeast(1)) { activeJobs.joinAll() }
        } catch (t: TimeoutCancellationException) {
            scheduledErrors += t
        }
    }

    private fun shutdownServices(timeoutMillis: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val stages = services.groupBy(Service::shutdownStage).toSortedMap()
        for (stage in stages.values) {
            val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            shutdownStage(stage, remaining.coerceAtLeast(MIN_STAGE_MILLIS))
        }
    }

    private fun shutdownStage(stage: List<Service>, timeoutMillis: Long) = runBlocking {
        stoppingServices += stage
        try {
            withTimeout(timeoutMillis) {
                supervisorScope {
                    try {
                        val shutdownJobs = stage.map { service ->
                            async {
                                try {
                                    service.shutdown()
                                } finally {
                                    // Stays listed when it was cut off by the timeout.
                                    if (isActive) stoppingServices.remove(service)
                                }
                            }
                        }
                        shutdownJobs.awaitAll()
                    } catch (t: Throwable) {
                        scheduledErrors += t
                    }
                }
            }
        } catch (t: TimeoutCancellationException) {
            scheduledErrors += t
        }
    }

    private fun safeCancel(job: Job) {
        job.cancel(CleanupException())
    }

    private fun safeShutdown(executor: ExecutorService, timeoutSecs: Long = 15L) {
        executor.safeShutdown(timeoutSecs)
    }

    public sealed class StartResult {
        public data object Healthy : StartResult()

        public sealed class Error : StartResult() {
            public abstract val throwable: Throwable

            public data class Clean(override val throwable: Throwable) : Error()

            public data class Lingering(
                override val throwable: Throwable,
                val shutdownEx: Throwable,
                val pending: Collection<Service>,
            ) : Error()
        }
    }

    public sealed class ShutdownResult {
        public data object Clean : ShutdownResult()

        public data object AlreadyShutDown : ShutdownResult()

        public data class Report(val errors: Collection<Throwable>) : ShutdownResult()

        /**
         * The shutdown was still going on after [limitSecs]: in [phase], with [stopping] the services
         * that had not stopped. Players may not have been saved.
         */
        public data class TimedOut(
            val limitSecs: Int,
            val phase: String,
            val stopping: List<String>,
        ) : ShutdownResult()
    }

    private class CleanupException : CancellationException("Coroutine cancelled by ServiceManager")

    public companion object {
        private const val SHUTDOWN_THREAD_NAME = "ServiceShutdown"

        /** The longest wait for one executor's thread before it is interrupted. */
        private const val EXECUTOR_TIMEOUT_MILLIS = 15_000L

        /** What a [Service.shutdownStage] gets even when the stages before it used up the time. */
        private const val MIN_STAGE_MILLIS = 3_000L

        /**
         * Creates a new [ServiceManager] with the provided set of [Service] instances.
         *
         * @param services the complete set of services to manage. May include both regular and
         *   scheduled services.
         * @return a configured [ServiceManager] instance ready for startup and shutdown
         *   orchestration.
         */
        public fun create(services: Set<Service>): ServiceManager {
            val listeners = services.filterIsInstance<ListenerService>()
            val scheduled = services.filterIsInstance<ScheduledService>()
            val scheduledListeners = services.filterIsInstance<ScheduledListenerService>()
            return ServiceManager(services.toList(), listeners, scheduled, scheduledListeners)
        }
    }
}
