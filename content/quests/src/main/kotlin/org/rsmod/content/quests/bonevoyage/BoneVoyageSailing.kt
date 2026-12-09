package org.rsmod.content.quests.bonevoyage

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenMainModal
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onIfClose
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Bone Voyage's "cursed" voyage (Wiki): you steer the barge with the controls interface while the
 * progress bar fills; going too far off course loses progress, and taking too long gets the barge
 * lost (the crew wakes, talk to the lead navigator to try again). Abort sails back to the digsite.
 *
 * Option B (manager 12-08): the real interface and its buttons, driven by this server-side sim. The
 * OSRS voyage is mostly client-side (clientscripts 1993/1995 turn the camera and the top arrow); that
 * port is BACKLOG P3, so the client's arrow may not match this sim. Everything that decides the
 * outcome is server state the player steers (heading, rudder, sails), and the junior navigator calls
 * out the heading in chat, so the voyage is always completable whatever the client shows. A failed or
 * aborted voyage only sets state 35 (try again).
 */
@Singleton
class BoneVoyageSailing @Inject constructor(private val random: GameRandom, private val eventBus: EventBus) {
    /** Called (protected) when the barge reaches Fossil Island. */
    var onArrive: (suspend ProtectedAccess.() -> Unit)? = null

    /** Called (protected) when the voyage failed (too long) or was aborted. */
    var onFail: (suspend ProtectedAccess.() -> Unit)? = null

    /** One player's voyage (public so tests can read the heading the junior navigator calls). */
    class Voyage {
        var heading = 0
        var rudder = 0
        var sail = SAIL_HIGH
        var progress = 0
        var ticks = 0
        var lastCall = 0
        var result = 0
    }

    fun start(access: ProtectedAccess) {
        val player = access.player
        voyages[player] = Voyage()
        VarPlayerIntMapSetter.set(player, BvVarbits.sailing_progress, 0)
        player.ifOpenMainModal(BvInterfaces.sailing, eventBus)
        player.ifOpenOverlay(BvInterfaces.overlay, components.toplevel_target_overlay_hud, eventBus)
        player.softTimer(BvTimers.tick, 1)
    }

    /** One tick of the sim: wind drift, the rudder, progress on course, loss off course. */
    internal fun tick(player: Player) {
        val v = voyages[player] ?: return
        if (v.result != 0) return
        v.ticks++
        val drift = if (BoneVoyageTesting.calmWind) 0 else random.of(-DRIFT, DRIFT) * SAIL_DRIFT[v.sail] / 100
        v.heading = (v.heading + drift + v.rudder * RUDDER_TURN).coerceIn(-HEADING_MAX, HEADING_MAX)
        if (kotlin.math.abs(v.heading) <= ON_COURSE) {
            v.progress = (v.progress + SAIL_SPEED[v.sail]).coerceAtMost(PROGRESS_DONE)
        } else if (kotlin.math.abs(v.heading) > FAR_OFF_COURSE) {
            v.progress = (v.progress - OFF_COURSE_LOSS).coerceAtLeast(0)
        }
        VarPlayerIntMapSetter.set(player, BvVarbits.sailing_progress, v.progress / PROGRESS_SCALE)
        callOut(player, v)
        when {
            v.progress >= PROGRESS_DONE -> finish(player, v, ARRIVED)
            v.ticks >= MAX_TICKS -> finish(player, v, LOST)
            else -> player.softTimer(BvTimers.tick, 1)
        }
    }

    /** The junior navigator: "I'll let you know if we're headed in the right direction." */
    private fun callOut(player: Player, v: Voyage) {
        if (v.ticks - v.lastCall < CALL_EVERY) return
        v.lastCall = v.ticks
        // Authored (not Wiki): his heading calls.
        val line =
            when {
                v.heading < -ON_COURSE -> "Junior Navigator: We're drifting to port, steer right!"
                v.heading > ON_COURSE -> "Junior Navigator: We're drifting to starboard, steer left!"
                else -> "Junior Navigator: That's it, straight ahead!"
            }
        player.mes(line)
    }

    internal fun abort(player: Player) {
        val v = voyages[player] ?: return
        if (v.result != 0) return
        finish(player, v, ABORTED)
    }

    private fun finish(player: Player, v: Voyage, result: Int) {
        v.result = result
        player.clearSoftTimer(BvTimers.tick)
        player.ifCloseOverlay(BvInterfaces.overlay, eventBus)
        player.ifClose(eventBus)
        // The ending (dialogue, teleport, completion) needs protected access: a normal timer.
        player.timer(BvTimers.end, 1)
    }

    internal suspend fun end(access: ProtectedAccess) {
        val v = voyages.remove(access.player) ?: return
        if (v.result == ARRIVED) onArrive?.invoke(access) else onFail?.invoke(access)
    }

    companion object {
        // transient: a relog drops the voyage only; the quest stays at 30 (or 35) and the lead
        // navigator's "I'm ready, let's go." starts a new one.
        private val voyages = ConcurrentHashMap<Player, Voyage>()

        fun voyageOf(player: Player): Voyage? = voyages[player]

        /** The direction buttons: the rudder one notch left (-1) or right (+1). */
        fun steer(player: Player, delta: Int) {
            val v = voyages[player] ?: return
            v.rudder = (v.rudder + delta).coerceIn(-RUDDER_MAX, RUDDER_MAX)
        }

        /** The throttle buttons: the sails one height up (+1) or down (-1). */
        fun trim(player: Player, delta: Int) {
            val v = voyages[player] ?: return
            v.sail = (v.sail + delta).coerceIn(SAIL_LOW, SAIL_HIGH)
        }

        const val ARRIVED: Int = 1
        const val LOST: Int = 2
        const val ABORTED: Int = 3
        const val SAIL_LOW: Int = 0
        const val SAIL_HIGH: Int = 2

        // ---- Authored (not from the Wiki): the Wiki gives no voyage numbers. ----
        /** Progress units per varbit step (fossilquest_sailing_progress is 0-100). */
        const val PROGRESS_SCALE: Int = 10
        const val PROGRESS_DONE: Int = 100 * PROGRESS_SCALE
        /** Progress per on-course tick by sail height (low / mid / high): ~50 s at full sail. */
        val SAIL_SPEED: IntArray = intArrayOf(8, 14, 20)
        /** Wind drift per tick, scaled (%) by sail height: bigger sails swing the barge more. */
        const val DRIFT: Int = 6
        val SAIL_DRIFT: IntArray = intArrayOf(50, 75, 100)
        const val RUDDER_MAX: Int = 2
        const val RUDDER_TURN: Int = 2
        const val HEADING_MAX: Int = 60
        /** |heading| within this is on course (progress); past [FAR_OFF_COURSE] loses progress. */
        const val ON_COURSE: Int = 15
        const val FAR_OFF_COURSE: Int = 35
        const val OFF_COURSE_LOSS: Int = 5
        /** "If it takes too long, the boat will get lost": 5 minutes. */
        const val MAX_TICKS: Int = 500
        const val CALL_EVERY: Int = 5
        // ---- end authored ----
    }
}

/** Test-only: no random wind, so a playthrough can steer with fixed button presses. */
public object BoneVoyageTesting {
    @Volatile public var calmWind: Boolean = false
}

/** The sailing interface's buttons and the voyage timers. */
class BoneVoyageSailingScript @Inject constructor(private val sailing: BoneVoyageSailing) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfModalButton(BvComponents.direction_left) { BoneVoyageSailing.steer(player, -1) }
        onIfModalButton(BvComponents.direction_right) { BoneVoyageSailing.steer(player, 1) }
        onIfModalButton(BvComponents.throttle_increase) { BoneVoyageSailing.trim(player, 1) }
        onIfModalButton(BvComponents.throttle_decrease) { BoneVoyageSailing.trim(player, -1) }
        onIfModalButton(BvComponents.abort_button) { abort() }
        // Closing the controls (walking, Esc) is an abort too: the voyage never hangs open.
        onIfClose(BvInterfaces.sailing) { sailing.abort(player) }
        onPlayerSoftTimer(BvTimers.tick) { sailing.tick(player) }
        onPlayerTimer(BvTimers.end) { sailing.end(this) }
    }

    private fun ProtectedAccess.abort() {
        if (BoneVoyageSailing.voyageOf(player) == null) return
        // Wiki "Aborting the voyage" asks "Abort the voyage?" first; a chatbox prompt would close the
        // controls, so the button aborts at once. Authored (not Wiki).
        mes("With the aid of the junior navigator, you sail back to the digsite.")
        sailing.abort(player)
    }
}

object BvInterfaces : InterfaceReferences() {
    val sailing = find("fossilquest_sailing")
    val overlay = find("fossilquest_sailing_overlay")
}

object BvComponents : ComponentReferences() {
    val direction_left = find("fossilquest_sailing:direction_left")
    val direction_right = find("fossilquest_sailing:direction_right")
    val throttle_increase = find("fossilquest_sailing:throttle_increase")
    val throttle_decrease = find("fossilquest_sailing:throttle_decrease")
    val abort_button = find("fossilquest_sailing:abort_button")
}

object BvTimers : TimerReferences() {
    /** Custom (world range 65790/65791): the voyage sim tick and its protected ending. */
    val tick = find("fossilquest_sail_tick")
    val end = find("fossilquest_sail_end")
}
