package org.rsmod.content.other.commands

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.account.saver.AccountSavingService
import org.rsmod.api.account.saver.request.AccountSaveCallback
import org.rsmod.api.account.saver.request.AccountSaveRequest
import org.rsmod.api.account.saver.request.AccountSaveResponse
import java.nio.file.Files
import java.nio.file.Path
import org.rsmod.api.player.output.MiscOutput
import org.rsmod.api.player.output.mes
import org.rsmod.api.utils.system.SafeServiceExit
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.script.onEvent
import org.rsmod.game.GameUpdate
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lets the devops tooling drive the live server through files in the control dir
 * (`-Drsmod.control.dir`, default `~/code`), polled every [POLL_TICKS] cycles on the game thread:
 * - `rsmod-server.update` (optional body: seconds, default 120): starts the real "System update
 *   in: m:ss" countdown + a game-message broadcast. At 0 the existing update flow logs everyone out
 *   (saving them); once nobody is left the process exits so the server loop rebuilds/restarts.
 *   `now` = save everyone and exit right away (1 cycle). `0` cancels a running countdown.
 * - `rsmod-server.cmd` (one word): allow-listed, read-only dumps only. `status` writes
 *   `.data/logs/server-status.txt`; `unboundops` writes the unbound-ops/ifbuttons TSVs.
 * Each file is deleted once read.
 */
class ServerControlFiles
@Inject
constructor(
    private val update: GameUpdate,
    private val playerList: PlayerList,
    private val npcList: NpcList,
    private val unboundOps: UnboundOpsCommand,
    private val saver: AccountSavingService,
) : PluginScript() {
    private val logger = InlineLogger()
    private val dir: Path =
        Path.of(System.getProperty("rsmod.control.dir", System.getProperty("user.home") + "/code"))
    private var tick = 0
    private var exitArmed = false
    private var updatingTicks = 0
    private var lastChance: ShutdownSaveGate<Player>? = null
    /** The server is stopping (GameLifecycle.PreShutdown): the saver's shutdown writes the queue. */
    private var serverStopping = false

    override fun ScriptContext.startup() {
        onEvent<GameLifecycle.LateCycle> { process() }
        onEvent<GameLifecycle.PreShutdown> { serverStopping = true }
    }

    private fun process() {
        if (exitArmed) {
            skipCountdownIfEmpty()
            checkExit()
        }
        if (++tick % POLL_TICKS != 0) return
        readAndDelete(UPDATE_FILE)?.let(::handleUpdate)
        readAndDelete(CMD_FILE)?.let(::handleCommand)
    }

    private fun handleUpdate(body: String) {
        val trimmed = body.trim().lowercase()
        // "now": immediate graceful save + exit (the countdown path with the shortest timer).
        val seconds =
            if (trimmed == "now") 1
            else trimmed.ifEmpty { "$DEFAULT_SECONDS" }.toIntOrNull() ?: DEFAULT_SECONDS
        if (seconds <= 0) {
            if (update.state != GameUpdate.State.Updating) update.clear()
            exitArmed = false
            logger.info { "Update countdown cancelled via $UPDATE_FILE." }
            return
        }
        val cycles = (seconds * 1000 / CYCLE_MILLIS).coerceIn(1, 65535)
        update.startCountdown(cycles)
        exitArmed = true
        val text = "Server restarting in ${formatDuration(seconds)} for an update."
        for (player in playerList) {
            MiscOutput.updateRebootTimer(player, cycles)
            player.mes(text)
        }
        logger.info { "Update countdown started via $UPDATE_FILE: ${seconds}s ($cycles cycles)." }
    }

    /** Ryan: if everyone has logged out during a countdown, don't wait for the timer. */
    private fun skipCountdownIfEmpty() {
        val state = update.state
        if (state !is GameUpdate.State.Countdown || playerList.any()) return
        if (state.current > 1) {
            logger.info { "Server empty during countdown; updating now (${state.current} cycles early)." }
            state.current = 1
        }
    }

    private fun checkExit() {
        if (update.state != GameUpdate.State.Updating) return
        // Give logouts (and their saves) time to complete before exiting.
        if (playerList.any() && ++updatingTicks < MAX_LOGOUT_WAIT_TICKS) return
        // Last chance: anyone still registered (stuck/failed logout) gets a forced save first.
        if (playerList.any() || lastChance != null) {
            val gate = lastChance ?: ShutdownSaveGate<Player>(MAX_SAVE_WAIT_TICKS).also { lastChance = it }
            val queued = gate.forceSaveOnce(playerList.toList(), ::forceSave)
            if (queued > 0) logger.warn { "Update exit: forced last-chance save for $queued stuck player(s)." }
            if (!gate.readyToExit()) return
            when (unconfirmedSaves(gate.pendingSaves, serverStopping)) {
                UnconfirmedSaves.None -> {}
                UnconfirmedSaves.LeftToShutdown ->
                    logger.info { "Update exit: ${gate.pendingSaves} forced save(s) left to the shutdown, which writes the save queue." }
                UnconfirmedSaves.Unconfirmed -> logger.error { "Update exit: ${gate.pendingSaves} forced save(s) unconfirmed." }
            }
        }
        exitArmed = false
        logger.info { "Update countdown finished; exiting for the server loop to restart." }
        SafeServiceExit.terminate()
    }

    private fun forceSave(player: Player, done: () -> Unit) {
        val callback = AccountSaveCallback { response ->
            if (response is AccountSaveResponse.Success) {
                logger.info { "Last-chance save ok for '${player.username}'." }
            } else {
                logger.error { "Last-chance save failed for '${player.username}': $response" }
            }
            done()
        }
        saver.queue(AccountSaveRequest(player.accountId, player.characterId, player, callback))
    }

    private fun handleCommand(body: String) {
        when (val cmd = body.trim().lowercase()) {
            "status" -> writeStatus()
            "unboundops" ->
                unboundOps.dumpAsync().thenAccept { logger.info { "unboundops via $CMD_FILE: $it" } }
            else -> logger.warn { "Ignoring $CMD_FILE command not on the allow-list: '$cmd'." }
        }
    }

    private fun writeStatus() {
        val text =
            "players=${playerList.count()}\nnpcs=${npcList.count()}\nupdate=${update.state}\ntick=$tick\n"
        val out = Path.of(".data", "logs", "server-status.txt")
        runCatching { Files.writeString(out, text) }
            .onFailure { logger.error(it) { "Failed writing $out." } }
    }

    private fun readAndDelete(name: String): String? {
        val path = dir.resolve(name)
        if (!Files.exists(path)) return null
        return runCatching { Files.readString(path).also { Files.delete(path) } }
            .onFailure { logger.error(it) { "Failed reading control file $path." } }
            .getOrNull()
    }

    private fun formatDuration(seconds: Int): String =
        if (seconds % 60 == 0) {
            val m = seconds / 60
            "$m minute${if (m == 1) "" else "s"}"
        } else {
            "$seconds seconds"
        }

    private companion object {
        const val UPDATE_FILE = "rsmod-server.update"
        const val CMD_FILE = "rsmod-server.cmd"
        const val DEFAULT_SECONDS = 120
        const val CYCLE_MILLIS = 600
        const val POLL_TICKS = 5
        const val MAX_LOGOUT_WAIT_TICKS = 50
        /** Up to 30 s for forced saves to call back before exiting anyway. */
        const val MAX_SAVE_WAIT_TICKS = 50
    }
}
