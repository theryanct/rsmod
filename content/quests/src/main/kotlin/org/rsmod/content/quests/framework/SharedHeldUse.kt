package org.rsmod.content.quests.framework

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldU
import org.rsmod.events.EventBus
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One item-on-item pair used by more than one quest (a second `onOpHeldU` for the same pair throws
 * at startup): knife on bread is Below Ice Mountain's steak sandwich and Recipe for Disaster's
 * breadcrumbs. The pair is bound once; on use, the first registration whose `claims` holds runs,
 * else the pair's fallback (the registration without `claims`; at most one).
 */
public object SharedHeldUse {
    private class Use(val claims: (ProtectedAccess.() -> Boolean)?, val run: suspend ProtectedAccess.() -> Unit)

    private val uses = HashMap<Long, MutableList<Use>>()

    /** The event bus the uses were bound on: a new game (each test scope) starts empty, as QuestTalk. */
    private var boundBus: EventBus? = null

    @Synchronized
    private fun ScriptContext.sameGame() {
        if (boundBus === eventBus) return
        boundBus = eventBus
        uses.clear()
    }

    private fun key(a: ObjType, b: ObjType): Long {
        val lo = minOf(a.id, b.id)
        val hi = maxOf(a.id, b.id)
        return (hi.toLong() shl 32) or lo.toLong()
    }

    public fun ScriptContext.register(
        a: ObjType,
        b: ObjType,
        claims: (ProtectedAccess.() -> Boolean)? = null,
        run: suspend ProtectedAccess.() -> Unit,
    ) {
        sameGame()
        val key = key(a, b)
        val list = uses[key]
        if (list == null) {
            uses[key] = ArrayList()
            onOpHeldU(a, b) { dispatch(key) }
        } else {
            require(claims != null || list.none { it.claims == null }) { "Two fallbacks for held use $a on $b" }
        }
        uses.getValue(key) += Use(claims, run)
    }

    private suspend fun ProtectedAccess.dispatch(key: Long) {
        val list = uses[key] ?: return
        val use = list.firstOrNull { it.claims?.invoke(this) == true } ?: list.firstOrNull { it.claims == null } ?: return
        use.run(this)
    }
}
