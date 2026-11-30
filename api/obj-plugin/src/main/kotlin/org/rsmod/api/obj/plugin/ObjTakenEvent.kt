package org.rsmod.api.obj.plugin

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Published when [player] takes [count] of ground obj type [obj] from [at] with the default Take
 * (diary "collect N X" tasks count these).
 */
public class ObjTakenEvent(
    public val player: Player,
    public val obj: Int,
    public val at: CoordGrid,
    public val count: Int,
) : UnboundEvent
