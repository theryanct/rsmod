package org.rsmod.content.quests.framework

import jakarta.inject.Inject
import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.events.EventBus
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * What a Search of an Arceuus Library bookcase finds. Several quests hunt for books there (Bear
 * Your Soul's Journey of Souls, The Depths of Despair's Varlamore Envoy) and a loc op can only
 * have one handler, so [ArceuusLibraryShelves] owns the op and asks every registered handler, the
 * highest [register] priority first; the first that returns `true` handled the search.
 *
 * The list is per game (event bus), as QuestTalk's: this object outlives an integration test scope,
 * and a previous scope's handlers (a forced library layout, a quest's shelf) must not answer the
 * next scope's searches.
 */
public object ArceuusShelves {
    /** A book only a quest stage's own shelf holds (checked first). */
    public const val TARGETED: Int = 10

    /** A random find from any shelf (checked last). */
    public const val FALLBACK: Int = 0

    private class Entry(val priority: Int, val handler: suspend ProtectedAccess.(BoundLocInfo) -> Boolean)

    private val handlers = CopyOnWriteArrayList<Entry>()

    /** The event bus [handlers] were registered on (see the class comment). */
    private var boundBus: EventBus? = null

    @Synchronized
    internal fun ScriptContext.sameGame() {
        if (boundBus === eventBus) return
        boundBus = eventBus
        handlers.clear()
    }

    /** Register from a plugin's `startup()`; runs after the search delay. */
    public fun ScriptContext.register(priority: Int, handler: suspend ProtectedAccess.(BoundLocInfo) -> Boolean) {
        sameGame()
        handlers += Entry(priority, handler)
    }

    /** @return `true` if some handler found something on [shelf]. */
    internal suspend fun search(access: ProtectedAccess, shelf: BoundLocInfo): Boolean {
        for (entry in handlers.sortedByDescending { it.priority }) {
            if (entry.handler.invoke(access, shelf)) return true
        }
        return false
    }
}

/** Binds "Search" on every Arceuus Library bookcase (`archeuus_library_bookcase*`). */
public class ArceuusLibraryShelves @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        with(ArceuusShelves) { sameGame() }
        var shelves = 0
        for (type in locTypes.values) {
            if (!type.internalName.orEmpty().startsWith(LIBRARY_BOOKCASE)) continue
            if (onLocOpLabel(locTypes, type, "Search") { search(it) }) shelves++
        }
        check(shelves > 0) { "ArceuusLibraryShelves: no Arceuus Library bookcases found" }
    }

    private suspend fun ProtectedAccess.search(shelf: BoundLocInfo) {
        arriveDelay()
        // RuneLite's Kourend Library plugin keys a search on this anim and the empty-shelf message.
        anim(ArceuusShelfSeqs.search)
        spam("You search the bookcase...") // Authored (not Wiki).
        delay(2)
        if (!ArceuusShelves.search(this, shelf)) {
            mes("You don't find anything useful here.")
        }
    }

    private companion object {
        const val LIBRARY_BOOKCASE = "archeuus_library_bookcase"
    }
}

internal object ArceuusShelfSeqs : SeqReferences() {
    val search = find("human_pickuptable")
}
