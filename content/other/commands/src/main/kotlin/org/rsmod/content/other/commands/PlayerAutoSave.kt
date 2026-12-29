package org.rsmod.content.other.commands

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.account.saver.AccountSavingService
import org.rsmod.api.account.saver.request.AccountSaveCallback
import org.rsmod.api.account.saver.request.AccountSaveRequest
import org.rsmod.api.account.saver.request.AccountSaveResponse
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Periodic autosave: every [INTERVAL_TICKS] (5 min) each online player is queued on the existing
 * single-threaded [AccountSavingService] (the same repository + pipelines a logout uses, one
 * SQLite transaction). Without this the server only saved on logout, so a crash or hard kill lost
 * the whole session.
 *
 * The save reads the live player on the save thread. A save that races an in-progress inventory
 * move can store a slightly inconsistent snapshot; in-memory state stays correct and the next
 * autosave/logout overwrites it, which is far better than losing the session. The callback is a
 * no-op (unlike [org.rsmod.api.account.AccountManager.save], which also logs the player out).
 *
 * A player whose script is open (suspended: a quest chat, a menu) is not saved in the middle of
 * it, which would store a half-done exchange such as a hand-in taken with nothing given yet
 * (rsmod-backlog#1684). The save waits until the script closes, checked every tick, at most
 * [MAX_WAIT_TICKS] (1 min); past that the player is saved anyway, so nobody goes unsaved long.
 * Toggle: -Drsmod.autosave=false.
 */
class PlayerAutoSave
@Inject
constructor(private val saver: AccountSavingService, private val playerList: PlayerList) :
    PluginScript() {
    private val logger = InlineLogger()
    private var tick = 0
    /** Players whose save waits for their open script, with the tick the wait began. */
    private val waiting = LinkedHashMap<Player, Int>()

    override fun ScriptContext.startup() {
        if (!ENABLED) return
        onEvent<GameLifecycle.LateCycle> { process() }
    }

    private fun process() {
        tick++
        if (waiting.isNotEmpty()) saveWaiting()
        if (tick % INTERVAL_TICKS != 0) return
        var queued = 0
        var held = 0
        for (player in playerList) {
            if (leaving(player) || player in waiting) continue
            if (scriptOpen(player)) {
                waiting[player] = tick
                held++
                continue
            }
            save(player)
            queued++
        }
        if (queued > 0) logger.info { "Autosave queued for $queued player(s)." }
        if (held > 0) logger.info { "Autosave waits for $held player(s) with a script open." }
    }

    private fun saveWaiting() {
        val iterator = waiting.entries.iterator()
        while (iterator.hasNext()) {
            val (player, since) = iterator.next()
            // A player leaving is saved by the logout itself.
            if (leaving(player)) {
                iterator.remove()
                continue
            }
            val overdue = tick - since >= MAX_WAIT_TICKS
            if (scriptOpen(player) && !overdue) continue
            if (overdue) logger.warn { "Autosave for '${player.username}' waited ${MAX_WAIT_TICKS} ticks for a script; saved anyway." }
            iterator.remove()
            save(player)
        }
    }

    private fun leaving(player: Player): Boolean =
        player.loggingOut || player.pendingLogout || player.pendingShutdown

    private fun scriptOpen(player: Player): Boolean = player.activeCoroutine?.isSuspended == true

    private fun save(player: Player) {
            saver.queue(
                AccountSaveRequest(
                    player.accountId,
                    player.characterId,
                    player,
                    AccountSaveCallback { response ->
                    if (response !is AccountSaveResponse.Success) {
                        logger.error { "Autosave failed for '${player.username}': $response" }
                    }
                    },
                )
            )
    }

    private companion object {
        /** 5 minutes at 600 ms per cycle. */
        const val INTERVAL_TICKS = 500
        /** The longest a save waits for an open script: 1 minute. */
        const val MAX_WAIT_TICKS = 100
        val ENABLED: Boolean = System.getProperty("rsmod.autosave", "true").toBoolean()
    }
}
