package org.rsmod.api.player.dig

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.protect.ProtectedAccess

/**
 * What happens when a player digs (spade "Dig", and any other dig trigger): every registered
 * handler is asked in turn, and the first that returns `true` handled the dig at the player's
 * position. Quests (via `QuestDigSpots`) and clue scrolls register here.
 */
public object DigSpots {
    private val handlers = CopyOnWriteArrayList<suspend ProtectedAccess.() -> Boolean>()

    /** Register from a plugin's `startup()`; runs after the dig animation. */
    public fun register(handler: suspend ProtectedAccess.() -> Boolean) {
        handlers += handler
    }

    /**
     * Forgets every handler. For test worlds only: the registry is process-wide, so a world built
     * after another in the same JVM would otherwise ask the earlier worlds' scripts first, and
     * they act on THEIR repositories (Pirate's Treasure's dig put the Gardener into a dead
     * world's npc list, invisible to the live one). A running server registers once.
     */
    public fun clear() {
        handlers.clear()
    }

    /** @return `true` if some handler dug something up here. */
    public suspend fun dig(access: ProtectedAccess): Boolean =
        handlers.any { handler -> handler(access) }
}
