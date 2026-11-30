package org.rsmod.api.obj.plugin

import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Listeners told about every ground obj a player takes with the default Take (diary "collect N
 * X" tasks): the player, the obj type id, where it lay and how many. Registered at startup.
 */
public object ObjTakeHooks {
    public fun interface Listener {
        public fun taken(player: Player, obj: Int, at: CoordGrid, count: Int)
    }

    private val listeners = mutableListOf<Listener>()

    public fun register(listener: Listener) {
        listeners += listener
    }

    internal fun notify(player: Player, obj: Int, at: CoordGrid, count: Int) {
        for (listener in listeners) listener.taken(player, obj, at, count)
    }
}
