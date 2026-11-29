package org.rsmod.game.client

import org.rsmod.game.entity.Player

public interface Client<S, T> {
    public fun close()

    public fun write(message: T)

    /** Messages written so far (the NOOP detector compares it around op scripts). */
    public val writeCount: Long
        get() = 0

    public fun read(player: Player)

    public fun flush()

    public fun flushHighPriority()

    public fun unregister(service: S, player: Player)
}

public interface ClientCycle {
    public fun update(player: Player)

    public fun flush(player: Player)

    public fun release()
}
