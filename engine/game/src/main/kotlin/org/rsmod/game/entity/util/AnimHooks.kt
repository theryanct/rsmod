package org.rsmod.game.entity.util

import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.type.seq.SeqType

/**
 * Observes every seq / spotanim an entity is given (player or npc), after the engine accepted it.
 * One listener at most (content's anim log installs it at startup). A listener must be cheap and
 * must never throw into gameplay: [PathingEntityCommon] swallows its exceptions.
 */
public interface AnimListener {
    public fun seq(entity: PathingEntity, seq: SeqType)

    public fun spotanim(entity: PathingEntity, spot: Int)
}

public object AnimHooks {
    @Volatile public var listener: AnimListener? = null
}
