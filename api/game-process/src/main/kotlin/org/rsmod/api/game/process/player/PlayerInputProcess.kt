package org.rsmod.api.game.process.player

import jakarta.inject.Inject
import org.rsmod.game.MapClock
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.ShuffledPlayerList

public class PlayerInputProcess
@Inject
constructor(
    private val mapClock: MapClock,
    private val players: ShuffledPlayerList,
    private val scriptErrors: PlayerScriptErrors,
) {
    public fun process() {
        for (player in players) {
            // Packet handlers run scripts (buttons, dialogue resumes, inv ops): a script error
            // recovers like the main cycle instead of disconnecting the player.
            scriptErrors.guard(player, "input") {
                updateMapClock()
                assignPrevCoords()
                readClientInput()
            }
        }
    }

    /**
     * Updates the player's `currentMapClock` to match the latest value from the global `mapClock`.
     *
     * This ensures that any `delay` calls set by an incoming packet (e.g., an `IfButton` click for
     * an emote using delays) use an up-to-date reference for the map clock. Without this update,
     * delays would appear to be "sped up" by one cycle because the `delay` functions rely on the
     * [PathingEntity.currentMapClock] as a baseline to calculate their delay duration.
     */
    private fun Player.updateMapClock() {
        currentMapClock = mapClock.cycle
    }

    private fun Player.assignPrevCoords() {
        previousCoords = coords
    }

    private fun Player.readClientInput() {
        client.read(this)
    }
}
