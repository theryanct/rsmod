package org.rsmod.server.services

/**
 * A service that participates in the application's lifecycle, managed by [ServiceManager].
 *
 * The [startup] function is called before the application begins serving work. If any service fails
 * to start, the [ServiceManager] will shut down all services whose [startup] was invoked (even if
 * it failed) and propagate the error.
 *
 * The [shutdown] function is called during application termination or after a failed [startup]. Use
 * this to clean up any resources held or partially initialized by the service.
 *
 * Both functions may suspend to accommodate asynchronous work such as I/O, logging, or thread
 * coordination.
 *
 * _Note: If your [Service] implementation manages its own threads or task scheduling, it is
 * expected to handle any exceptions that may occur within those threads. The [ServiceManager] only
 * provides error handling guarantees for exceptions thrown by [startup] and [shutdown]._
 */
public interface Service {
    /**
     * When this service's [shutdown] runs. Services in a lower stage are stopped first; services in
     * the same stage are stopped together.
     *
     * Anything another service still needs while it stops belongs in a later stage: the game (-1)
     * hands its last players to the saves (0), those are written before the database closes (1), and
     * the game port closes last (2), because a deploy takes a free port to mean that the server is
     * done.
     */
    public val shutdownStage: Int
        get() = 0

    /**
     * Initializes any resources required for the service.
     *
     * This method is executed in a coroutine launched by the **main application thread** during
     * startup. The application will **block** until all services have completed their startup
     * routines.
     *
     * _Exceptions thrown during this phase should **not** be suppressed. They will be caught by the
     * [ServiceManager] and reported to the caller as part of the startup error flow._
     */
    public suspend fun startup()

    /**
     * Cleans up any resources held by the service.
     *
     * This method is called during application shutdown or if [startup] fails partway through. It
     * will always be invoked if [startup] was called, regardless of whether it succeeded.
     *
     * _Exceptions thrown during shutdown will be collected and reported by the [ServiceManager],
     * but will not prevent other services from shutting down._
     */
    public suspend fun shutdown()
}
