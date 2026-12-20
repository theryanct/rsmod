package org.rsmod.game.hook

import java.util.concurrent.CopyOnWriteArrayList

/**
 * A process-wide list that scripts add their hooks to from `startup()`, asked in the order they
 * were added. Use it for every such list in an `object`, never a plain list.
 *
 * A running server fills it once. The in-game tests start many worlds in one process, and each
 * world's scripts add theirs again: in a plain list the earlier worlds' hooks stay, so they answer
 * first, from a world that is gone, and they keep that whole world in memory. The test harness
 * therefore calls [clearAll] before each world's scripts start, and [restoreAll] for the tests that
 * run on the booted test server.
 */
public class StartupHooks<T> : Iterable<T> {
    private val hooks = CopyOnWriteArrayList<T>()

    init {
        all += this
    }

    public operator fun plusAssign(hook: T) {
        hooks += hook
    }

    override fun iterator(): Iterator<T> = hooks.iterator()

    private fun replace(with: List<*>) {
        hooks.clear()
        @Suppress("UNCHECKED_CAST") hooks.addAll(with as List<T>)
    }

    /** What every list held at one moment (test support: the booted test server's hooks). */
    public class Snapshot internal constructor(internal val lists: Map<StartupHooks<*>, List<*>>) {
        /** How many hooks there were, all lists together. */
        public val size: Int
            get() = lists.values.sumOf { it.size }
    }

    public companion object {
        private val all = CopyOnWriteArrayList<StartupHooks<*>>()

        /** Empties every list, for test worlds only: their scripts add theirs again at startup. */
        public fun clearAll() {
            for (list in all) list.replace(emptyList<Any?>())
        }

        public fun snapshotAll(): Snapshot = Snapshot(all.associateWith { it.toList() })

        /** Puts back what [snapshot] held; a list made after it was empty then, so it is emptied. */
        public fun restoreAll(snapshot: Snapshot) {
            for (list in all) list.replace(snapshot.lists[list].orEmpty())
        }
    }
}
