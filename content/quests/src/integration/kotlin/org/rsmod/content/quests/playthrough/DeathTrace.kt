package org.rsmod.content.quests.playthrough

import org.rsmod.api.player.stat.hitpoints
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.map.CoordGrid

/**
 * What a fight's test player died of, for the failure only: the hits queued on [player] (the tick they land, damage, type,
 * source, the player's tile as it was queued and as it landed, health after) and the eat or drink clicks (what, health,
 * whether anything took the click, the dose or bite gone and the health a tick on). [install] chains onto [CombatHooks.listener]; [uninstall] puts the one before back. It
 * changes nothing in the fight: a passing fight never reads it.
 */
internal class DeathTrace(private val player: Player) {
    private class Landed(val queued: Int, val lands: Int, val damage: Int, val type: String, val source: String, val queuedOn: CoordGrid) {
        var after: Int? = null
        var on: CoordGrid? = null
    }

    private class Attempt(val tick: Int, val what: String, val hp: Int, val handled: Boolean, val held: Int, val count: () -> Int) {
        var heldAfter: Int? = null
        var hpAfter: Int? = null
    }

    private val hits = ArrayDeque<Landed>()
    private val attempts = ArrayDeque<Attempt>()
    private var tick = 0
    private var lastSource = "?"
    private var previous: CombatListener? = null
    private var installed = false

    private val listener =
        object : CombatListener {
            override fun hitQueued(target: PathingEntity, hit: org.rsmod.game.hit.Hit, delay: Int) {
                previous?.hitQueued(target, hit, delay)
                if (target !== player) return
                val source = if (hit.isFromPlayer) "a player" else if (hit.isFromNpc) lastSource else "no source"
                remember(hits, Landed(tick, tick + delay, hit.damage, hit.type.toString(), source, player.coords), HITS_KEPT)
            }

            override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
                previous?.accuracy(source, target, style, success)
            }

            override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
                previous?.maxHit(source, target, style, max)
                if (target === player) lastSource = "${nameOf(source)} $style max $max"
            }

            override fun attackDelay(player: Player, cycles: Int) {
                previous?.attackDelay(player, cycles)
            }

            override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
                previous?.special(source, name, trigger)
                // [nameOf], not name(): the parameter shadows it here.
                lastSource = "${nameOf(source)} special $name"
            }
        }

    fun install() {
        if (installed) return
        previous = CombatHooks.listener
        CombatHooks.listener = listener
        installed = true
    }

    fun uninstall() {
        if (!installed) return
        if (CombatHooks.listener === listener) CombatHooks.listener = previous
        installed = false
    }

    /** One tick over: health for the hits that landed on it and the clicks of the tick before. */
    fun ticked() {
        val hp = player.hitpoints
        for (hit in hits) {
            if (hit.after != null || hit.lands > tick) continue
            hit.after = hp
            hit.on = player.coords
        }
        for (attempt in attempts) {
            if (attempt.hpAfter != null || attempt.tick >= tick) continue
            attempt.hpAfter = hp
            attempt.heldAfter = attempt.count()
        }
        tick++
    }

    /** An eat or drink click on [what]: [handled] is whether anything took it, [held] how many were carried, [count] now. */
    fun attempted(what: String, handled: Boolean, held: Int, count: () -> Int) {
        remember(attempts, Attempt(tick, what, player.hitpoints, handled, held, count), ATTEMPTS_KEPT)
    }

    override fun toString(): String {
        val shown = hits.toList().takeLast(HITS_SHOWN).joinToString("; ") {
            "t${it.lands} ${it.damage} ${it.type} from ${it.source} (queued t${it.queued} on ${tile(it.queuedOn)}), on ${it.on?.let(::tile) ?: "?"}, health after ${it.after ?: "?"}"
        }
        val clicks = attempts.toList().takeLast(ATTEMPTS_SHOWN).joinToString("; ") {
            "t${it.tick} ${it.what} at ${it.hp} health: ${if (it.handled) "taken" else "nothing took it"}, " +
                "${it.held} -> ${it.heldAfter ?: "?"} held, health a tick on ${it.hpAfter ?: "?"}"
        }
        return "last hits [${shown.ifEmpty { "none" }}]; last eat/drink clicks [${clicks.ifEmpty { "none" }}]"
    }

    private fun tile(t: CoordGrid): String = "${t.x},${t.z}"

    private fun nameOf(entity: PathingEntity): String = if (entity is Npc) entity.type.internalName.orEmpty() else "a player"

    private fun <T> remember(list: ArrayDeque<T>, item: T, kept: Int) {
        list.addLast(item)
        if (list.size > kept) list.removeFirst()
    }

    private companion object {
        const val HITS_SHOWN = 10
        const val ATTEMPTS_SHOWN = 5
        const val HITS_KEPT = 40
        const val ATTEMPTS_KEPT = 20
    }
}
