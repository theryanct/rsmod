package org.rsmod.content.quests.framework.blocks

import jakarta.inject.Inject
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
 * logout, or whose kill was credited to the wrong player. Lifted from TGV's challengeWarlord:
 * - one live spawn per (player uid, [key]); [spawn] is idempotent (returns the live one);
 * - [onKilled] runs for the OWNER when it dies through deathWithDrops (NpcKilledEvent), once;
 * - [onGone] runs once if it despawned unkilled (lifetime ran out), noticed on the next query;
 * - [despawn] is idempotent; the owner's logout despawns everything they own;
 * - the NpcRepository engine guard stays the backstop: a hurt, interacting temp npc is never
 *   deleted mid-fight, so no lifespan bumping is needed here.
 *
 * State is keyed by player uid (not Player refs) and [resetForTests] clears it.
 */
public class TempSpawns
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        instance = this@TempSpawns
        onEvent<NpcKilledEvent> { killed(this) }
        onPlayerLogout { despawnAll(player) }
    }

    private class Entry(
        val npc: Npc,
        val owner: Int,
        val key: String,
        val onKilled: (Player) -> Unit,
        val onGone: (Player) -> Unit,
    )

    private val live = ConcurrentHashMap<Pair<Int, String>, Entry>()

    private fun spawnFor(
        player: Player,
        key: String,
        type: NpcType,
        at: CoordGrid,
        lifetime: Int,
        attack: Boolean,
        onKilled: (Player) -> Unit,
        onGone: (Player) -> Unit,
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

    private fun activeFor(player: Player, key: String): Npc? {
        checkGone(player, key)
        return live[player.uid.packed to key]?.npc
    }

    /** It despawned unkilled: drop it and tell the owner, once. */
    private fun checkGone(player: Player, key: String) {
        val entry = live[player.uid.packed to key] ?: return
        if (entry.npc.isSlotAssigned) return
        live.remove(player.uid.packed to key)
        entry.onGone(player)
    }

    private fun despawnFor(player: Player, key: String) {
        val entry = live.remove(player.uid.packed to key) ?: return
        if (entry.npc.isSlotAssigned) npcRepo.del(entry.npc, Int.MAX_VALUE)
    }

    private fun despawnAll(player: Player) {
        for (id in live.keys.filter { it.first == player.uid.packed }) {
            live.remove(id)?.let { if (it.npc.isSlotAssigned) npcRepo.del(it.npc, Int.MAX_VALUE) }
        }
    }

    private fun killed(event: NpcKilledEvent) {
        val entry = live.values.firstOrNull { it.npc === event.npc } ?: return
        live.remove(entry.owner to entry.key)
        // Credit the owner only: a different killer of someone else's personal spawn gets nothing.
        if (event.hero.uid.packed == entry.owner) entry.onKilled(event.hero)
    }

    public companion object {
        @Volatile private var instance: TempSpawns? = null

        private fun require(): TempSpawns =
            checkNotNull(instance) { "TempSpawns: load the TempSpawns script (QUEST BLOCK 2)" }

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
        ): Npc = require().spawnFor(player, key, type, at, lifetime, attack, onKilled, onGone)

        /** [player]'s live spawn under [key], or null (runs a pending [spawn] onGone first). */
        public fun active(player: Player, key: String): Npc? = instance?.activeFor(player, key)

        /** Removes [player]'s spawn under [key], if any (idempotent; no onGone). */
        public fun despawn(player: Player, key: String) {
            instance?.despawnFor(player, key)
        }

        /** Tests: forget every tracked spawn (static state across test scopes). */
        public fun resetForTests() {
            instance?.live?.clear()
            instance = null
        }
    }
}
