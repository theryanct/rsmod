package org.rsmod.api.game.process

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.db.gateway.GameDbSynchronizer
import org.rsmod.api.game.process.player.PlayerLogoutProcessor
import org.rsmod.api.registry.account.AccountRegistry
import org.rsmod.events.EventBus
import org.rsmod.game.GameProcess
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.server.services.util.Deadline

public class MainGameProcess
@Inject
constructor(
    private val gameCycle: GameCycle,
    private val eventBus: EventBus,
    private val playerList: PlayerList,
    private val dbSync: GameDbSynchronizer,
    private val accountRegistry: AccountRegistry,
    private val logoutProcessor: PlayerLogoutProcessor,
) : GameProcess {
    /** Stays false when the game thread hung during [preShutdown]. */
    @Volatile private var preShutdownDone = false

    override fun startup() {
        eventBus.publish(GameLifecycle.Startup)
    }

    override fun cycle() {
        gameCycle.tick()
    }

    override fun preShutdown() {
        val deadline = Deadline(PRE_SHUTDOWN_MAX_MILLIS)
        setShutdownFlags()
        try {
            // Inside the try: a listener that throws still leaves the saves below to run.
            eventBus.publish(GameLifecycle.PreShutdown)
            fastForwardServices()
            fastForwardCycles(deadline)
        } finally {
            // On the game thread, so this is a full logout: the scripts' logout handlers run too.
            saveRemainingPlayers(includeLeaving = false, logoutProcessor::process)
        }
        preShutdownDone = true
    }

    override fun shutdown() {
        // Normally nobody is left. If the game thread hung, [preShutdown] did not get to the saves:
        // save those players as they are, as the autosave does, without running game scripts here.
        // That includes players whose logout had begun: it may be their logout handler that hung,
        // before their save was queued. Saving a player twice does no harm.
        saveRemainingPlayers(includeLeaving = !preShutdownDone, accountRegistry::queueLogout)
        eventBus.publish(GameLifecycle.Shutdown)
    }

    private fun setShutdownFlags() {
        for (player in playerList) {
            player.pendingShutdown = true
        }
    }

    // Delegates to services to perform fast-forward shutdown. This function may block while
    // services complete their shutdown logic.
    private fun fastForwardServices() {
        dbSync.blockingFastForwardShutdown()
    }

    private fun fastForwardCycles(deadline: Deadline) {
        repeat(SHUTDOWN_MAX_SIMULATIONS) {
            // At least one: that is where players normally log out.
            cycle()
            if (deadline.remainingMillis() <= 0) return
        }
    }

    private fun saveRemainingPlayers(includeLeaving: Boolean, save: (Player) -> Unit) {
        // Slot by slot: the list's iterator can throw if a game thread that hung wakes up now.
        val players = (0 until playerList.capacity).mapNotNull { playerList[it] }
        val remaining =
            players.forceSaveRemaining(includeLeaving) { player ->
                try {
                    save(player)
                } catch (e: Exception) {
                    // The others must still be saved.
                    logger.error(e) { "Could not queue the shutdown save for '${player.username}'." }
                }
            }
        if (remaining.isNotEmpty()) {
            // Log up to 250 player names to avoid creating excessively large log entries.
            val names = remaining.take(250).joinToString { "'${it.username}'" }
            logger.error {
                "${remaining.size} players were unable to logout properly, saving them now: $names"
            }
        }
    }

    private companion object {
        /**
         * The maximum number of [GameCycle.tick] functions that will be called in a tight,
         * non-delayed loop before the server is shutdown.
         *
         * This is a safeguard to ensure any pending actions in the server are handled appropriately
         * and that players are gracefully logged out before the server shuts down.
         */
        private const val SHUTDOWN_MAX_SIMULATIONS = 1024

        /**
         * On a slow machine the fast-forwarded cycles stop after this long, so that [preShutdown] can
         * end within the 30 seconds that the service manager waits for it.
         */
        private const val PRE_SHUTDOWN_MAX_MILLIS = 20_000L
        private val logger = InlineLogger()
    }
}

/**
 * Queues a [save] for every player who is still in the game without a logout under way: stuck in a
 * script, logged in during the shutdown, or left behind by a cycle that failed. Returns them.
 *
 * @param includeLeaving also save the players whose logout is under way.
 */
internal fun List<Player>.forceSaveRemaining(
    includeLeaving: Boolean,
    save: (Player) -> Unit,
): List<Player> {
    val remaining = filter { includeLeaving || !it.loggingOut }
    for (player in remaining) {
        player.loggingOut = true
        save(player)
    }
    return remaining
}
