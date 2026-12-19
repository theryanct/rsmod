package org.rsmod.server.services.util

import java.util.concurrent.TimeUnit

/**
 * A point in real time, [timeoutMillis] from its creation, that several waits share. For stopping
 * the server only: nothing in the game may depend on it.
 */
public class Deadline(timeoutMillis: Long) {
    private val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)

    /** The time left, in milliseconds. Zero or less once the deadline has passed. */
    public fun remainingMillis(): Long = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
}
