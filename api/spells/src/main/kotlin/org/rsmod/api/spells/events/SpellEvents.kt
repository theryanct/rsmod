package org.rsmod.api.spells.events

import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType

/**
 * A combat spell [spell] (its spellbook obj, e.g. `objs.spell_ice_barrage`) cast by [caster] landed
 * on [target] (not a splash). Published by the spell attack when the hit is queued.
 */
public class SpellHitEvent(
    public val caster: Player,
    public val target: PathingEntity,
    public val spell: ObjType,
) : UnboundEvent

/**
 * Castle Wars: [player]'s Ice Barrage hit [target], an opponent of the other team inside the arena
 * (an npc opponent counts: Ardougne Elite task "Cast Ice Barrage on another player within Castle
 * Wars", manager 12-07). Published by the Castle Wars content; the diaries subscribe.
 */
public class CastleWarsBarrageEvent(public val player: Player, public val target: PathingEntity) :
    UnboundEvent
