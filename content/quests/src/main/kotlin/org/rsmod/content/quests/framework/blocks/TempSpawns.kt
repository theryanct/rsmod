package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.npc.vars.intVarn
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 2: personal temp spawns (Ryan 2026-11-29 building blocks; reviewed by world).
 *
 * Bug class: quest fights/escorts whose npc vanished mid-fight, was spawned twice, leaked after
 * logout, or whose kill was credited to the wrong player. Lifted from TGV's challengeWarlord.
 * Inject [TempSpawns] into the quest script (one per injector, so test worlds never share state;
 * a static instance broke under "every integration test loads every script").
 *
 * - one live spawn per (player userId, key); [spawn] is idempotent (returns the live one);
 * - `onKilled` runs for the OWNER, once, when the npc dies through `deathWithDrops`
 *   or `deathNoDrops` (NpcKilledEvent). A type with its own death queue that calls neither never
 *   reports a kill: handle that death yourself;
 * - `onGone` runs once if it despawned unkilled, noticed on the next [active]/[spawn] call. The
 *   NpcRepository guard defers deleting a hurt, interacting temp npc, so it can come later than
 *   the lifetime (never mid-fight);
 * - [despawn] is idempotent; the owner's logout despawns everything they own. Entries are keyed
 *   by userId (not the session uid: a relog onto a new slot is the same player), and the
 *   logout clears them first, so the next login starts clean and can spawn again;
 * - [killed] (v5 extension 11): which of the player's keys really died since [forget] last cleared them (a round's
 *   start); a despawn never counts, the owner's logout clears them;
 * - `aggro` (v5 extension 11, off by default): the spawn goes for its owner, only them, once they are that many tiles
 *   from it on its level with line of sight and not in a chat, a jump or a scene (a modal or a delay);
 * - `ownerOnly` (v5 extension 11, off by default): nobody but its owner fights it. Each tick it is held as in combat
 *   with them, idle or not (single combat then refuses anyone else: "Someone else is fighting that."), a retaliation
 *   queued at anyone else is dropped, and [refuseHit], its type's hit rule, lands nothing from anyone else (an area
 *   spell, a thrall, a cannon) and gives it back to its owner.
 */
@Singleton
public class TempSpawns
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val aiInteractions: AiPlayerInteractions,
    private val ticks: QuestTicks,
    private val rayCast: RayCastValidator,
    private val players: PlayerList,
) {
    private var Npc.aggressivePlayer by typePlayerUidVarn(varns.aggressive_player)
    private var Npc.lastCombat: Int by intVarn(varns.lastcombat)

    private class Entry(
        val npc: Npc,
        val owner: Long,
        val key: String,
        val onKilled: (Player) -> Unit,
        val onGone: (Player) -> Unit,
        val type: NpcType,
        val at: CoordGrid,
        val lifetime: Int,
        val ownerOnly: Boolean = false,
    )

    // transient: a round's kills, lost with the round (a logout, or its start again), as the Wiki's checkpoints lose the part.
    private val killedKeys = ConcurrentHashMap<Long, MutableSet<String>>()

    // transient: these are temp npcs that the owner's logout despawns anyway; quests keep their
    // real progress in Perm varps and re-spawn on the next talk (Kolodion resumes the duel).
    private val live = ConcurrentHashMap<Pair<Long, String>, Entry>()

    /** A personal npc for [player] under [key]; returns the live one if it already exists. */
    public fun spawn(
        player: Player,
        key: String,
        type: NpcType,
        at: CoordGrid,
        lifetime: Int,
        attack: Boolean = false,
        onKilled: (Player) -> Unit = {},
        onGone: (Player) -> Unit = {},
        aggro: Int? = null,
        keep: Boolean = false,
        ownerOnly: Boolean = false,
    ): Npc {
        val id = player.ownerKey to key
        live[id]?.let { if (it.npc.isSlotAssigned) return it.npc }
        checkGone(player, key)
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, lifetime)
        val entry = Entry(npc, player.ownerKey, key, onKilled, onGone, type, at, lifetime, ownerOnly)
        live[id] = entry
        if (ownerOnly) claim(npc, player)
        if (attack) npc.opPlayer2(player, aiInteractions)
        if (aggro != null || keep || ownerOnly) tend(entry, player, aggro, keep)
        return npc
    }

    /** Whether [player]'s spawn under [key] died (not despawned) since its keys were last [forget]-cleared. */
    public fun killed(player: Player, key: String): Boolean = killedKeys[player.ownerKey]?.contains(key) == true

    /** Clears what [player] killed under [keys]: a round starts again. */
    public fun forget(player: Player, keys: Collection<String>) {
        killedKeys[player.ownerKey]?.removeAll(keys.toSet())
    }

    /**
     * Notes [npc]'s death under its owner's key now (the kill that is running counts itself), whichever of the
     * NpcKilledEvent's handlers comes first; [killed] (the event's) notes it too. Idempotent.
     */
    public fun noteKilled(npc: Npc) {
        val entry = live.values.firstOrNull { it.npc === npc } ?: return
        killedKeys.getOrPut(entry.owner) { ConcurrentHashMap.newKeySet() } += entry.key
    }

    // transient: the owner of each `ownerOnly` spawn that just died, for the other handlers of its NpcKilledEvent
    // ([ownerOnlyOwnerOfKilled]).
    private val killedOwners = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Npc, Long>())

    /**
     * The [ownerKey] of a live or just-killed `ownerOnly` spawn of ours, or null: any other spawn (a helper may be its
     * hero) and a world npc.
     */
    internal fun ownerOnlyOwnerOfKilled(npc: Npc): Long? =
        live.values.firstOrNull { it.npc === npc && it.ownerOnly }?.owner ?: killedOwners[npc]

    /**
     * Each tick while [entry] is its owner's: it goes for [owner] once they come within [range] ([aggro], when set);
     * with [keep] (a round's spawn, v5 extension 11) one that despawned unkilled comes back where it stood, or its
     * player would be stuck in the round. A kill, a [despawn] and the owner's logout end it.
     */
    private fun tend(entry: Entry, owner: Player, range: Int?, keep: Boolean) {
        ticks.add {
            val id = entry.owner to entry.key
            if (live[id] !== entry) return@add false
            val npc = entry.npc
            if (!npc.isSlotAssigned) {
                if (!keep || !owner.isSlotAssigned) return@add false
                val again = Npc(npcTypes[entry.type], entry.at)
                npcRepo.add(again, entry.lifetime)
                val next = Entry(again, entry.owner, entry.key, entry.onKilled, entry.onGone, entry.type, entry.at, entry.lifetime, entry.ownerOnly)
                live[id] = next
                tend(next, owner, range, keep)
                return@add false
            }
            if (npc.hitpoints <= 0) return@add false
            if (entry.ownerOnly) claim(npc, owner)
            if (range != null && sees(npc, owner, range) && (npc.interaction as? InteractionPlayer)?.target !== owner) {
                npc.opPlayer2(owner, aiInteractions)
            }
            true
        }
    }

    /**
     * Holds [npc] as in combat with [owner] whatever it is doing, idle too (as the finale's bosses are), so single combat
     * refuses anyone else's attack ("Someone else is fighting that."). A swing that got through anyway (multi combat)
     * queued its retaliation at whoever swung, just before its hit: [refuseHit], run as that hit is queued, drops it; one
     * queued without a hit is dropped here, the next cycle, before it runs. Either way it neither wakes the npc nor turns
     * it on its owner.
     */
    private fun claim(npc: Npc, owner: Player) {
        if (!owner.isSlotAssigned) return
        val swung = npc.aggressivePlayer
        if (swung != null && swung != owner.uid) npc.clearQueue(queues.com_retaliate_player)
        npc.aggressivePlayer = owner.uid
        npc.lastCombat = maxOf(npc.lastCombat, owner.currentMapClock)
    }

    /**
     * An `ownerOnly` spawn's hit rule (its type's `onModifyNpcHit`, bound by the quest spec runner): a hit from anyone
     * but its owner lands 0 and it is its owner's again. It runs as the hit is queued, just after the swing queued its
     * retaliation at the striker: that is dropped too, else it would run at the owner, whom [claim] would then see back.
     * Other npcs' hits, and any npc not ours, are left alone.
     */
    public fun refuseHit(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val entry = live.values.firstOrNull { it.npc === npc && it.ownerOnly } ?: return
        if (hit.sourceSlot?.let { players[it] }?.ownerKey == entry.owner) return
        hit.damage = 0
        npc.clearQueue(queues.com_retaliate_player)
        players.firstOrNull { it.ownerKey == entry.owner }?.let { npc.aggressivePlayer = it.uid }
    }

    /** [owner] within [range] of [npc]'s footprint on its level, in its line of sight, and not in a chat, jump or scene. */
    private fun sees(npc: Npc, owner: Player, range: Int): Boolean {
        if (!owner.isSlotAssigned || owner.isAccessProtected || owner.coords.level != npc.coords.level) return false
        val size = npc.size
        val dx = maxOf(npc.coords.x - owner.coords.x, 0, owner.coords.x - (npc.coords.x + size - 1))
        val dz = maxOf(npc.coords.z - owner.coords.z, 0, owner.coords.z - (npc.coords.z + size - 1))
        if (maxOf(dx, dz) > range) return false
        return rayCast.hasLineOfSight(npc.coords, owner.coords, srcWidth = size, srcLength = size)
    }

    /** [player]'s live spawn under [key], or null (runs a pending onGone first). */
    public fun active(player: Player, key: String): Npc? {
        checkGone(player, key)
        return live[player.ownerKey to key]?.npc
    }

    /** The [ownerKey] of the player [npc] was spawned for, or null when it isn't a live spawn of ours. */
    internal fun ownerOf(npc: Npc): Long? = live.values.firstOrNull { it.npc === npc }?.owner

    /** Removes [player]'s spawn under [key], if any (idempotent; no onGone). */
    public fun despawn(player: Player, key: String) {
        val entry = live.remove(player.ownerKey to key) ?: return
        if (entry.npc.isSlotAssigned) npcRepo.del(entry.npc, Int.MAX_VALUE)
    }

    internal fun despawnAll(player: Player) {
        killedKeys.remove(player.ownerKey)
        for (id in live.keys.filter { it.first == player.ownerKey }) {
            live.remove(id)?.let { if (it.npc.isSlotAssigned) npcRepo.del(it.npc, Int.MAX_VALUE) }
        }
    }

    internal fun killed(event: NpcKilledEvent) {
        val entry = live.values.firstOrNull { it.npc === event.npc } ?: return
        noteKilled(event.npc)
        if (entry.ownerOnly) killedOwners[event.npc] = entry.owner
        live.remove(entry.owner to entry.key)
        // Credit the owner only: someone else killing a personal spawn gets nothing.
        if (event.hero.ownerKey == entry.owner) entry.onKilled(event.hero)
    }

    /** It despawned unkilled: drop it and tell the owner, once. */
    private fun checkGone(player: Player, key: String) {
        val entry = live[player.ownerKey to key] ?: return
        if (entry.npc.isSlotAssigned) return
        live.remove(player.ownerKey to key)
        entry.onGone(player)
    }
}

/** Wires [TempSpawns] to kills and logouts (loaded with the quests; no state of its own). */
public class TempSpawnsScript @Inject constructor(private val spawns: TempSpawns) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { spawns.killed(this) }
        onPlayerLogout { spawns.despawnAll(player) }
    }
}

/** The account, not the session uid: a relog onto a new slot keeps it (Pets' petKey, 4ad6b2015). */
internal val Player.ownerKey: Long
    get() = runCatching { userId }.getOrElse { -1L - uid.packed }
