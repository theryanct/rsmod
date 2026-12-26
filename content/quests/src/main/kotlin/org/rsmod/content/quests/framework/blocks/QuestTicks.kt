package org.rsmod.content.quests.framework.blocks

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.events.EventBus

/**
 * The quest framework's every-tick work (a hazard's throws and landings, a spawn's tending), stepped once a cycle from
 * the cycle's start, as the Hunllef's floor is. It listens from the moment it is made (a script's startup, through
 * whoever injects it), so it needs no script of its own in a test's list.
 *
 * Not on the world queue: a pass of it also runs what is added while it runs, so two loops that each re-add themselves
 * with `add(1)` keep adding behind each other and the tick never ends.
 *
 * - Each job runs once a cycle from the cycle after it is added, until it returns false.
 * - A job added or ended while the others run is safe: a new one waits for its own next cycle.
 * - One that throws is logged and ends; the others, and the cycle, go on.
 */
@Singleton
public class QuestTicks @Inject constructor(eventBus: EventBus) {
    private val logger = InlineLogger()
    private val jobs = ArrayList<() -> Boolean>()

    init {
        eventBus.subscribeUnbound(GameLifecycle.StartCycle::class.java) { cycle() }
        live = this
    }

    /** Runs [action] once each cycle, from the next one, until it returns false. */
    public fun add(action: () -> Boolean) {
        jobs += action
    }

    /** How many are still running (tests). */
    public val size: Int
        get() = jobs.size

    private fun cycle() {
        if (jobs.isEmpty()) return
        // A copy: a job may add others (not run until the next cycle's) or end itself.
        for (job in jobs.toList()) {
            val again =
                try {
                    job()
                } catch (t: Exception) {
                    logger.error(t) { "quest tick failed: $t" }
                    false
                }
            if (!again) jobs.remove(job)
        }
    }

    public companion object {
        /** Tests: the world's. */
        @Volatile public var live: QuestTicks? = null
    }
}
