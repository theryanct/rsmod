package org.rsmod.api.shops

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType

/**
 * QUEST BLOCK 6b: quest-gated shop items (Ryan 2026-11-29 building blocks). OSRS keeps a gated
 * item on the shelf and refuses the purchase ("You need to complete X to buy that."), like the
 * skillcapes' 99 check. A quest injects this and registers a refusal for the obj (any shop):
 * ```
 * buyGates.register(objs.rune_platebody) { p -> if (p.isQuestComplete(DRAGON_SLAYER)) null else "..." }
 * ```
 * The refusal returns the message to show, or null to allow. Whole-shop gates stay the quest
 * framework's ShopGates. Injected (one per injector: no static state).
 */
@Singleton
public class ShopBuyGates @Inject constructor() {
    // transient: refusals registered at startup (config, not per-player state).
    private val gates = ConcurrentHashMap<Int, (Player) -> String?>()

    public fun register(obj: ObjType, refusal: (Player) -> String?) {
        check(gates.putIfAbsent(obj.id, refusal) == null) {
            "ShopBuyGates: two gates for obj ${obj.internalName}"
        }
    }

    /** Why [player] can't buy [obj], or null when they can. */
    public fun refusal(player: Player, obj: ObjType): String? = gates[obj.id]?.invoke(player)
}
