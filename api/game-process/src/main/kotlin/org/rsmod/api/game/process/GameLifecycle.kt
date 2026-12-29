package org.rsmod.api.game.process

import org.rsmod.events.UnboundEvent

public sealed class GameLifecycle : UnboundEvent {
    public data object Startup : GameLifecycle()

    public data object StartCycle : GameLifecycle()

    public data object LateCycle : GameLifecycle()

    public data object EndCycle : GameLifecycle()

    /**
     * The server is stopping: published once, at the start of the fast-forwarded cycles before
     * the services shut down (the account saver then writes every save still queued).
     */
    public data object PreShutdown : GameLifecycle()

    public data object Shutdown : GameLifecycle()

    public data object UpdateInfo : GameLifecycle()
}
