package org.rsmod.content.skills.farming

import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType

/**
 * The farming clock: wall-clock minutes (growth is real time, 1x), plus [skewMinutes], which only
 * integration tests set (a quest playthrough can't wait 40 minutes for onions).
 */
public object FarmingClock {
    /** Minutes added to the wall clock. Always 0 in play; tests reset it in `finally`. */
    @Volatile public var skewMinutes: Int = 0

    public fun nowMinutes(): Int = (System.currentTimeMillis() / 60_000L).toInt() + skewMinutes

    /**
     * Seconds since [SECONDS_EPOCH] (2026-01-01 UTC; an Int for decades), skewed like [nowMinutes]:
     * for respawns shorter than a growth cycle (the farmed redwood's sides, 200 ticks).
     */
    public fun nowSeconds(): Int =
        (System.currentTimeMillis() / 1_000L - SECONDS_EPOCH).toInt() + skewMinutes * 60

    private const val SECONDS_EPOCH: Long = 1_767_225_600L

    /** Wiki "Growth tick": farming advances every 5 minutes. */
    public const val GROWTH_TICK_MINUTES: Int = 5
}

/**
 * Hooks for quests that use the ordinary farming patches (Garden of Tranquillity's gardeners want
 * crops grown in their own patches). Patch keys are [FarmingData] patch keys, e.g.
 * `morytania_veg1`, `ardougne_veg2`, `falador_flower`; crop keys e.g. `onion`, `marigold`.
 */
public object FarmingHooks {
    private val refreshListeners = LinkedHashMap<String, (Player) -> Unit>()

    /** Listeners run on every farming refresh (login and every few seconds), keyed by owner. */
    public val onRefresh: Collection<(Player) -> Unit>
        get() = refreshListeners.values

    /** Adds (or, on a re-boot, replaces) [owner]'s refresh listener. */
    public fun register(owner: String, listener: (Player) -> Unit) {
        refreshListeners[owner] = listener
    }

    private val planted = ConcurrentHashMap<String, (Player, String, String) -> Unit>()
    private val payVetoes = ConcurrentHashMap<Int, suspend ProtectedAccess.(Npc) -> Boolean>()

    @Volatile internal var cropReader: ((Player, String) -> String?)? = null
    @Volatile internal var grownReader: ((Player, String) -> Boolean)? = null
    @Volatile internal var refresher: ((Player) -> Unit)? = null

    /**
     * Calls [listener] after the player plants [crop] in [patch]. [owner] names the listener (a
     * re-registration with the same owner replaces it, so a reloaded script never doubles up).
     */
    public fun onPlanted(owner: String, listener: (player: Player, patch: String, crop: String) -> Unit) {
        planted[owner] = listener
    }

    /**
     * [veto] runs first when the player uses "Pay" on [gardener]; returning `true` stops the
     * payment (it is expected to say why). One veto per gardener, the last one registered wins.
     */
    public fun vetoPay(gardener: NpcType, veto: suspend ProtectedAccess.(Npc) -> Boolean) {
        payVetoes[gardener.id] = veto
    }

    private val patchVetoes = ConcurrentHashMap<String, suspend ProtectedAccess.() -> Boolean>()

    /**
     * [veto] runs first on any op or item use on the [FarmingData] patch [patch] (a key); `true`
     * stops it (it is expected to say why). For patches a quest unlocks (Ribbiting Tale: Locus Oasis).
     */
    public fun vetoPatch(patch: String, veto: suspend ProtectedAccess.() -> Boolean) {
        patchVetoes[patch] = veto
    }

    /** The crop key growing in [patch], or null (empty, weeds, or farming not loaded). */
    public fun cropIn(player: Player, patch: String): String? = cropReader?.invoke(player, patch)

    /** Whether [patch] holds a fully grown crop (ready to harvest or check). */
    public fun isGrown(player: Player, patch: String): Boolean =
        grownReader?.invoke(player, patch) ?: false

    /** Re-runs the farming refresh now: growth, seedlings, quest patches and the client varbits. */
    public fun refresh(player: Player) {
        refresher?.invoke(player)
    }

    internal fun firePlanted(player: Player, patch: String, crop: String) {
        for (listener in planted.values) listener(player, patch, crop)
    }

    internal suspend fun ProtectedAccess.vetoesPatch(patch: String): Boolean =
        patchVetoes[patch]?.invoke(this) ?: false

    internal suspend fun ProtectedAccess.vetoesPay(npc: Npc): Boolean =
        payVetoes[npc.type.id]?.invoke(this, npc) ?: false
}
