package org.rsmod.api.game.process

/**
 * Wall time of each [GameCycle] phase in the most recent cycle (written and read on the game
 * thread only; no allocation per tick). `GameService` appends [summary] to its slow-cycle lines so
 * a spike names the phase that caused it. A spike whose phases sum far below the cycle time was
 * spent outside the phases (GC/safepoint or the OS paging the process).
 */
public object CycleTimings {
    public val PHASES: Array<String> =
        arrayOf(
            "start", // GameLifecycle.StartCycle listeners (control files, autosave queueing)
            "world",
            "npcpre",
            "shuffle",
            "input",
            "route",
            "npc",
            "controller",
            "players",
            "logout",
            "login",
            "late", // GameLifecycle.LateCycle listeners
            "worldpost", // npc post-tick, entity lifecycle
            "playerpost", // player post-tick + npc/player info encoding
            "end", // GameLifecycle.EndCycle listeners
        )

    internal val nanos: LongArray = LongArray(PHASES.size)

    /** Sum of all phases in ms. */
    public fun totalMillis(): Long = nanos.sum() / 1_000_000

    /** e.g. "npc=820 playerpost=310 players=90" (phases >= 1 ms, largest first). */
    public fun summary(): String {
        val order = PHASES.indices.sortedByDescending { nanos[it] }
        return buildString {
            for (i in order) {
                val ms = nanos[i] / 1_000_000
                if (ms < 1) break
                if (isNotEmpty()) append(' ')
                append(PHASES[i]).append('=').append(ms)
            }
            if (isEmpty()) append("all<1")
        }
    }
}
