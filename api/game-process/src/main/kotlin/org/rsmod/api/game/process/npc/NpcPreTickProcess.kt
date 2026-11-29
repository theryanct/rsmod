package org.rsmod.api.game.process.npc

import jakarta.inject.Inject
import org.rsmod.api.game.process.npc.hunt.NpcPlayerHuntProcessor
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity

public class NpcPreTickProcess
@Inject
constructor(
    private val npcList: NpcList,
    private val mapClock: MapClock,
    private val registry: NpcRegistry,
    private val playerHunt: NpcPlayerHuntProcessor,
    private val scriptErrors: NpcScriptErrors,
) {
    public fun process() {
        for (npc in npcList) {
            npc.tryOrDespawn {
                updateMapClock()
                huntProcess()
            }
        }
    }

    /**
     * Updates the npc's `currentMapClock` to match the latest value from the global `mapClock`.
     *
     * This ensures that any `delay` calls set by a player's incoming packet (e.g., delaying a pet
     * after `IfButton` on "Call follower" button) use an up-to-date reference for the map clock.
     * Without this update, delays would appear to be "sped up" by one cycle because the `delay`
     * functions rely on the [PathingEntity.currentMapClock] as a baseline to calculate their delay
     * duration.
     */
    private fun Npc.updateMapClock() {
        currentMapClock = mapClock.cycle
    }

    private fun Npc.huntProcess() {
        playerHunt.process(this)
    }

    private inline fun Npc.tryOrDespawn(block: Npc.() -> Unit) =
        scriptErrors.guard(this, "pretick", block)
}
