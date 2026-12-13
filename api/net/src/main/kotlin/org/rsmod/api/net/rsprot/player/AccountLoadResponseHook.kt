package org.rsmod.api.net.rsprot.player

import com.github.michaelbull.logging.InlineLogger
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import net.rsprot.protocol.api.login.GameLoginResponseHandler
import net.rsprot.protocol.loginprot.incoming.util.AuthenticationType
import net.rsprot.protocol.loginprot.incoming.util.LoginBlock
import net.rsprot.protocol.loginprot.outgoing.LoginResponse
import net.rsprot.protocol.loginprot.outgoing.util.AuthenticatorResponse
import org.rsmod.api.account.character.main.CharacterAccountData
import org.rsmod.api.account.loader.request.AccountLoadAuth
import org.rsmod.api.account.loader.request.AccountLoadCallback
import org.rsmod.api.account.loader.request.AccountLoadResponse
import org.rsmod.api.account.loader.request.isNewAccount
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.vars.boolVarBit
import org.rsmod.api.realm.RealmConfig
import org.rsmod.api.registry.account.AccountRegistry
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.player.isSuccess
import org.rsmod.events.EventBus
import org.rsmod.game.GameUpdate
import org.rsmod.game.GameUpdate.Companion.isCountdown
import org.rsmod.game.GameUpdate.Companion.isUpdating
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.type.mod.UnpackedModLevelType

class AccountLoadResponseHook(
    private val world: Int,
    private val config: RealmConfig,
    private val update: GameUpdate,
    private val eventBus: EventBus,
    private val accountRegistry: AccountRegistry,
    private val playerRegistry: PlayerRegistry,
    private val devModeModLevel: UnpackedModLevelType,
    private val loginBlock: LoginBlock<AuthenticationType>,
    private val channelResponses: GameLoginResponseHandler<Player>,
    private val inputPassword: CharArray,
    private val verifyPassword: (String, CharArray) -> Boolean,
    private val verifyTotp: (CharArray, String) -> Boolean,
) : AccountLoadCallback {
    override fun invoke(response: AccountLoadResponse) {
        try {
            handleLoadResponse(response)
        } finally {
            inputPassword.fill('\u0000')
        }
    }

    private fun handleLoadResponse(response: AccountLoadResponse) =
        when (response) {
            is AccountLoadResponse.Ok.NewAccount -> {
                safeQueueLogin(response)
            }
            is AccountLoadResponse.Ok.LoadAccount -> {
                validateAndQueueLogin(response)
            }
            is AccountLoadResponse.Err.AccountNotFound -> {
                writeErrorResponse(LoginResponse.InvalidUsernameOrPassword)
            }
            is AccountLoadResponse.Err.Timeout -> {
                writeErrorResponse(LoginResponse.Timeout)
            }
            is AccountLoadResponse.Err.InternalServiceError -> {
                writeErrorResponse(LoginResponse.LoginServerLoadError)
            }
            is AccountLoadResponse.Err.ShutdownInProgress -> {
                writeErrorResponse(LoginResponse.UpdateInProgress)
            }
            is AccountLoadResponse.Err.Exception -> {
                writeErrorResponse(LoginResponse.UnknownReplyFromLoginServer)
            }
        }

    private fun validateAndQueueLogin(response: AccountLoadResponse.Ok.LoadAccount) {
        // Note: We could move this branch to `handleLoadResponse`, but we intentionally keep it
        // here to mirror the production login flow.
        val ignoreAuthentication = config.ignorePasswords && config.devMode
        if (ignoreAuthentication) {
            logger.debug { "Bypass password and two-factor authentication: enabled" }
        }

        val verifyTwoFactor = response.account.twofaEnabled
        if (verifyTwoFactor) {
            val secret = response.account.twofaSecret
            if (secret == null) {
                writeErrorResponse(LoginResponse.InvalidAuthenticatorCode)
                logger.error { "Two-factor enabled without a stored secret: ${response.account}" }
                return
            }

            val authResponse =
                validateTwoFactor(response.account, response.auth, secret.toCharArray())
            if (!ignoreAuthentication && authResponse != null) {
                writeErrorResponse(authResponse)
                return
            }
        }

        val storedHashedPassword = response.account.hashedPassword
        val passwordVerified = verifyPassword(storedHashedPassword, inputPassword)
        if (!ignoreAuthentication && !passwordVerified) {
            writeErrorResponse(LoginResponse.InvalidUsernameOrPassword)
            return
        }

        // This can occur under extreme circumstances (e.g., power outage) where a new player's
        // character row was created, but their game state was never saved due to a crash before
        // the save could occur (either via logout or another persistence mechanism).
        val isPartialSave = response.account.lastLogout == null
        if (isPartialSave) {
            logger.error {
                "Player has never logged out properly - login aborted: ${response.account}"
            }
            writeErrorResponse(LoginResponse.InvalidSave)
            return
        }

        safeQueueLogin(response)
    }

    private fun validateTwoFactor(
        account: CharacterAccountData,
        auth: AccountLoadAuth,
        secret: CharArray,
    ): LoginResponse? =
        when (auth) {
            is AccountLoadAuth.InitialRequest -> {
                val requiresAuth = requiresTwoFactorAuth(account, auth)
                if (requiresAuth) {
                    LoginResponse.Authenticator
                } else {
                    null
                }
            }
            is AccountLoadAuth.CodeInput -> {
                val correctCode = verifyTotp(secret, auth.otp.toString())
                if (!correctCode) {
                    LoginResponse.InvalidAuthenticatorCode
                } else {
                    null
                }
            }
        }

    private fun requiresTwoFactorAuth(
        account: CharacterAccountData,
        auth: AccountLoadAuth.InitialRequest,
    ): Boolean {
        val requiresImmediateCode =
            when (auth) {
                is AccountLoadAuth.TrustedDevice -> account.knownDevice != auth.identifier
                AccountLoadAuth.UnknownDevice -> true
            }

        if (requiresImmediateCode) {
            return true
        }

        val lastVerified = account.twofaLastVerified ?: return true
        val daysSince = ChronoUnit.DAYS.between(lastVerified, LocalDateTime.now())
        return daysSince >= DAYS_BETWEEN_2FA_VERIFICATION
    }

    private fun safeQueueLogin(response: AccountLoadResponse.Ok) {
        try {
            val player = createPlayer(response).apply { applyConfigTransforms(config) }
            accountRegistry.queueLogin(player, response, ::safeHandleGameLogin)
        } catch (e: Exception) {
            writeErrorResponse(LoginResponse.ConnectFail)
            logger.error(e) { "Could not queue login for account: ${response.account}" }
        }
    }

    private fun createPlayer(fromResponse: AccountLoadResponse.Ok): Player {
        val player = Player()
        for (transform in fromResponse.transforms) {
            transform.apply(player)
        }
        player.ui.setWindowStatus(
            width = loginBlock.width,
            height = loginBlock.height,
            resizable = loginBlock.resizable,
        )
        player.newAccount = fromResponse.isNewAccount()
        return player
    }

    private fun Player.applyConfigTransforms(config: RealmConfig) {
        if (!newAccount) {
            return
        }
        coords = config.spawnCoord
        xpRate = config.baseXpRate
        if (config.autoAssignDisplayNames) {
            displayName = username.toDisplayName()
        }
        if (config.devMode) {
            modLevel = devModeModLevel
        }
    }

    // Since logins are processed on the game thread, we isolate player-specific failures to prevent
    // them from affecting the server. Exceptions are caught, logged, and a generic failure response
    // is sent to the player's channel.
    private fun safeHandleGameLogin(player: Player, loadResponse: AccountLoadResponse.Ok) {
        try {
            handleGameLogin(player, loadResponse)
        } catch (e: Exception) {
            writeErrorResponse(LoginResponse.ConnectFail)
            logger.error(e) { "Error handling login for player: $player" }
        }
    }

    private fun handleGameLogin(player: Player, loadResponse: AccountLoadResponse.Ok) {
        val isOnline = player.isOnline(loadResponse.account.worldId)
        if (isOnline) {
            writeErrorResponse(LoginResponse.Duplicate)
            return
        }

        val slotId = playerRegistry.nextFreeSlot()
        if (slotId == null) {
            writeErrorResponse(LoginResponse.ServerFull)
            return
        }

        val updateState = update.state
        if (updateState.isUpdating()) {
            writeErrorResponse(LoginResponse.UpdateInProgress)
            return
        }

        if (updateState.isCountdown() && updateState.current <= UPDATE_TIMER_REJECT_BUFFER) {
            writeErrorResponse(LoginResponse.UpdateInProgress)
            return
        }

        val response = player.createLoginResponse(slotId, loadResponse.auth)
        val session = channelResponses.writeSuccessfulResponse(response, loginBlock)

        val disconnectionHook = Runnable { player.clientDisconnected.set(true) }
        session.setDisconnectionHook(disconnectionHook)

        // `setDisconnectionHook` will invoke the disconnection hook instantly if the session
        // is not active at this point. Since the channel is no longer connected, we can no-op
        // and return early.
        if (player.clientDisconnected.get()) {
            return
        }

        player.slotId = slotId
        val t0 = System.nanoTime()
        eventBus.publish(SessionStart(player, session))
        val t1 = System.nanoTime()
        val register = playerRegistry.add(player)
        val t2 = System.nanoTime()
        if (register.isSuccess()) {
            val handlers = ArrayList<Pair<String, Long>>()
            eventBus.publishTimed(SessionStateEvent.Login(player)) { n, ns -> handlers += n to ns }
            val t3 = System.nanoTime()
            eventBus.publish(SessionStateEvent.EngineLogin(player))
            val t4 = System.nanoTime()
            val totalMs = (t4 - t0) / 1_000_000
            if (totalMs >= LOGIN_WARN_MS) {
                val top =
                    handlers.sortedByDescending { it.second }.take(8).joinToString(" ") {
                        "${it.first.substringBefore("\$\$Lambda").substringAfterLast('.')}=${it.second / 1_000_000}"
                    }
                val initTop =
                    playerRegistry.lastInitializeTimings
                        .sortedByDescending { it.second }
                        .take(6)
                        .joinToString(" ") {
                            "${it.first.substringBefore("\$\$Lambda").substringAfterLast('.')}=${it.second / 1_000_000}"
                        }
                logger.warn {
                    "Slow login player=${player.username} total=${totalMs}ms " +
                        "sessionStart=${(t1 - t0) / 1_000_000} register=${(t2 - t1) / 1_000_000} " +
                        "login=${(t3 - t2) / 1_000_000} engineLogin=${(t4 - t3) / 1_000_000} " +
                        "handlers=${handlers.size} top: $top | init top: $initTop"
                }
            }
            return
        }
        logger.warn { "Failed to register player: $register (player=$player)" }
        session.requestClose()
    }

    private fun Player.isOnline(lastKnownWorld: Int?): Boolean {
        val loggedInAnotherWorld = lastKnownWorld != null && lastKnownWorld != world
        if (loggedInAnotherWorld) {
            return true
        }
        return playerRegistry.isOnline(userId)
    }

    private fun Player.createLoginResponse(slotId: Int, auth: AccountLoadAuth) =
        LoginResponse.Ok(
            authenticatorResponse = authenticatorResponse(auth),
            staffModLevel = modLevel.clientCode,
            playerMod = modLevel.hasAccessTo(modlevels.moderator),
            index = slotId,
            member = members,
            accountHash = accountHash,
            userId = userId,
            userHash = userHash,
        )

    private fun Player.authenticatorResponse(auth: AccountLoadAuth): AuthenticatorResponse =
        when (auth) {
            is AccountLoadAuth.AuthCodeInputTrusted,
            is AccountLoadAuth.AuthCodeInputUntrusted,
            is AccountLoadAuth.TrustedDevice -> {
                val knownDevice = lastKnownDevice ?: randomInt()
                lastKnownDevice = knownDevice
                AuthenticatorResponse.AuthenticatorCode(knownDevice)
            }
            AccountLoadAuth.UnknownDevice -> AuthenticatorResponse.NoAuthenticator
        }

    private fun writeErrorResponse(response: LoginResponse) {
        channelResponses.writeFailedResponse(response)
    }

    private companion object {
        private const val DAYS_BETWEEN_2FA_VERIFICATION = 30

        /** Once the game update timer hits this value, we reject any further login requests. */
        private const val UPDATE_TIMER_REJECT_BUFFER = 25

        /** Logins at or above this many ms log a per-handler breakdown (slow-cycle diagnosis). */
        private const val LOGIN_WARN_MS = 100L

        private val logger = InlineLogger()

        private var Player.newAccount by boolVarBit(varbits.new_player_account)

        // TODO: Decide how to deal with email login usernames.
        private fun String.toDisplayName(): String {
            return trim().split(Regex(" +")).joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        }

        // The known-device id is a login/session value, not a game roll: SecureRandom, not GameRandom.
        // Same int the client gets as before (no protocol change), just from a CSPRNG.
        @Suppress("konsist.avoid usage of stdlib Random in functions")
        private fun randomInt(): Int = java.security.SecureRandom().nextInt()
    }
}
