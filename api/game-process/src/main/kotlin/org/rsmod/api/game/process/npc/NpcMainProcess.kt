package org.rsmod.api.game.process.npc

import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import jakarta.inject.Inject
import org.rsmod.api.game.process.npc.hunt.NpcHuntProcessor
import org.rsmod.api.game.process.npc.mode.NpcModeProcessor
import org.rsmod.api.npc.freeze.isStunned
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.repo.NpcRevealProcessor
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.EntityFaceTarget

public class NpcMainProcess
@Inject
constructor(
    private val npcList: NpcList,
    private val playerList: PlayerList,
    private val registry: NpcRegistry,
    private val reveal: NpcRevealProcessor,
    private val hunt: NpcHuntProcessor,
    private val regen: NpcRegenProcessor,
    private val aiTimers: AiTimerProcessor,
    private val timers: NpcTimerProcessor,
    private val aiQueues: AiQueueProcessor,
    private val queues: NpcQueueProcessor,
    private val modes: NpcModeProcessor,
    private val interactions: NpcInteractionProcessor,
    private val mapClock: MapClock,
    private val scriptErrors: NpcScriptErrors,
) {
    /** Packed (mapsquare x, z) keys within one map square of any player this tick. */
    private val awakeSquares = IntOpenHashSet()

    public fun process() {
        val sleepEnabled = REGION_SLEEP_ENABLED
        if (sleepEnabled) markAwakeSquares()
        for (npc in npcList) {
            npc.processedMapClock = mapClock.cycle
            npc.previousCoords = npc.coords
            npc.tryOrDespawn {
                if (sleepEnabled && isAsleep()) {
                    // Asleep: only respawn/reveal timers keep counting.
                    revealProcess()
                    return@tryOrDespawn
                }
                resumePausedProcess()
                revealProcess()
                processHunt()
                processRegen()
                processAiTimer()
                processAiQueues()
                processQueues()
                processTimers()
                processModes()
                processInteractions()
            }
        }
    }

    /**
     * Region sleep: npcs far from every player skip AI/movement/timers/interactions (their state
     * is kept). Map squares within 1 of a player's square are awake (>= 64 tiles of margin, beyond
     * the client's view), so login/teleport/zone entry wakes the area before it can be seen.
     * Npcs interacting with or facing an entity (e.g. chasing a player), or mid-script (delayed),
     * always stay awake. Off switch: -Drsmod.npc.regionSleep=false (e.g. JAVA_OPTS for the
     * installDist start script).
     */
    private fun markAwakeSquares() {
        awakeSquares.clear()
        for (player in playerList) {
            val sx = player.coords.x shr 6
            val sz = player.coords.z shr 6
            for (dx in -1..1) for (dz in -1..1) awakeSquares.add(squareKey(sx + dx, sz + dz))
        }
    }

    private fun Npc.isAsleep(): Boolean {
        if (interaction != null || faceEntity != EntityFaceTarget.NULL || isDelayed) return false
        // A dying npc (no hitpoints, his death queued or its script running) stays awake until his death is over: asleep,
        // a death whose killer teleported away never started or never resumed, and its kill and drops were lost. Once
        // the death has run (no script, no queue) he sleeps again; two field reads, only for an npc at 0 hitpoints.
        if (hitpoints <= 0 && (activeCoroutine != null || queueList.isNotEmpty)) return false
        return squareKey(coords.x shr 6, coords.z shr 6) !in awakeSquares
    }

    private fun squareKey(sx: Int, sz: Int): Int = (sx shl 16) or (sz and 0xFFFF)

    private fun Npc.resumePausedProcess() {
        if (isActive) {
            advanceActiveCoroutine()
        }
    }

    private fun Npc.revealProcess() {
        reveal.process(this)
    }

    private fun Npc.processHunt() {
        if (isActive) {
            hunt.process(this)
        }
    }

    private fun Npc.processRegen() {
        if (isActive) {
            regen.process(this)
        }
    }

    private fun Npc.processAiTimer() {
        if (isActive) {
            aiTimers.process(this)
        }
    }

    private fun Npc.processAiQueues() {
        if (isActive) {
            aiQueues.process(this)
        }
    }

    private fun Npc.processQueues() {
        if (isActive) {
            queues.process(this)
        }
    }

    private fun Npc.processTimers() {
        if (isActive) {
            timers.process(this)
        }
    }

    // Stun (api/npc freeze): no mode (attacks, chasing) and no interaction while stunned. Queues,
    // timers and scripts still run.
    private fun Npc.processModes() {
        if (isActive && !isStunned()) {
            modes.process(this)
        }
    }

    private fun Npc.processInteractions() {
        if (isActive && !isStunned()) {
            interactions.process(this)
        }
    }

    /**
     * Can act this tick and is still in the world: an npc that one of its own stages took out of the
     * world (a queue that deletes it, a death that despawns it) does nothing more this tick, as in
     * OSRS. Without this its later stages ran on an npc with no slot, and its attack queued a hit
     * from slot -1 (rsmod-backlog#1390, RfdFinaleAgrithTest).
     */
    private val Npc.isActive: Boolean
        get() = canProcess && isSlotAssigned

    private inline fun Npc.tryOrDespawn(block: Npc.() -> Unit) =
        scriptErrors.guard(this, "main", block)
}

/** Region sleep toggle (default on); see [NpcMainProcess]. */
private val REGION_SLEEP_ENABLED: Boolean =
    System.getProperty("rsmod.npc.regionSleep", "true").toBoolean()
