package org.rsmod.api.game.process

import jakarta.inject.Inject
import org.rsmod.api.game.process.controller.ControllerMainProcess
import org.rsmod.api.game.process.npc.NpcMainProcess
import org.rsmod.api.game.process.npc.NpcPreTickProcess
import org.rsmod.api.game.process.player.PlayerIdShuffleProcess
import org.rsmod.api.game.process.player.PlayerInputProcess
import org.rsmod.api.game.process.player.PlayerLoginProcess
import org.rsmod.api.game.process.player.PlayerLogoutProcess
import org.rsmod.api.game.process.player.PlayerMainProcess
import org.rsmod.api.game.process.player.PlayerPostTickProcess
import org.rsmod.api.game.process.player.PlayerRouteRequestProcess
import org.rsmod.api.game.process.world.WorldMainTickProcess
import org.rsmod.api.game.process.world.WorldPostTickProcess
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock

public data class GameCycle
@Inject
constructor(
    private val eventBus: EventBus,
    private val mapClock: MapClock,
    private val worldMain: WorldMainTickProcess,
    private val npcPreTick: NpcPreTickProcess,
    private val playerShuffle: PlayerIdShuffleProcess,
    private val playerInput: PlayerInputProcess,
    private val playerRouteRequest: PlayerRouteRequestProcess,
    private val npcMain: NpcMainProcess,
    private val controllerMain: ControllerMainProcess,
    private val playerMain: PlayerMainProcess,
    private val playerLogout: PlayerLogoutProcess,
    private val playerLogin: PlayerLoginProcess,
    private val worldPostTick: WorldPostTickProcess,
    private val playerPostTick: PlayerPostTickProcess,
) {
    public fun tick() {
        phase(0) { eventBus.publish(GameLifecycle.StartCycle) }
        preTick()
        mapClock.tick()
        phase(11) { eventBus.publish(GameLifecycle.LateCycle) }
        postTick()
        phase(14) { eventBus.publish(GameLifecycle.EndCycle) }
    }

    private fun preTick() {
        phase(1) { worldMain.process() }
        phase(2) { npcPreTick.process() }
        phase(3) { playerShuffle.process() }
        phase(4) { playerInput.process() }
        phase(5) { playerRouteRequest.process() }
        phase(6) { npcMain.process() }
        phase(7) { controllerMain.process() }
        phase(8) { playerMain.process() }
        phase(9) { playerLogout.process() }
        phase(10) { playerLogin.process() }
    }

    /*
     * Making an educated guess that these processes occur _after_ the map clock cycles. Drew this
     * conclusion due to some clues, like `loc_del`. i.e., `loc_del(100)` will actually trigger
     * after 99 cycles, not 100.
     */
    private fun postTick() {
        phase(12) { worldPostTick.process() }
        phase(13) { playerPostTick.process() }
    }

    /** Times [block] into [CycleTimings] slot [index] (see [CycleTimings.PHASES]). */
    private inline fun phase(index: Int, block: () -> Unit) {
        val start = System.nanoTime()
        try {
            block()
        } finally {
            CycleTimings.nanos[index] = System.nanoTime() - start
        }
    }
}
