package org.rsmod.api.player.interact

import java.util.concurrent.CopyOnWriteArrayList
import org.rsmod.events.HandlerTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid

/**
 * Lets a system take over an npc or loc op for one player without binding the npc/loc itself
 * (a second `onOpNpc1` for an npc that already has a script throws at startup). E.g. a clue step
 * "Talk to Hans" claims Hans's Talk-to only while the player holds that step; everyone else gets
 * Hans's normal script.
 *
 * A claimed op counts as having an op trigger (so the player walks up even if nothing else is
 * bound). Npc claims also run from the ap step within [NPC_AP_RANGE] tiles (shopkeepers behind
 * counters); loc claims suppress the ap trigger and run once adjacent.
 *
 * Precedence: each interceptor has a [HandlerTier] (inferred from its package like script
 * bindings). A GENERIC interceptor (fallback) runs only if nothing is bound for the op; other
 * interceptors win over bound handlers while they claim (see [claimWins]). When several
 * interceptors claim, the highest tier wins (first registered among equals).
 */
public object OpInterceptors {
    public interface NpcOp {
        /** Must be cheap and side-effect free: it is asked on click and again when triggering. */
        public fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean

        public suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp)

        /** Precedence against bound handlers and other interceptors (default: from the package). */
        public val tier: HandlerTier
            get() = HandlerTier.forClass(javaClass)

        /** Shown by `::unboundops` for the ops [auditCovers] reports. */
        public val auditName: String
            get() = javaClass.simpleName

        /**
         * For `::unboundops` (no player): `true` if this may claim [op] (1-5) on an npc of [type]
         * at [coords], so the audit lists it as covered instead of unbound. Default: never.
         */
        public fun auditCovers(type: UnpackedNpcType, coords: CoordGrid, op: Int): Boolean = false
    }

    public interface LocOp {
        public fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean

        public suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp)

        /** Precedence against bound handlers and other interceptors (default: from the package). */
        public val tier: HandlerTier
            get() = HandlerTier.forClass(javaClass)

        /** Shown by `::unboundops` for the ops [auditCovers] reports. */
        public val auditName: String
            get() = javaClass.simpleName

        /**
         * For `::unboundops` (no player): `true` if this may claim [op] (1-5) on a loc of [type]
         * with [shape] at [coords] when nothing else binds it. Default: never.
         */
        public fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            false

        /**
         * [auditCovers] for a multiloc form: [type] is the form shown, [base] the type placed on
         * the map (a parent's rows may be keyed on it). Default: [auditCovers] on [type].
         */
        public fun auditCovers(
            type: UnpackedLocType,
            base: UnpackedLocType,
            shape: Int,
            coords: CoordGrid,
            op: Int,
        ): Boolean = auditCovers(type, shape, coords, op)
    }

    /** How close a claimed npc op runs from (the GE clerk / counter npc distance). */
    public const val NPC_AP_RANGE: Int = 2

    private val npcOps = CopyOnWriteArrayList<NpcOp>()
    private val locOps = CopyOnWriteArrayList<LocOp>()

    /**
     * Call from a plugin's `startup()`. A later registration of the same interceptor class replaces
     * the earlier one (a restarted plugin, or each game-test scope, must not leave a stale instance
     * that keeps winning the "first registered" tie with its old dependencies).
     */
    public fun register(interceptor: NpcOp) {
        npcOps.removeIf { it.javaClass == interceptor.javaClass }
        npcOps += interceptor
    }

    /** Call from a plugin's `startup()`; replaces an earlier instance of the same class. */
    public fun register(interceptor: LocOp) {
        locOps.removeIf { it.javaClass == interceptor.javaClass }
        locOps += interceptor
    }

    /**
     * Drops every interceptor, for test worlds only (as [org.rsmod.api.player.dig.DigSpots.clear]):
     * these lists are process-wide, and a game-test world built after another in the same JVM would
     * otherwise keep the earlier worlds' interceptors, acting on their repositories. Each world's
     * scripts register theirs again from `startup()`. A running server registers once. Public only
     * because the test scope lives in another module.
     */
    public fun clear() {
        npcOps.clear()
        locOps.clear()
    }

    /** Every interceptor now registered (test support: the booted test server's, see [restore]). */
    public class Snapshot internal constructor(
        internal val npc: List<NpcOp>,
        internal val loc: List<LocOp>,
    ) {
        public val size: Int
            get() = npc.size + loc.size
    }

    public fun snapshot(): Snapshot = Snapshot(npcOps.toList(), locOps.toList())

    /** Replaces every interceptor with [snapshot]'s (test support: a later world [clear]ed them). */
    public fun restore(snapshot: Snapshot) {
        clear()
        npcOps += snapshot.npc
        locOps += snapshot.loc
    }

    public fun npc(player: Player, npc: Npc, op: InteractionOp): NpcOp? =
        highest(npcOps, { it.tier }) { it.claims(player, npc, op) }

    public fun loc(player: Player, loc: BoundLocInfo, op: InteractionOp): LocOp? =
        highest(locOps, { it.tier }) { it.claims(player, loc, op) }

    /** Highest-tier element matching [claims]; first registered among equal tiers. */
    private inline fun <T> highest(list: List<T>, tier: (T) -> HandlerTier, claims: (T) -> Boolean): T? {
        var best: T? = null
        var bestTier: HandlerTier? = null
        for (e in list) {
            val t = tier(e)
            if (bestTier != null && t <= bestTier) continue
            if (claims(e)) {
                best = e
                bestTier = t
            }
        }
        return best
    }

    /**
     * True if a claim at [claimTier] should run instead of a bound handler at [boundTier] (null =
     * nothing bound). Generic fallbacks (doors, ladders, take, containers, transports) only run
     * when nothing is bound. Other interceptors are per-player, state-gated claims (a clue step,
     * a quest stage) and keep priority over static bindings while they claim.
     */
    public fun claimWins(claimTier: HandlerTier, boundTier: HandlerTier?): Boolean =
        boundTier == null || claimTier != HandlerTier.GENERIC

    /** `::unboundops`: the name of the first interceptor that may claim this npc op, or null. */
    public fun auditNpc(type: UnpackedNpcType, coords: CoordGrid, op: Int): String? =
        npcOps.firstOrNull { it.auditCovers(type, coords, op) }?.auditName

    /** `::unboundops`: the name of the first interceptor that may claim this loc op, or null. */
    public fun auditLoc(
        type: UnpackedLocType,
        shape: Int,
        coords: CoordGrid,
        op: Int,
        base: UnpackedLocType = type,
    ): String? = locOps.firstOrNull { it.auditCovers(type, base, shape, coords, op) }?.auditName
}
