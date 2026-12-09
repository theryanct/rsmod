package org.rsmod.content.quests.framework.blocks

import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.events.EventBus
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One item-on-loc binding shared by several quests (one op handler per id: a second
 * `onOpLocU(loc, obj)` crashes the boot). Example: the Moonclan brazier with a tinderbox, lit for
 * Lunar Diplomacy's dream (LD 160) and Dream Mentor's (DM 24).
 *
 * Each quest calls [claim] from its own startup with a predicate. The first claim for a (loc, obj)
 * binds it; a click runs the first claimant (in registration order) whose predicate holds, or
 * "Nothing interesting happens." when none does. Neither quest depends on the other's code, so
 * their branches merge in any order.
 */
public object SharedLocUse {
    private class Claim(
        val owner: String,
        val claims: ProtectedAccess.() -> Boolean,
        val run: suspend ProtectedAccess.(LocUEvents.Op) -> Unit,
    )

    private val claims = HashMap<Long, MutableList<Claim>>()

    /**
     * The event bus the claims were bound on. Each integration-test scope builds its own bus and
     * reruns every startup, so a new bus starts from empty state (QuestTalk's rule). One bus live.
     */
    private var boundBus: EventBus? = null

    /** [owner] names the claimant in errors (the quest or script). */
    @Synchronized
    public fun ScriptContext.claim(
        loc: LocType,
        obj: ObjType,
        owner: String,
        claims: ProtectedAccess.() -> Boolean,
        run: suspend ProtectedAccess.(LocUEvents.Op) -> Unit,
    ) {
        if (boundBus !== eventBus) {
            boundBus = eventBus
            this@SharedLocUse.claims.clear()
        }
        val key = EventBus.composeLongKey(loc.id, obj.id)
        val list = this@SharedLocUse.claims[key]
        if (list != null) {
            check(list.none { it.owner == owner }) { "$owner claims loc ${loc.id} + obj ${obj.id} twice" }
            list += Claim(owner, claims, run)
            return
        }
        val fresh = mutableListOf(Claim(owner, claims, run))
        this@SharedLocUse.claims[key] = fresh
        onOpLocU(loc, obj) { event ->
            val claim = fresh.firstOrNull { it.claims(this) }
            if (claim == null) mes("Nothing interesting happens.") else claim.run(this, event)
        }
    }
}
