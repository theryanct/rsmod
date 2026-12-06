package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecCoord
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Boss arenas (Ryan: no instances; the boss's real static map squares). A spec's `[arena]` gives the
 * box, the boss spawn, the safe logout spot and its reset rules:
 * - `on_enter` / `on_enter_if_empty`: [BossArenas.enter] (called by the entry: dig, loc op, teleport)
 *   resets the boss (always / only when nobody else is inside).
 * - `on_leave` / `on_death`: a player soft timer notices the player is no longer inside (walked
 *   out, climbed out, died and respawned elsewhere); the boss resets once the arena is empty.
 * - `on_logout`: the player is saved at `safe_logout` and the boss resets once the arena is empty,
 *   so a relog never finds a half-dead boss or stale special/phase state.
 *
 * A reset heals the boss to full, clears its target, puts it back on its spawn and runs the boss's
 * [BossArenas.onReset] hooks (special/phase state).
 */
public class BossArenaScript
@Inject
constructor(
    private val npcList: NpcList,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        val arenas = BossSpecLoader.loadAll().filter { it.arena.southWest != null }
        BossArenas.install(arenas, ::enter)
        onPlayerSoftTimer(ArenaTimers.inside) { tick(player) }
        onPlayerLogin {
            arenaAt(player.coords)?.let { spec ->
                spec.arena.safeLogout?.let { player.coords = it.grid() }
                player.softTimer(ArenaTimers.inside, CHECK_TICKS)
            }
        }
        onPlayerLogout {
            val spec = arenaAt(player.coords) ?: return@onPlayerLogout
            if ("on_logout" in spec.arena.reset) {
                spec.arena.safeLogout?.let { player.coords = it.grid() }
                if (isEmpty(spec, except = player)) reset(spec)
            }
        }
    }

    private fun enter(player: Player, spec: BossSpec) {
        val rules = spec.arena.reset
        if ("on_enter" in rules || ("on_enter_if_empty" in rules && isEmpty(spec, except = player))) {
            reset(spec)
        }
        player.softTimer(ArenaTimers.inside, CHECK_TICKS)
    }

    private fun tick(player: Player) {
        if (arenaAt(player.coords) != null) return
        player.clearSoftTimer(ArenaTimers.inside)
        for (spec in BossArenas.specs) {
            val rules = spec.arena.reset
            if (("on_leave" in rules || "on_death" in rules) && isEmpty(spec, except = player)) {
                reset(spec)
            }
        }
    }

    private fun arenaAt(coords: CoordGrid): BossSpec? = BossArenas.specs.firstOrNull { it.contains(coords) }

    private fun isEmpty(spec: BossSpec, except: Player): Boolean =
        players.none { it !== except && spec.contains(it.coords) }

    /** Heals every live form of the boss inside its arena and puts it back on its spawn. */
    internal fun reset(spec: BossSpec) {
        val names = setOf(spec.npc.main) + spec.npc.variants
        for (npc in bossNpcs(spec, names)) {
            npc.hitpoints = npc.baseHitpointsLvl
            npc.resetMode()
            spec.arena.spawn?.let { npc.telejump(collision, it.grid()) }
        }
        BossArenas.resetHooks[spec.key]?.forEach { it() }
    }

    private fun bossNpcs(spec: BossSpec, names: Set<String>): List<Npc> =
        npcList.filter { it.type.internalName in names && it.hitpoints > 0 && spec.contains(it.coords) }

    private companion object {
        const val CHECK_TICKS = 4
    }
}

/** The arenas of every loaded boss spec, and the hooks boss scripts use. */
public object BossArenas {
    internal var specs: List<BossSpec> = emptyList()
    private var enterAction: ((Player, BossSpec) -> Unit)? = null
    internal val resetHooks = HashMap<String, MutableList<() -> Unit>>()

    internal fun install(specs: List<BossSpec>, enter: (Player, BossSpec) -> Unit) {
        this.specs = specs
        this.enterAction = enter
        resetHooks.clear()
    }

    /** The player has entered boss [key]'s arena (call after moving them in). */
    public fun enter(player: Player, key: String) {
        val spec = specs.firstOrNull { it.key == key } ?: return // BossArenaScript not loaded (tests)
        enterAction?.invoke(player, spec)
    }

    /** Runs [hook] on every reset of boss [key] (clear special/phase state). */
    public fun onReset(key: String, hook: () -> Unit) {
        resetHooks.getOrPut(key) { ArrayList() } += hook
    }
}

internal fun BossSpec.contains(coords: CoordGrid): Boolean {
    val sw = arena.southWest ?: return false
    val ne = arena.northEast ?: return false
    return coords.level == sw.level && coords.x in sw.x..ne.x && coords.z in sw.z..ne.z
}

internal fun SpecCoord.grid(): CoordGrid = CoordGrid(x, z, level)

internal object ArenaTimers : TimerReferences() {
    /** Custom timer (65731, world range): is the player still inside a boss arena? */
    val inside = find("boss_arena")
}
