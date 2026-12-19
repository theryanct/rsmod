package org.rsmod.server.app

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.server.services.Service
import org.rsmod.server.services.ServiceManager

class GameBootstrap @Inject constructor(services: Set<Service>) {
    private val logger = InlineLogger()
    private val serviceManager = ServiceManager.create(services)

    suspend fun startup() {
        val startupResult = serviceManager.awaitStartup()
        if (startupResult is ServiceManager.StartResult.Error) {
            throw startupResult.throwable
        }
        val runtime = Runtime.getRuntime()
        val shutdownHook = Thread(::shutdown, "ShutdownHook")
        runtime.addShutdownHook(shutdownHook)
        serviceManager.awaitShutdownOrThrow()
        try {
            runtime.removeShutdownHook(shutdownHook)
        } catch (_: IllegalStateException) {
            // Virtual machine is already in the process of shutting down - can safely noop.
        }
    }

    /**
     * Runs in the JVM's shutdown hook. Java exits as soon as this returns, so it waits until every
     * player is saved and the database is closed, also when the main thread does that work.
     */
    private fun shutdown() {
        serviceManager.shutdown()
        serviceManager.awaitShutdownOrThrow()
    }

    private fun ServiceManager.awaitShutdownOrThrow() {
        val result = awaitShutdown()
        if (result is ServiceManager.ShutdownResult.TimedOut) {
            logger.error {
                "SHUTDOWN NOT FINISHED after ${result.limitSecs}s: players may not be saved! " +
                    "(phase=${result.phase}, still stopping=${result.stopping})"
            }
        }
        if (result is ServiceManager.ShutdownResult.Report && result.errors.isNotEmpty()) {
            throw result.errors.first()
        }
    }
}
