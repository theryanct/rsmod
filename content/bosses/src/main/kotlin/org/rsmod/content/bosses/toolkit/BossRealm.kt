package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.clearMapFlag
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A boss arena's twin realm and its sanity bar (`[arena] realm`, `[arena] sanity`; SCHEMA.md). Both are opt-in: a spec
 * without them is untouched, and this script binds nothing for it.
 *
 * - `realm`: the arena's area has a twin `offset` tiles away on the static map, the same level (the Whisperer's Shadow
 *   Realm: x − 256, her arena region 10595 and its twin 9571; no instance). The held `item`'s `op` moves a player
 *   inside the arena to the twin tile and back. The twin counts as inside the arena everywhere ([BossSpec.contains]:
 *   resets, safe logout, area damage). `allowed_varbit` (optional): the op works only while it is above 0;
 *   `visited_varbit` (optional) is set to 1 on the first crossing. The boss's script locks the crossing for a while
 *   ([BossRealm.lock], her specials) and pulls a player into the twin ([BossRealm.pull], her enrage).
 * - `sanity`: while a player is inside, `varbit` holds their sanity, 0-100, shown by `interface` (an overlay). Every
 *   `every_ticks` it goes up `restore` outside the twin, and down `drain` and their Prayer down `prayer_drain` in it.
 *   Hits change it through [BossSanity.change]. At 0 they die after `insane_ticks` unless it rises or they leave.
 *   Leaving, logging out and the arena's reset put it back to 100.
 */
public class BossRealmScript
@Inject
constructor(
    private val players: PlayerList,
    private val registry: PlayerRegistry,
    private val objTypes: ObjTypeList,
    private val varBitTypes: VarBitTypeList,
    private val interfaceTypes: InterfaceTypeList,
    private val bus: EventBus,
) : PluginScript() {
    override fun ScriptContext.startup() {
        val loaded = BossSpecLoader.loadAll()
        val realms = loaded.filter { it.arena.realm.isNotEmpty() }.map { realmOf(it) }
        val sanities = loaded.filter { it.arena.sanity.isNotEmpty() }.map { sanityOf(it) }
        BossRealm.install(realms)
        BossSanity.install(sanities, ::varbitSet)
        for (realm in realms) bindItem(realm)
        // Nobody starts in a twin: a login there (after a logout or a restart that left them in it) is the same tile in
        // the real arena (the twin counts as the arena, so the arena's own login check holds either way). Beside it too:
        // a logout or crash in the tick they walked out of it, before the walk-out's move (review 2cc53051a, 4).
        if (realms.isNotEmpty()) {
            onPlayerLogin {
                for (realm in realms) {
                    if (BossRealm.inTwin(realm, player.coords) || BossRealm.besideTwin(realm.spec, player.coords)) {
                        player.coords = player.coords.translate(-realm.dx, -realm.dz)
                    }
                }
            }
        }
        if (sanities.isNotEmpty()) {
            onEvent<GameLifecycle.StartCycle> { for (s in sanities) tick(s) }
            onPlayerLogout { for (s in sanities) leave(s, player, closeOverlay = false) }
            for (s in sanities) BossArenas.onReset(s.spec.key) { for (p in s.inside.keys.toList()) setSanity(s, p, FULL) }
        }
    }

    /* The realm */

    private fun realmOf(spec: BossSpec): BossRealm.Realm {
        val t = spec.arena.realm
        val (dx, dz) = checkNotNull(spec.realmOffset()) { "boss spec ${spec.key}: arena.realm.offset" }
        return BossRealm.Realm(
            spec = spec,
            dx = dx,
            dz = dz,
            item = t["item"] as String,
            op = t["op"] as String,
            allowed = (t["allowed_varbit"] as? String)?.let { varbit(spec, it) },
            visited = (t["visited_varbit"] as? String)?.let { varbit(spec, it) },
        )
    }

    private fun ScriptContext.bindItem(realm: BossRealm.Realm) {
        val obj = objTypes.values.firstOrNull { it.internalName == realm.item } ?: error("boss spec ${realm.spec.key}: no obj '${realm.item}'")
        val op = obj.iop.indexOfFirst { it.equals(realm.op, ignoreCase = true) } + 1
        when (op) {
            1 -> onOpHeld1(obj) { cross(realm) }
            2 -> onOpHeld2(obj) { cross(realm) }
            3 -> onOpHeld3(obj) { cross(realm) }
            4 -> onOpHeld4(obj) { cross(realm) }
            else -> error("boss spec ${realm.spec.key}: '${realm.item}' has no op '${realm.op}' (its ops: ${obj.iop.toList()})")
        }
    }

    private fun ProtectedAccess.cross(realm: BossRealm.Realm) {
        val here = player.coords
        // Outside its arena, not allowed, or locked: nothing moves. The lines are ours (no Wiki text found).
        if (!realm.spec.contains(here)) {
            mes("Nothing happens.")
            return
        }
        val inTwin = BossRealm.inTwin(realm, here)
        // Going in needs `allowed_varbit`; coming back out never does, so nobody is kept in the twin by it.
        if (!inTwin && realm.allowed != null && player.vars[realm.allowed] <= 0) {
            mes("Nothing happens.")
            return
        }
        // A lock (a special's) holds both ways, for its ticks only: it always runs out.
        if (BossRealm.locked(player)) {
            mes(LOCKED_LINE)
            return
        }
        val dest = if (inTwin) here.translate(-realm.dx, -realm.dz) else here.translate(realm.dx, realm.dz)
        if (!inTwin) realm.visited?.let { VarPlayerIntMapSetter.set(player, it, 1) }
        telejump(dest)
    }

    /* Sanity */

    private fun sanityOf(spec: BossSpec): BossSanity.Sanity {
        val t = spec.arena.sanity
        fun int(k: String, default: Int? = null): Int = (t[k] as? Number)?.toInt() ?: default ?: error("boss spec ${spec.key}: arena.sanity.$k")
        return BossSanity.Sanity(
            spec = spec,
            varbit = varbit(spec, t["varbit"] as String),
            overlay = (t["interface"] as? String)?.let { name ->
                interfaceTypes.values.firstOrNull { it.internalName == name } ?: error("boss spec ${spec.key}: no interface '$name'")
            },
            everyTicks = int("every_ticks"),
            restore = int("restore"),
            drain = int("drain"),
            prayerDrain = int("prayer_drain", 0),
            insaneTicks = int("insane_ticks"),
        )
    }

    private fun tick(s: BossSanity.Sanity) {
        for (player in players) {
            if (!player.isSlotAssigned) continue
            val state = s.inside[player]
            if (!s.spec.contains(player.coords)) {
                if (state != null) {
                    // Walked out of the twin (its way out is as open as the real one's): the same tile on the real map,
                    // so nobody is left in the rest of the other realm, where the item no longer works. Only when they
                    // still stand beside it: a teleport or a death (a respawn) that took them out puts them where it
                    // did, not 256 tiles east of it (review 14260d13b, 2).
                    val realm = BossRealm.of(s.spec.key)
                    if (state.inTwin && realm != null && BossRealm.besideTwin(s.spec, player.coords)) {
                        BossRealm.move(registry, player, player.coords.translate(-realm.dx, -realm.dz))
                    }
                    leave(s, player, closeOverlay = true)
                }
                continue
            }
            val now = player.currentMapClock
            if (state == null) {
                s.inside[player] = BossSanity.State(next = now + s.everyTicks)
                setSanity(s, player, FULL)
                s.overlay?.let { player.ifOpenOverlay(it, components.toplevel_target_overlay_hud, bus) }
                continue
            }
            state.inTwin = BossRealm.inTwinOfSpec(s.spec, player.coords)
            if (now >= state.next) {
                state.next = now + s.everyTicks
                if (BossRealm.inTwinOfSpec(s.spec, player.coords)) {
                    BossSanity.change(player, -s.drain)
                    if (s.prayerDrain > 0 && player.prayerLvl > 0) player.statSub(stats.prayer, constant = s.prayerDrain, percent = 0)
                } else {
                    BossSanity.change(player, s.restore)
                }
            }
            insanity(s, player, state, now)
        }
    }

    /**
     * At 0 sanity: after [BossSanity.Sanity.insaneTicks] still at 0 and inside, a typeless hit of all their hitpoints
     * (ours: the Wiki says only they "will quickly die within 10 ticks").
     */
    private fun insanity(s: BossSanity.Sanity, player: Player, state: BossSanity.State, now: Int) {
        if (player.vars[s.varbit] > 0) {
            state.zeroSince = null
            return
        }
        val since = state.zeroSince ?: now.also { state.zeroSince = it }
        if (now - since < s.insaneTicks) return
        state.zeroSince = null
        player.queueHit(delay = 0, type = HitType.Typeless, damage = player.hitpoints)
    }

    private fun leave(s: BossSanity.Sanity, player: Player, closeOverlay: Boolean) {
        if (s.inside.remove(player) == null) return
        setSanity(s, player, FULL)
        if (closeOverlay) s.overlay?.let { player.ifCloseOverlay(it, bus) }
    }

    private fun setSanity(s: BossSanity.Sanity, player: Player, value: Int) = VarPlayerIntMapSetter.set(player, s.varbit, value)

    private fun varbitSet(player: Player, varbit: VarBitType, value: Int) = VarPlayerIntMapSetter.set(player, varbit, value)

    private fun varbit(spec: BossSpec, name: String): VarBitType =
        varBitTypes.values.firstOrNull { it.internalName == name } ?: error("boss spec ${spec.key}: no varbit '$name'")

    private companion object {
        const val FULL = 100
        /** Ours: no Wiki line for a locked fragment. */
        const val LOCKED_LINE = "It doesn't respond."
    }
}

/** The twin realms of boss arenas ([BossRealmScript]). */
public object BossRealm {
    public class Realm(
        public val spec: BossSpec,
        public val dx: Int,
        public val dz: Int,
        public val item: String,
        public val op: String,
        public val allowed: VarBitType?,
        public val visited: VarBitType?,
    )

    @Volatile private var realms: Map<String, Realm> = emptyMap()
    private val locks: MutableMap<Player, Int> = IdentityHashMap()

    internal fun install(list: List<Realm>) {
        realms = list.associateBy { it.spec.key }
        synchronized(locks) { locks.clear() }
    }

    /** Whether [coords] lie in [spec]'s arena: its area or, with a `realm`, its twin. */
    public fun inArena(spec: BossSpec, coords: CoordGrid): Boolean = spec.contains(coords)

    /** Whether [coords] lie in [spec]'s twin (false without a realm). From the spec alone: no install needed. */
    public fun inTwinOfSpec(spec: BossSpec, coords: CoordGrid): Boolean {
        val (dx, dz) = spec.realmOffset() ?: return false
        return spec.containsBox(coords.translate(-dx, -dz))
    }

    /**
     * Whether [coords] lie within [margin] tiles of [spec]'s twin, on its level: a player who walked out of it this tick
     * or the last (a run is two tiles). A teleport or a respawn lands far from it.
     */
    public fun besideTwin(spec: BossSpec, coords: CoordGrid, margin: Int = WALK_OUT_MARGIN): Boolean {
        for (i in -margin..margin) for (j in -margin..margin) if (inTwinOfSpec(spec, coords.translate(i, j))) return true
        return false
    }

    /**
     * [player] to [to] by the registry (their npc block and zone entry go with them), and their walk stopped: a route
     * kept from before the move would walk them on from the new tile (review 14260d13b, 5).
     */
    public fun move(registry: PlayerRegistry, player: Player, to: CoordGrid) {
        registry.relocate(player, to)
        player.abortRoute()
        player.clearMapFlag()
    }

    /** Tiles beside the twin that still count as walking out of it: running moves two a tick. */
    public const val WALK_OUT_MARGIN: Int = 2

    /** [spec]'s realm, if it has one. */
    public fun of(key: String): Realm? = realms[key]

    /** Whether [coords] lie in [realm]'s twin (its arena's area moved by the offset). */
    public fun inTwin(realm: Realm, coords: CoordGrid): Boolean = inTwinOfSpec(realm.spec, coords)

    /** [player] can't cross for [ticks] ticks (a special's lock-out). */
    public fun lock(player: Player, ticks: Int) {
        synchronized(locks) { locks[player] = player.currentMapClock + ticks }
    }

    public fun locked(player: Player): Boolean =
        synchronized(locks) {
            val until = locks[player] ?: return false
            if (player.currentMapClock >= until) {
                locks.remove(player)
                false
            } else {
                true
            }
        }

    /** Where [player] would be in [key]'s twin (null: not in its real arena or already in the twin). */
    public fun twinTile(key: String, player: Player): CoordGrid? {
        val realm = of(key) ?: return null
        val here = player.coords
        if (!realm.spec.containsBox(here)) return null
        return here.translate(realm.dx, realm.dz)
    }

    /** Pulls [player] into [key]'s twin (her enrage); the boss's script moves them (ProtectedAccess.telejump). */
    public fun pull(player: Player, key: String, move: (CoordGrid) -> Unit): Boolean {
        val dest = twinTile(key, player) ?: return false
        move(dest)
        return true
    }
}

/** Sanity bars of boss arenas ([BossRealmScript]). */
public object BossSanity {
    public class Sanity(
        public val spec: BossSpec,
        public val varbit: VarBitType,
        public val overlay: InterfaceType?,
        public val everyTicks: Int,
        public val restore: Int,
        public val drain: Int,
        public val prayerDrain: Int,
        public val insaneTicks: Int,
    ) {
        internal val inside: MutableMap<Player, State> = IdentityHashMap()
    }

    internal class State(var next: Int, var zeroSince: Int? = null, var inTwin: Boolean = false)

    @Volatile private var sanities: List<Sanity> = emptyList()
    private var set: (Player, VarBitType, Int) -> Unit = { _, _, _ -> }

    internal fun install(list: List<Sanity>, setter: (Player, VarBitType, Int) -> Unit) {
        sanities = list
        set = setter
    }

    /** [player]'s sanity in the arena they stand in (null: in none with a sanity bar). */
    public fun of(player: Player): Int? = sanities.firstOrNull { player in it.inside }?.let { player.vars[it.varbit] }

    /** Changes [player]'s sanity by [delta], kept within 0-100 (tentacles, seeds, souls). */
    public fun change(player: Player, delta: Int) {
        val s = sanities.firstOrNull { player in it.inside } ?: return
        set(player, s.varbit, (player.vars[s.varbit] + delta).coerceIn(0, 100))
    }
}
