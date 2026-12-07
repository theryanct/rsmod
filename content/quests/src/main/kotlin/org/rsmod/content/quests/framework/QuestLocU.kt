package org.rsmod.content.quests.framework

import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.events.EventBus
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One obj-on-loc use shared by several quests (one handler per loc+obj key, or startup throws: a
 * gold bar on an anvil is Between a Rock's helmet and Legends' Quest's bowl). Each quest registers
 * with a [wants] predicate; the single binding runs the first handler that wants the player, else
 * the first one registered (its "not yet" line). A key some other script already claimed (not
 * through here) is left alone, as the quests did before.
 */
public object QuestLocU {
    private class Handler(
        val wants: ProtectedAccess.() -> Boolean,
        val use: suspend ProtectedAccess.(LocUEvents.Op) -> Unit,
    )

    private val handlers = HashMap<Long, MutableList<Handler>>()

    /** The bus the state was bound on: each integration-test scope builds its own (see QuestTalk). */
    private var boundBus: EventBus? = null

    @Synchronized
    public fun ScriptContext.register(
        loc: LocType,
        obj: ObjType,
        wants: ProtectedAccess.() -> Boolean,
        use: suspend ProtectedAccess.(LocUEvents.Op) -> Unit,
    ) {
        if (boundBus !== eventBus) {
            boundBus = eventBus
            handlers.clear()
        }
        val key = EventBus.composeLongKey(loc.id, obj.id)
        val list = handlers[key]
        if (list == null) {
            if (eventBus.isClaimed(LocUEvents.Op::class.java, key)) return
            val fresh = mutableListOf<Handler>()
            handlers[key] = fresh
            onOpLocU(loc, obj) { event ->
                val handler = fresh.firstOrNull { it.wants(this) } ?: fresh.first()
                handler.use(this, event)
            }
            fresh += Handler(wants, use)
            return
        }
        list += Handler(wants, use)
    }
}
