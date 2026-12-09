package org.rsmod.api.player.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player

/**
 * Asks the world map (content/interfaces/gameframe WorldMapScript) to open for [player] with its
 * flag marker at [coord] (packed CoordGrid); published by the quest list's "Show on map" op.
 */
public class WorldMapFlagRequest(public val player: Player, public val coord: Int) : UnboundEvent
