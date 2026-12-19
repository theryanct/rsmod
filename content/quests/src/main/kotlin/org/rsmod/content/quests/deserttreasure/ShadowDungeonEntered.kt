package org.rsmod.content.quests.deserttreasure

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Player

/** Published when [player] has climbed down the ladder into the Shadow Dungeon (the diary script's). */
class ShadowDungeonEntered(val player: Player) : UnboundEvent
