package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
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
 * - one live spawn per (player uid, key); [spawn] is idempotent (returns the live one);
 * - `onKilled` runs for the OWNER, once, when the npc dies through `deathWithDrops`
 *   or `deathNoDrops` (NpcKilledEvent). A type with its own death queue that calls neither never
 *   reports a kill: handle that death yourself;
 * - `onGone` runs once if it despawned unkilled, noticed on the next [active]/[spawn] call. The
 *   NpcRepository guard defers deleting a hurt, interacting temp npc, so it can come later than
 *   the lifetime (never mid-fight);
 * - [despawn] is idempotent; the owner's logout despawns everything they own. Entries are keyed
 *   by uid, so a relog (new uid) starts clean and can spawn again.
 */
@Singleton
public class TempSpawns
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val aiInteractions: AiPlayerInteractions,
) {
    private class Entry(
        val npc: Npc,
        val owner: Int,
        val key: String,
        val onKilled: (Player) -> Unit,
        val onGone: (Player) -> Unit,
    )

    // transient: these are temp npcs that the owner's logout despawns anyway; quests keep their
    // real progress in Perm varps and re-spawn on the next talk (Kolodion resumes the duel).
    private val live = ConcurrentHashMap<Pair<Int, String>, Entry>()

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
    ): Npc {
        val id = player.uid.packed to key
        live[id]?.let { if (it.npc.isSlotAssigned) return it.npc }
        checkGone(player, key)
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, lifetime)
        live[id] = Entry(npc, player.uid.packed, key, onKilled, onGone)
        if (attack) npc.opPlayer2(player, aiInteractions)
        return npc
    }

    /** [player]'s live spawn under [key], or null (runs a pending onGone first). */
    public fun active(player: Player, key: String): Npc? {
        checkGone(player, key)
        return live[player.uid.packed to key]?.npc
    }

    /** Removes [player]'s spawn under [key], if any (idempotent; no onGone). */
    public fun despawn(player: Player, key: String) {
        val entry = live.remove(player.uid.packed to key) ?: return
        if (entry.npc.isSlotAssigned) npcRepo.del(entry.npc, Int.MAX_VALUE)
    }

    internal fun despawnAll(player: Player) {
        for (id in live.keys.filter { it.first == player.uid.packed }) {
            live.remove(id)?.let { if (it.npc.isSlotAssigned) npcRepo.del(it.npc, Int.MAX_VALUE) }
        }
    }

    internal fun killed(event: NpcKilledEvent) {
        val entry = live.values.firstOrNull { it.npc === event.npc } ?: return
        live.remove(entry.owner to entry.key)
        // Credit the owner only: someone else killing a personal spawn gets nothing.
        if (event.hero.uid.packed == entry.owner) entry.onKilled(event.hero)
    }

    /** It despawned unkilled: drop it and tell the owner, once. */
    private fun checkGone(player: Player, key: String) {
        val entry = live[player.uid.packed to key] ?: return
        if (entry.npc.isSlotAssigned) return
        live.remove(player.uid.packed to key)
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
