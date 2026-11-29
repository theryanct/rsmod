package org.rsmod.api.player.features

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.objtx.TransactionResultList

/**
 * Adds a gathered product (logs, ore, fish, essence, loot) to the inventory: as a note when the
 * "Noted gathering" feature is on and the obj has a noted form (objs without one, and stackables,
 * are added as they are).
 */
public fun ProtectedAccess.invAddGathered(
    type: ObjType,
    count: Int = 1,
): TransactionResultList<InvObj> =
    invAdd(inv, type, count, cert = player.isFeatureOn(Feature.NotedGathering))

/**
 * Gathering's "inventory too full" check: `false` while there is a free slot, or when noted
 * gathering is on and every one of [products] (all the action can yield) already has a note
 * stack to grow, so no roll can come up with nowhere to go.
 */
public fun ProtectedAccess.invFullForGathering(
    objTypes: ObjTypeList,
    products: Collection<ObjType>,
): Boolean {
    if (!inv.isFull()) {
        return false
    }
    if (!player.isFeatureOn(Feature.NotedGathering)) {
        return true
    }
    return products.isEmpty() || !products.all { product -> gatheredStacksInto(objTypes, product) }
}

/**
 * Adds a secondary gathered item (gem, extra ore, nest, loot line) like [invAddGathered]; what
 * does not fit falls to the floor under the player (OSRS: no room = dropped) instead of being
 * lost. Returns `true` when all of it went into the inventory.
 */
public fun ProtectedAccess.invAddGatheredOrDrop(
    objTypes: ObjTypeList,
    repo: ObjRepository,
    product: ObjType,
    count: Int = 1,
): Boolean {
    if (invAddGathered(product, count).success) {
        return true
    }
    val base = objTypes[product]
    val drop = if (player.isFeatureOn(Feature.NotedGathering)) objTypes.cert(base) else base
    if (drop.isStackable) {
        invAddOrDrop(repo, drop, count)
    } else {
        repeat(count) { invAddOrDrop(repo, drop, 1) }
    }
    return false
}

/**
 * Whether [invAddGathered] of [product] would grow a stack already held, so it needs no free slot:
 * only with noted gathering on, when the product's note (or the product itself, if stackable) is
 * already in the inventory. With the feature off this is always `false`, so the skill's own
 * full-inventory rule is unchanged.
 */
public fun ProtectedAccess.gatheredStacksInto(objTypes: ObjTypeList, product: ObjType): Boolean {
    if (!player.isFeatureOn(Feature.NotedGathering)) {
        return false
    }
    val base = objTypes[product]
    val target = objTypes.cert(base)
    return (target.id != base.id || base.isStackable) && invTotal(inv, target) > 0
}
