package org.rsmod.api.player.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player

/**
 * Asks the shared dig (quests' SpadeDig: needs a carried or belted spade) to run for [player];
 * published by the inventory tab button's "Dig" op (bank module, with the other stone ops).
 */
public class DigRequest(public val player: Player) : UnboundEvent
