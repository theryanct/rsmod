package org.rsmod.api.player.hit.modifier

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder

/**
 * Content hooks for **incoming** hits on players, run by [StandardPlayerHitModifier] after the
 * standard modifications (protection prayers). Empty by default (no-op).
 *
 * Register from a plugin's `startup()`; a modifier may scale or zero [HitBuilder.damage]. For a hit
 * from an npc, [HitBuilder.sourceUid] is that npc's `uid.packed` and [HitBuilder.isFromNpc] is set.
 *
 * ```
 * PlayerHitModifiers.register { target ->
 *     if (isFromNpc && sourceUid == count.uid.packed && garlic in target.inv) damage /= 2
 * }
 * ```
 *
 * The npc-side equivalent is the keyed `NpcHitEvents.Modify` event (`onModifyNpcHit`).
 */
public object PlayerHitModifiers {
    private val modifiers = CopyOnWriteArrayList<HitBuilder.(Player) -> Unit>()

    public fun register(modifier: HitBuilder.(target: Player) -> Unit) {
        modifiers += modifier
    }

    /**
     * Drops every modifier, for test worlds only (as
     * [org.rsmod.api.player.interact.OpInterceptors.clear]): the list is process-wide, and a
     * game-test world built after another in the same JVM would otherwise run the earlier worlds'
     * modifiers on its hits, looking npcs up in their dead npc lists. Each world's scripts register
     * theirs again from `startup()`. A running server registers once.
     */
    public fun clear() {
        modifiers.clear()
    }

    /** Every modifier now registered (test support: the booted test server's, see [restore]). */
    public class Snapshot
    internal constructor(internal val modifiers: List<HitBuilder.(Player) -> Unit>) {
        public val size: Int
            get() = modifiers.size
    }

    public fun snapshot(): Snapshot = Snapshot(modifiers.toList())

    /** Replaces every modifier with [snapshot]'s (test support: a later world [clear]ed them). */
    public fun restore(snapshot: Snapshot) {
        clear()
        modifiers += snapshot.modifiers
    }

    internal fun apply(hit: HitBuilder, target: Player) {
        for (modifier in modifiers) {
            hit.modifier(target)
        }
    }
}
