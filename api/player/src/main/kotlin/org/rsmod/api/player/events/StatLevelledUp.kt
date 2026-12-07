package org.rsmod.api.player.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType

/**
 * Published once per level-up announcement (LevelUpScript) when [player]'s base [stat] rises from
 * [previous] to [level]. A multi-level jump publishes one event covering every level gained.
 */
public class StatLevelledUp(
    public val player: Player,
    public val stat: StatType,
    public val previous: Int,
    public val level: Int,
) : UnboundEvent
