package org.rsmod.content.bosses.toolkit

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.NpcRespawnedEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecCoord
import org.rsmod.content.bosses.spec.SpecWay
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.game.type.interf.UnpackedInterfaceType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Boss arenas (Ryan: no instances; the boss's real static map squares). A spec's `[arena]` gives the
 * box, the boss spawn, the safe logout spot and its reset rules:
 * - `on_enter` / `on_enter_if_empty`: [BossArenas.enter] (called by the entry: dig, loc op, teleport)
 *   resets the boss (always / only when nobody else is inside).
 * - `on_leave` / `on_death`: a player soft timer notices the player is no longer inside (walked
 *   out, climbed out, died and respawned elsewhere); the boss resets once the arena is empty. A logout
 *   before that check (just out) runs it at once for the arenas that also reset `on_logout`.
 * - `on_logout`: the boss resets once the arena is empty; a spec with `safe_logout` (bosses behind
 *   an entrance, Ryan's rule) also saves the player there, outside the entrance,
 *   so a relog never finds a half-dead boss or stale special/phase state.
 *
 * A reset heals the boss to full, clears its target, puts it back on its spawn and runs the boss's
 * [BossArenas.onReset] hooks (special/phase state).
 *
 * [BossArenas.onSpawn] hooks run each time a boss npc appears: spawned (an on-entry arena's own, a world
 * spawn) and after every respawn, once the respawn has reset it (a boss that starts as something else,
 * like the Kraken's whirlpool).
 */
public class BossArenaScript
@Inject
constructor(
    private val npcList: NpcList,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val locTypes: LocTypeList,
    private val interfaceTypes: InterfaceTypeList,
    private val npcTypes: NpcTypeList,
    private val varBitTypes: VarBitTypeList,
    private val varpTypes: VarpTypeList,
    private val statTypes: StatTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val diaries: AchievementDiaries,
    private val playerRegistry: PlayerRegistry,
) : PluginScript() {
    private val logger = InlineLogger()

    /** `spawn_mode = on_entry` bosses currently out, by spec key (one at a time). */
    private val spawned = HashMap<String, Npc>()

    /** on_entry arenas whose reset waits for their dying boss ([reset]), by spec key: his map clock to give up at. */
    private val waiting = HashMap<String, Int>()
    /** Waiting resets ([waiting]) that go ahead with players inside: [BossArenas.clear]. */
    private val clearing = HashSet<String>()

    /** Spawned bosses whose death is over (their NpcKilledEvent came), until they come up again or go. */
    private val deathsOver: MutableSet<Npc> = Collections.newSetFromMap(IdentityHashMap())

    override fun ScriptContext.startup() {
        val loaded = BossSpecLoader.loadAll()
        val arenas = loaded.filter { it.arena.southWest != null }
        // Ryan: no PER-ENTRY costs (keys, KC doors, anything consumed or re-earned each visit).
        // One-time unlocks (quest/skill) stay. `per_entry_cost` must stay empty: warned and ignored.
        for (spec in arenas) {
            val cost = spec.arena.requires["per_entry_cost"]
            if (cost != null) logger.warn { "boss spec ${spec.key}: [arena] requires.per_entry_cost = $cost ignored (no per-entry costs)" }
        }
        // Spawn hooks for every spec, [arena] or not (a world boss's respawn resets his counts too).
        BossArenas.install(arenas, ::enter, all = loaded, clear = ::clearForOther)
        bindTravel(arenas)
        for (spec in arenas) {
            bindEntry(spec)
            BossEntryOverrides.setEntry(spec.key) { enterVia(spec, claimOverride = false) }
            bindPeek(spec)
            bindNotices(spec)
            bindHeal(spec)
            bindExit(spec)
            bindWays(spec)
        }
        // `[[arena.ways]]` lands on open ground both sides (the map is in by the game's start).
        val withWays = arenas.filter { it.arena.ways.isNotEmpty() }
        if (withWays.isNotEmpty()) onGameStartup { for (spec in withWays) checkWayTiles(spec) }
        // Stand-ins from every spec, with an arena or not (the demonic gorillas' way in: world spawns, no arena): a spec
        // without an arena area places only its stand-ins. One swap per tile and loc, whichever specs list it.
        val standIns = BossArenas.standInsOf(loaded).map { standIn(it) }
        if (standIns.isNotEmpty()) {
            onGameStartup { for (s in standIns) placeStandIn(s) }
        }
        // Boss rewards (drops, KC, pet) only for the npc the arena spawned (the quest bull is not).
        BossRewards.register { npc -> BossArenas.isBoss(npc) }
        onPlayerSoftTimer(ArenaTimers.inside) { tick(player) }
        bindSpawnHooks()
        // The safe-logout move is for a fight in progress: an on-entry arena with no boss out is just
        // the area (Brutus's covers the whole cow field, Gillie included; a relog there moved the
        // player out, IdesOfMilkPlaythroughTest run 47731081437).
        onPlayerLogin {
            for (s in standIns) placeStandIn(s)
            arenaOf(player)?.let { spec ->
                if (movesOnLogout(spec, player)) spec.arena.safeLogout?.let { player.coords = it.grid() }
                player.softTimer(ArenaTimers.inside, CHECK_TICKS)
            }
        }
        onPlayerLogout {
            // `arena.heal` cooldowns are kept in memory: a logout resets them.
            player.uuid?.let(lastHealed::remove)
            val spec = arenaOf(player)
            if (spec == null) {
                // Out of every arena but its leave check not come yet (they left less than CHECK_TICKS ago): that check
                // never comes now. Its resets, for the arenas that also reset on a logout ([tick]'s, nothing more).
                if (leaveUnchecked(player)) {
                    for (s in BossArenas.specs) if ("on_logout" in s.arena.reset && leaves(s) && isEmpty(s, except = player)) reset(s)
                }
                return@onPlayerLogout
            }
            val empty = sharing(spec).filter { "on_logout" in it.arena.reset && isEmpty(it, except = player) }
            // relocate, not coords: their npc block and zone entry go with them (a set coords left both behind).
            if ("on_logout" in spec.arena.reset && movesOnLogout(spec, player)) spec.arena.safeLogout?.let { playerRegistry.relocate(player, it.grid()) }
            for (s in empty) reset(s)
        }
    }

    /**
     * Spawned: Create, published for every npc added (Spawn is keyed by npc type). Respawned: NpcRespawnedEvent, which
     * NpcDeathScript publishes after its respawn reset (transmog, queues, vars), so the hook's change stays whatever
     * order the scripts started in. Not NpcStateEvents.Respawn: its listeners run in the order scripts started.
     */
    private fun ScriptContext.bindSpawnHooks() {
        onEvent<NpcStateEvents.Create> { BossArenas.spawned(npc) }
        onEvent<NpcRespawnedEvent> {
            deathsOver.remove(npc)
            BossArenas.spawned(npc)
        }
        // A dying on_entry boss's reset waits for his death to be over ([reset], [resolveWaiting]).
        onEvent<NpcKilledEvent> { if (spawned.values.any { it === npc }) deathsOver += npc }
        onEvent<GameLifecycle.StartCycle> { resolveWaiting() }
    }

    /*
     * Entry: `kind = "loc_op"` binds the op(s) labelled `op` (one label or several) on each `target`
     * loc. With `exit.kind = "via_entry"` the same loc works both ways (Sarachnis's thick web): used
     * from inside the arena, it leaves to `exit.land`. A player who stepped off the area to reach the loc (Vardorvis's
     * rocks sit outside his ring's corner) is inside if they stand nearer the entry's land than the exit's.
     */

    private fun ScriptContext.bindEntry(spec: BossSpec) {
        val entry = spec.arena.entry
        if (entry["kind"] != "loc_op") return
        val labels = targets(entry["op"]).ifEmpty { return }
        val twoWay = spec.arena.exit["kind"] == "via_entry"
        val byName = locTypes.values.associateBy { it.internalName }
        for (name in targets(entry["target"])) for (label in labels) {
            val loc = byName[name] ?: error("boss spec ${spec.key}: no loc '$name'")
            val op = loc.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
            if (op == 0) error("boss spec ${spec.key}: loc '$name' has no op '$label' (${loc.op.toList()})")
            if (isLocOpBound(loc, op)) continue
            val use: suspend ProtectedAccess.() -> Unit = {
                if (twoWay && insideSide(spec, player.coords)) leaveVia(spec) else enterVia(spec)
            }
            when (op) {
                1 -> onOpLoc1(loc) { use() }
                2 -> onOpLoc2(loc) { use() }
                3 -> onOpLoc3(loc) { use() }
                4 -> onOpLoc4(loc) { use() }
                5 -> onOpLoc5(loc) { use() }
            }
        }
    }

    /*
     * Ways: `[[arena.ways]]` rows are more locs that work as the `via_entry` entry does, each with its own landings: from
     * outside the row's `op` goes in through [enterVia] (the quest claim, the refusal, the requirements, "already out", the
     * reset) onto its `land`, from inside out through [leaveVia] onto its `out`. Logout, death and relog are the arena's
     * own (`safe_logout`), whichever way the player came in. A multiloc's shown child is the target (the engine runs the op
     * of the form the player sees: LocInteractions.multiLoc).
     */

    private fun ScriptContext.bindWays(spec: BossSpec) {
        val byName = locTypes.values.associateBy { it.internalName }
        for (way in spec.arena.ways) {
            val loc = byName[way.target] ?: error("boss spec ${spec.key}: arena.ways: no loc '${way.target}'")
            val op = loc.op.indexOfFirst { it?.trim().equals(way.op, ignoreCase = true) } + 1
            if (op == 0) error("boss spec ${spec.key}: arena.ways: loc '${way.target}' has no op '${way.op}' (${loc.op.toList()})")
            if (isLocOpBound(loc, op)) error("boss spec ${spec.key}: arena.ways: loc '${way.target}' op '${way.op}' bound twice")
            val use: suspend ProtectedAccess.() -> Unit = {
                if (insideWay(spec, way, player.coords)) leaveVia(spec, way.out.grid()) else enterVia(spec, land = way.land.grid())
            }
            when (op) {
                1 -> onOpLoc1(loc) { use() }
                2 -> onOpLoc2(loc) { use() }
                3 -> onOpLoc3(loc) { use() }
                4 -> onOpLoc4(loc) { use() }
                5 -> onOpLoc5(loc) { use() }
            }
        }
    }

    /** As [insideSide], for one of [spec]'s ways: in the area, or nearer its `land` than its `out`. */
    private fun insideWay(spec: BossSpec, way: SpecWay, at: CoordGrid): Boolean {
        if (spec.contains(at)) return true
        fun dist(c: SpecCoord) = maxOf(kotlin.math.abs(c.x - at.x), kotlin.math.abs(c.z - at.z))
        return dist(way.land) < dist(way.out)
    }

    /**
     * Each way's `land` and `out` must be a tile a player can stand on: boot fails otherwise. Only where the map is loaded
     * (a test world without those squares has nothing to check).
     */
    private fun checkWayTiles(spec: BossSpec) {
        for (way in spec.arena.ways) {
            for ((name, c) in listOf("land" to way.land, "out" to way.out)) {
                if (!collision.isZoneAllocated(c.x, c.z, c.level)) continue
                val flags = collision[c.x, c.z, c.level]
                check((flags and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC)) == 0) {
                    "boss spec ${spec.key}: arena.ways '${way.target}' $name $c is a blocked tile"
                }
            }
        }
    }

    /*
     * Stand-ins: `stand_ins = [{ from, into, at }, ..]` swap the placed multiloc `from` at `at` for its own child `into`,
     * same angle and shape, for good. For a multiloc whose option only shows past a quest that isn't built (Vardorvis's
     * rocks and the Stranglewood rowboat show once DT2 is far enough along): every player sees the option and no quest
     * varbit is written. Placed at startup and checked again on each login; nothing else changes the loc back. Each
     * comes out when its quest is built.
     *
     * Without `from` the loc `into` is placed where the static map has none (`angle` 0-3, a centrepiece): a loc the game
     * only places in its instance (Amoxliatl's exit barriers).
     */

    private data class StandIn(val key: String, val at: CoordGrid, val from: UnpackedLocType?, val into: UnpackedLocType, val angle: Int)

    private val locsByName: Map<String?, UnpackedLocType> by lazy { locTypes.values.associateBy { it.internalName } }

    /*
     * Travel and refusal (BossTravel): `[[arena.travel]]` rows become claims on OpInterceptors (nothing bound to the
     * npc or loc); `refuse` is read by [enterVia].
     */

    /** Spec key -> its entry refusal: the range, and the line. */
    private val refusals = HashMap<String, Pair<BossTravel.ResolvedRange, String>>()

    private val travelTypes by lazy {
        val npcs = npcTypes.values.associateBy { it.internalName }
        val varbits = varBitTypes.values.associateBy { it.internalName }
        BossTravel.Types(
            npc = { npcs[it] },
            npcById = { npcTypes.types[it] },
            loc = { locsByName[it] },
            locById = { locTypes.types[it] },
            varbit = { varbits[it] },
        )
    }

    /** Every spec's rows in one npc claim and one loc claim: OpInterceptors keeps one interceptor per class. */
    private fun bindTravel(specs: List<BossSpec>) {
        refusals.clear()
        BossArenas.outsiders.clear()
        BossArenas.partOfs.clear()
        val npc = LinkedHashMap<String, List<BossTravel.Route>>()
        val loc = LinkedHashMap<String, List<BossTravel.Route>>()
        for (spec in specs) {
            BossTravel.resolveRefusal(spec, travelTypes)?.let { refusal ->
                refusals[spec.key] = refusal
                if (spec.arena.refuse["outside"] == true) BossArenas.outsiders[spec.key] = refusal.first
            }
            BossTravel.resolvePartOf(spec, travelTypes)?.let { BossArenas.partOfs[spec.key] = it }
            val routes = BossTravel.resolve(spec, travelTypes)
            routes.filter { it.locId == null }.takeIf { it.isNotEmpty() }?.let { npc[spec.key] = it }
            routes.filter { it.locId != null }.takeIf { it.isNotEmpty() }?.let { loc[spec.key] = it }
        }
        if (npc.isNotEmpty()) OpInterceptors.register(BossTravel.NpcClaim(npc.keys.joinToString(), npc.values.flatten()))
        if (loc.isNotEmpty()) OpInterceptors.register(BossTravel.LocClaim(loc.keys.joinToString(), loc.values.flatten()))
    }

    private fun standIn(row: BossArenas.StandInRow): StandIn {
        fun loc(name: String): UnpackedLocType = locsByName[name] ?: error("boss spec ${row.key}: no loc '$name'")
        return StandIn(row.key, row.at, row.from?.let(::loc), loc(row.into), row.angle)
    }

    private fun placeStandIn(s: StandIn) {
        if (locRepo.findExact(s.at, s.into) != null) return
        if (s.from == null) {
            locRepo.add(s.at, s.into, Int.MAX_VALUE, LocAngle[s.angle], LocShape.CentrepieceStraight)
            return
        }
        val placed = locRepo.findExact(s.at, s.from)
        if (placed == null) {
            logger.warn { "boss spec ${s.key}: stand_in: no ${s.from.internalName} at ${s.at}" }
            return
        }
        locRepo.change(placed, s.into, Int.MAX_VALUE)
    }

    /*
     * Peek: `entry.peek` labels on the entry's locs, and `peek_npc` + `peek_npc_op`, say how many players are in
     * the arena (Wiki update notes: a peek "allowing players to see the number of other players currently in the
     * boss room"). Every label must be one of the loc's (npc's) options: boot fails otherwise.
     */

    private fun ScriptContext.bindPeek(spec: BossSpec) {
        val entry = spec.arena.entry
        val labels = targets(entry["peek"])
        if (labels.isNotEmpty()) {
            val byName = locTypes.values.associateBy { it.internalName }
            for (name in targets(entry["target"])) for (label in labels) {
                val loc = byName[name] ?: error("boss spec ${spec.key}: no loc '$name'")
                val op = loc.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
                if (op == 0) error("boss spec ${spec.key}: loc '$name' has no peek op '$label' (${loc.op.toList()})")
                if (isLocOpBound(loc, op)) continue
                when (op) {
                    1 -> onOpLoc1(loc) { peek(spec) }
                    2 -> onOpLoc2(loc) { peek(spec) }
                    3 -> onOpLoc3(loc) { peek(spec) }
                    4 -> onOpLoc4(loc) { peek(spec) }
                    5 -> onOpLoc5(loc) { peek(spec) }
                }
            }
        }
        val npcName = entry["peek_npc"] as? String ?: return
        val label = entry["peek_npc_op"] as? String ?: error("boss spec ${spec.key}: peek_npc needs peek_npc_op")
        val type = npcTypes.values.firstOrNull { it.internalName == npcName } ?: error("boss spec ${spec.key}: no npc '$npcName'")
        val op = type.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
        if (op == 0) error("boss spec ${spec.key}: npc '$npcName' has no op '$label' (${type.op.toList()})")
        // The script api has no isNpcOpBound: a second spec on the same npc op fails boot here.
        val other = peekNpcOps.putIfAbsent(type.id to op, spec.key)
        if (other != null) error("boss spec ${spec.key}: npc '$npcName' op '$label' is already the peek of $other")
        when (op) {
            1 -> onOpNpc1(type) { peek(spec) }
            2 -> onOpNpc2(type) { peek(spec) }
            3 -> onOpNpc3(type) { peek(spec) }
            4 -> onOpNpc4(type) { peek(spec) }
            5 -> onOpNpc5(type) { peek(spec) }
        }
    }

    /*
     * Notices: `notices = [{ loc, op, say } | { loc, op, scoreboard, awakened }, ..]` answer an option of a loc by the
     * arena that isn't the way in or out. `say`: one line (an Authored stand-in for a quest's lore). `scoreboard`: opens
     * that boss scoreboard interface (the `<boss>_scoreboard` layout: personal and global kill count, deaths, best
     * time) with the player's kill count; deaths and best times aren't kept (shown "-"), and the global column is the
     * player's own (one player). `awakened = true`: the Awakened column, 0 (Awakened is not built).
     */

    private fun ScriptContext.bindNotices(spec: BossSpec) {
        if (spec.arena.notices.isEmpty()) return
        val byName = locTypes.values.associateBy { it.internalName }
        for (t in spec.arena.notices) {
            val name = t["loc"] as? String ?: error("boss spec ${spec.key}: a notice needs loc")
            val label = t["op"] as? String ?: error("boss spec ${spec.key}: a notice needs op")
            val loc = byName[name] ?: error("boss spec ${spec.key}: no loc '$name'")
            val op = loc.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
            if (op == 0) error("boss spec ${spec.key}: loc '$name' has no op '$label' (${loc.op.toList()})")
            val say = t["say"] as? String
            val board = (t["scoreboard"] as? String)?.let { scoreboard(spec, it) }
            if ((say == null) == (board == null)) error("boss spec ${spec.key}: notice $name '$label' needs one of say, scoreboard")
            val awakened = t["awakened"] as? Boolean ?: false
            if (isLocOpBound(loc, op)) continue
            val use: ProtectedAccess.() -> Unit = { if (say != null) mes(say) else showScoreboard(spec, board!!, awakened) }
            when (op) {
                1 -> onOpLoc1(loc) { use() }
                2 -> onOpLoc2(loc) { use() }
                3 -> onOpLoc3(loc) { use() }
                4 -> onOpLoc4(loc) { use() }
                5 -> onOpLoc5(loc) { use() }
            }
        }
    }

    /*
     * Heal: `arena.heal` binds its `op` on each `target` loc: all Hitpoints back, once per `cooldown_ticks` per player
     * (in memory: across leaving and coming back; a logout clears it), refused in combat with `out_of_combat`.
     */

    /** Player uuid -> spec key -> the map clock of their last heal. */
    private val lastHealed = HashMap<Long, HashMap<String, Int>>()

    private fun ScriptContext.bindHeal(spec: BossSpec) {
        val heal = spec.arena.heal
        if (heal.isEmpty()) return
        val label = heal["op"] as String
        val byName = locTypes.values.associateBy { it.internalName }
        for (name in targets(heal["target"])) {
            val loc = byName[name] ?: error("boss spec ${spec.key}: no loc '$name'")
            val op = loc.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
            if (op == 0) error("boss spec ${spec.key}: loc '$name' has no heal op '$label' (${loc.op.toList()})")
            if (isLocOpBound(loc, op)) error("boss spec ${spec.key}: loc '$name' op '$label' bound twice")
            when (op) {
                1 -> onOpLoc1(loc) { heal(spec) }
                2 -> onOpLoc2(loc) { heal(spec) }
                3 -> onOpLoc3(loc) { heal(spec) }
                4 -> onOpLoc4(loc) { heal(spec) }
                5 -> onOpLoc5(loc) { heal(spec) }
            }
        }
    }

    private class Scoreboard(val iface: UnpackedInterfaceType, val texts: Map<String, ComponentType>)

    private fun scoreboard(spec: BossSpec, name: String): Scoreboard {
        val iface = interfaceTypes.values.firstOrNull { it.internalName == name } ?: error("boss spec ${spec.key}: no interface '$name'")
        val texts = iface.components.associateBy { it.internalName.orEmpty().substringAfter(':') }
        val missing = BossArenas.scoreboardTexts(0).keys.filter { it !in texts }
        if (missing.isNotEmpty()) error("boss spec ${spec.key}: interface '$name' has no $missing")
        return Scoreboard(iface, texts)
    }

    private fun ProtectedAccess.showScoreboard(spec: BossSpec, board: Scoreboard, awakened: Boolean) {
        val kc = if (awakened) 0 else player.collectionLog.kills[spec.kcKey] ?: 0
        for ((key, text) in BossArenas.scoreboardTexts(kc)) ifSetText(board.texts.getValue(key), text)
        ifOpenMainModal(board.iface)
    }

    private fun ProtectedAccess.heal(spec: BossSpec) {
        val heal = spec.arena.heal
        val key = player.uuid ?: return
        val now = mapClock
        val last = lastHealed[key]?.get(spec.key)
        if (last != null && now - last < (heal["cooldown_ticks"] as Number).toInt()) {
            mes(heal["too_soon"] as String)
            return
        }
        if (heal["out_of_combat"] == true && player.vars[varps.lastcombat] + constants.combat_activecombat_delay > now) {
            mes(heal["in_combat"] as String)
            return
        }
        val missing = player.statBase(stats.hitpoints) - player.hitpoints
        if (missing > 0) player.statHeal(stats.hitpoints, missing, percent = 0)
        lastHealed.getOrPut(key) { HashMap() }[spec.key] = now
        mes(heal["message"] as String)
    }

    /** Npc peek ops bound by [bindPeek] -> the spec that owns each. */
    private val peekNpcOps = HashMap<Pair<Int, Int>, String>()

    private fun ProtectedAccess.peek(spec: BossSpec) {
        mes(BossArenas.peekMessage(players.count { spec.holds(it) }))
    }

    /** For a `via_entry` loc: in the area, or nearer the entry's land than the exit's. */
    private fun insideSide(spec: BossSpec, at: CoordGrid): Boolean {
        if (spec.contains(at)) return true
        fun land(t: Map<String, Any?>): CoordGrid? =
            (t["land"] as? List<*>)?.map { (it as Number).toInt() }?.let { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }
        val inLand = land(spec.arena.entry) ?: return false
        val outLand = land(spec.arena.exit) ?: return false
        fun dist(c: CoordGrid) = maxOf(kotlin.math.abs(c.x - at.x), kotlin.math.abs(c.z - at.z))
        return dist(inLand) < dist(outLand)
    }

    /** Leave through the exit: optional message, land outside ([to], an `[[arena.ways]]` row's, or the exit's), then the boss's exit hooks. */
    private fun ProtectedAccess.leaveVia(spec: BossSpec, to: CoordGrid? = null) {
        val exit = spec.arena.exit
        val land = to ?: (exit["land"] as? List<*>)?.map { (it as Number).toInt() }?.let { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) } ?: return
        (exit["message"] as? String)?.let { mes(it) }
        telejumpNear(land, radius = 1)
        BossArenas.exitHooks[spec.key]?.forEach { it(player) }
    }

    /* Exit: `kind = "loc_op"` -> optional message, land outside, then the boss's exit hooks. */

    /** Exit loc ops bound by [bindExit] -> the specs sharing them. */
    private val sharedExits = HashMap<Pair<Int, Int>, MutableList<BossSpec>>()

    private fun ScriptContext.bindExit(spec: BossSpec) {
        val exit = spec.arena.exit
        if (exit["kind"] != "loc_op") return
        // `op` is one label or several (Obor's gate: "Open" and "Quick-exit").
        val labels = targets(exit["op"]).ifEmpty { return }
        if (exit["land"] !is List<*>) return
        val byName = locTypes.values.associateBy { it.internalName }
        for (name in targets(exit["target"])) for (label in labels) {
            val loc = byName[name] ?: error("boss spec ${spec.key}: no loc '$name'")
            val op = loc.op.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1
            if (op == 0) error("boss spec ${spec.key}: loc '$name' has no op '$label' (${loc.op.toList()})")
            // One exit loc in several arenas (Callisto's and Artio's caves): one binding, which
            // leaves by the arena the player stands in.
            val shared = sharedExits[loc.id to op]
            if (shared != null) {
                shared += spec
                continue
            }
            if (isLocOpBound(loc, op)) error("boss spec ${spec.key}: loc '$name' op '$label' bound twice")
            val specs = mutableListOf(spec).also { sharedExits[loc.id to op] = it }
            val leave: ProtectedAccess.() -> Unit = {
                leaveVia(specs.firstOrNull { it.contains(player.coords) } ?: specs.first())
            }
            when (op) {
                1 -> onOpLoc1(loc) { leave() }
                2 -> onOpLoc2(loc) { leave() }
                3 -> onOpLoc3(loc) { leave() }
                4 -> onOpLoc4(loc) { leave() }
                5 -> onOpLoc5(loc) { leave() }
            }
        }
    }

    private fun targets(t: Any?): List<String> =
        when (t) {
            is String -> listOf(t)
            is List<*> -> t.map { it.toString() }
            else -> emptyList()
        }

    /** In by the entry ([land]: an `[[arena.ways]]` row's landing, else the entry's own). */
    private suspend fun ProtectedAccess.enterVia(spec: BossSpec, claimOverride: Boolean = true, land: CoordGrid? = null) {
        // A quest that still needs the entry (Ides of Milk's pen gate before Brutus is beaten).
        if (claimOverride && BossEntryOverrides.claim(spec.key, this)) return
        // `refuse`: inside its range the entry gives its line and nothing else (it only reads).
        refusals[spec.key]?.let { (range, line) ->
            if (range.holds(player)) {
                mes(line)
                return
            }
        }
        if (!meetsRequirements(player, spec)) {
            mes("You aren't ready to face ${spec.display} yet.")
            return
        }
        if (spec.arena.spawnMode == "on_entry" && spawned[spec.key]?.let { isAlive(it) } == true) {
            mes("${spec.display} is already out.")
            return
        }
        val confirm = spec.arena.entry["confirm"] as? String
        if (confirm != null && !confirmed(spec, confirm)) return
        (spec.arena.entry["message"] as? String)?.let { mes(it) }
        val to = land ?: (spec.arena.entry["land"] as? List<*>)?.map { (it as Number).toInt() }?.let { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }
        to?.let { telejumpNear(it, radius = 1) }
        // Wilderness Easy: "Enter the King Black Dragon's lair." (the Lava Maze Dungeon lever).
        if (spec.key == KBD_KEY) diaries.complete(player, DiaryTask.WildernessKbdLair)
        enter(player, spec)
    }

    /**
     * The entry's `confirm` prompt. With `confirm_skip = true` it has a third answer, "Yes, and don't ask again."
     * (Wiki Transcript:The Ides of Milk, Brutus' pen gate; Brutus update 4 March 2026), which sets the boss's bit in
     * boss_confirm_off (by [BossSpec.index], 0-31, checked at load) so the prompt never comes again for that player.
     */
    private suspend fun ProtectedAccess.confirmed(spec: BossSpec, title: String): Boolean {
        if (spec.arena.entry["confirm_skip"] != true) return choice2("Yes.", true, "No.", false, title = title)
        val bit = 1 shl spec.index
        val off = player.vars[BossVarps.confirm_off]
        if (off and bit != 0) return true
        return when (choice3("Yes.", 1, "Yes, and don't ask again.", 2, "No.", 0, title = title)) {
            1 -> true
            2 -> {
                VarPlayerIntMapSetter.set(player, BossVarps.confirm_off, off or bit)
                true
            }
            else -> false
        }
    }

    /** `requires.quest = "<varbit or varp> >= <value>"` (a varbit of that name first, else a varp: Priest in Peril's). */
    private fun meetsRequirements(player: Player, spec: BossSpec): Boolean {
        val quest = spec.arena.requires["quest"] as? String
        if (quest != null) {
            val m = REQ.matchEntire(quest.trim()) ?: error("boss spec ${spec.key}: bad requires.quest '$quest'")
            val name = m.groupValues[1]
            val varbit = varBitTypes.values.firstOrNull { it.internalName == name }
            val value =
                if (varbit != null) player.vars[varbit]
                else player.vars[varpTypes.values.firstOrNull { it.internalName == name } ?: error("boss spec ${spec.key}: no varbit or varp '$name'")]
            if (value < m.groupValues[2].toInt()) return false
        }
        val skill = spec.arena.requires["skill"] as? String
        if (skill != null) {
            val m = REQ.matchEntire(skill.trim()) ?: error("boss spec ${spec.key}: bad requires.skill '$skill'")
            val stat = statTypes.values.firstOrNull { it.internalName == m.groupValues[1] }
                ?: error("boss spec ${spec.key}: no stat '${m.groupValues[1]}'")
            if (player.statBase(stat) < m.groupValues[2].toInt()) return false
        }
        // `requires.diary = "<region>_<tier>"` (e.g. "wilderness_medium"): that tier complete. Only
        // enforced with `diary_live = true`, set once the diary tier is built (manager 2026-12-07:
        // a gate on an unbuilt diary would lock the boss away).
        val diary = spec.arena.requires["diary"] as? String
        if (diary != null && spec.arena.requires["diary_live"] == true) {
            val (region, tier) = diaryTier(spec.key, diary)
            if (!diaries.tierComplete(player, region, tier)) return false
        }
        return true
    }

    private fun diaryTier(key: String, diary: String): Pair<DiaryRegion, DiaryTier> {
        val region = DiaryRegion.entries.firstOrNull { diary.startsWith(it.name.lowercase() + "_") }
            ?: error("boss spec $key: bad requires.diary '$diary'")
        val tierName = diary.removePrefix(region.name.lowercase() + "_")
        val tier = DiaryTier.entries.firstOrNull { it.name.equals(tierName, ignoreCase = true) }
            ?: error("boss spec $key: bad requires.diary '$diary'")
        return region to tier
    }

    /** A fight can be on: always for a static arena, only with its boss out for an on-entry one. */
    private fun fightOn(spec: BossSpec): Boolean =
        spec.arena.spawnMode != "on_entry" || spawned[spec.key]?.let { isAlive(it) } == true

    /**
     * Ryan's rule (2026-12-07, not OSRS): logging out inside a boss reached through an entrance
     * (cave, tomb, lair, dungeon) puts you outside it, on the tile you click to enter, whether or not
     * a fight is on. Those specs set `safe_logout` to that outer tile; open-field bosses (Chaos
     * Elemental, Chaos Fanatic, Crazy Archaeologist, Brutus's cow field) set none and keep the
     * logout tile. (Scorpia's old in-lair tile sat in the cave wall and stuck him.)
     */
    private fun movesOnLogout(spec: BossSpec, player: Player): Boolean = spec.arena.safeLogout != null && !BossArenas.partOf(spec.key, player)

    private fun isAlive(npc: Npc): Boolean = npc.hitpoints > 0 || npc.respawns

    private fun enter(player: Player, spec: BossSpec) {
        if (spec.arena.spawnMode == "on_entry" && spawned[spec.key]?.let { isAlive(it) } != true) {
            spawnBoss(spec)
            player.softTimer(ArenaTimers.inside, CHECK_TICKS)
            return
        }
        // Several specs may share one arena (the Dagannoth Kings): entering resets each by its rules.
        for (s in sharing(spec)) {
            val rules = s.arena.reset
            if ("on_enter" in rules || ("on_enter_if_empty" in rules && isEmpty(s, except = player))) {
                reset(s)
            }
        }
        player.softTimer(ArenaTimers.inside, CHECK_TICKS)
    }

    /** Specs with the same arena area as [spec] (itself included). */
    private fun sharing(spec: BossSpec): List<BossSpec> =
        BossArenas.specs.filter { it.arena.southWest == spec.arena.southWest && it.arena.northEast == spec.arena.northEast }

    private fun tick(player: Player) {
        if (arenaOf(player) != null) return
        player.clearSoftTimer(ArenaTimers.inside)
        for (spec in BossArenas.specs) {
            if (leaves(spec) && isEmpty(spec, except = player)) {
                reset(spec)
            }
        }
    }

    /** [player]'s leave check ([tick]) is still to come: the inside timer, which only [tick] ends, is set. */
    @OptIn(InternalApi::class)
    private fun leaveUnchecked(player: Player): Boolean = player.softTimerMap[ArenaTimers.inside.id] != null

    /** [spec] resets once its last player is out of it ([tick]'s leave check). */
    private fun leaves(spec: BossSpec): Boolean = "on_leave" in spec.arena.reset || "on_death" in spec.arena.reset

    /** The arena [player] is part of: the one they stand in, unless its `refuse.outside` passes over them. */
    private fun arenaOf(player: Player): BossSpec? = BossArenas.specs.firstOrNull { it.holds(player) }

    private fun isEmpty(spec: BossSpec, except: Player): Boolean =
        players.none { it !== except && spec.holds(it) }

    private fun spawnBoss(spec: BossSpec) {
        val spawn = checkNotNull(spec.arena.spawn) { "boss spec ${spec.key}: on_entry needs arena.spawn" }
        val type = npcTypes.values.first { it.internalName == spec.npc.main }
        val npc = Npc(type, spawn.grid())
        // Owned before it is added: the spawn hooks ask isBoss.
        BossArenas.owned += npc
        // Respawns while someone is inside; reset (arena empty) deletes it for good.
        npcRepo.add(npc, Int.MAX_VALUE)
        spawned[spec.key] = npc
    }

    /**
     * `world` bosses: heals every live form inside the arena and puts it back on its spawn.
     * `on_entry` bosses: despawns the one that is out.
     */
    internal fun reset(spec: BossSpec, force: Boolean = false) {
        if (spec.arena.spawnMode == "on_entry") {
            // A dying boss keeps his death: NpcDeath counts the kill and drops the loot only once his death sequence is
            // over, and a delete now would cancel both (a player who left as he fell lost them). The reset waits for it
            // ([resolveWaiting]; [force]: its wait is over).
            val dying = spawned[spec.key]?.takeIf { !force && isDying(it) }
            if (dying != null) {
                if (spec.key !in waiting) waiting[spec.key] = dying.currentMapClock + DEATH_WAIT_TICKS
                return
            }
            waiting.remove(spec.key)
            // A reset that goes ahead ends its wait, and its [clearing] with it.
            clearing.remove(spec.key)
            spawned.remove(spec.key)?.let { npc ->
                deathsOver.remove(npc)
                BossArenas.owned -= npc
                runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
            }
            BossArenas.resetHooks[spec.key]?.forEach { it() }
            return
        }
        val names = spec.npc.names
        for (npc in bossNpcs(spec, names)) {
            // A special he was running ends here, and a burrowed boss is back up.
            npc.clearQueue(SpecQueues.special)
            npc.untargetableUntil = -1
            npc.showAllOps()
            npc.hitpoints = npc.baseHitpointsLvl
            npc.resetMode()
            spec.arena.spawn?.let { npc.telejump(collision, it.grid()) }
        }
        BossArenas.resetHooks[spec.key]?.forEach { it() }
    }

    /**
     * [BossArenas.clear]: the on-entry boss goes now, or once his death is over (its kill and loot are kept) even if
     * someone is inside by then.
     */
    private fun clearForOther(spec: BossSpec) {
        if (spec.arena.spawnMode != "on_entry") return
        reset(spec)
        if (spec.key in waiting) clearing += spec.key
    }

    /** Fallen (no hitpoints) and his death not yet over: still in the world, and no NpcKilledEvent of his. */
    private fun isDying(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints <= 0 && npc !in deathsOver

    /**
     * The resets that wait for a dying boss ([reset]): each tick, once his death is over (his NpcKilledEvent) or its
     * wait ran out, the arena is reset if it is still empty. A player back in meanwhile keeps him: he comes up again for
     * them as after any death.
     */
    private fun resolveWaiting() {
        if (waiting.isEmpty()) return
        for ((key, deadline) in waiting.entries.toList()) {
            val spec = BossArenas.specs.firstOrNull { it.key == key }
            val npc = spawned[key]
            if (spec == null || npc == null) {
                waiting.remove(key)
                clearing.remove(key)
                continue
            }
            if (isDying(npc) && npc.currentMapClock < deadline) continue
            waiting.remove(key)
            // Taken with its wait, before anything that could fail: a [clearing] left over would later delete the boss of
            // a normal player inside (no respawn for them).
            val clear = clearing.remove(key)
            val inside = players.filter { spec.holds(it) }
            if (inside.isEmpty() || clear) {
                reset(spec, force = true)
                continue
            }
            // Kept for them: each one's leaving is checked again (a player who walked back in without the entry, as
            // into an open field, has no inside check of their own: the last one out would leave him out for good).
            for (player in inside) BossArenas.watchInside(player)
        }
    }

    private fun bossNpcs(spec: BossSpec, names: Set<String>): List<Npc> =
        npcList.filter { it.type.internalName in names && it.hitpoints > 0 && spec.contains(it.coords) }

    private companion object {
        const val KBD_KEY = "king_black_dragon"
        const val CHECK_TICKS = BossArenas.INSIDE_CHECK_TICKS
        /** `"<varbit or stat> >= <value>"`. */
        val REQ = Regex("""(\w+)\s*>=\s*(\d+)""")
        /** At most this long for a dying boss's death to be over (the longest death seq is 17 ticks, the death-anim lint). */
        const val DEATH_WAIT_TICKS = 30
    }
}

/** The arenas of every loaded boss spec, and the hooks boss scripts use. */
public object BossArenas {
    /**
     * A boss scoreboard's texts (`notices` with `scoreboard`), by component: personal and global kill count, deaths
     * and best time. Only the kill count is kept; the global column is the player's own (one player).
     */
    public fun scoreboardTexts(kc: Int): Map<String, String> =
        linkedMapOf(
            "pkc_content" to "$kc",
            "pd_content" to NOT_KEPT,
            "pbt_content" to NOT_KEPT,
            "gkc_content" to "$kc",
            "gd_content" to NOT_KEPT,
            "gbt_content" to NOT_KEPT,
        )

    /** One `[arena] stand_ins` row of a spec (SCHEMA.md): loc names, checked against the cache at boot. */
    public data class StandInRow(val key: String, val at: CoordGrid, val from: String?, val into: String, val angle: Int)

    /**
     * Every spec's stand-ins, with an arena or not (a spec without one places only these), once per tile and loc:
     * a swap two specs list is placed once, by the first.
     */
    public fun standInsOf(specs: List<BossSpec>): List<StandInRow> =
        specs
            .flatMap { spec ->
                spec.arena.standIns.map { t ->
                    fun name(key: String): String = t[key] as? String ?: error("boss spec ${spec.key}: a stand_in needs $key")
                    val at = (t["at"] as? List<*>)?.map { (it as Number).toInt() } ?: error("boss spec ${spec.key}: a stand_in needs at")
                    val angle = (t["angle"] as? Number)?.toInt() ?: 0
                    if (angle !in 0..3) error("boss spec ${spec.key}: a stand_in's angle is 0 to 3")
                    if ("angle" in t && "from" in t) error("boss spec ${spec.key}: a stand_in with from keeps its loc's angle")
                    StandInRow(spec.key, CoordGrid(at[0], at[1], at.getOrElse(2) { 0 }), if ("from" in t) name("from") else null, name("into"), angle)
                }
            }
            .distinctBy { Triple(it.at, it.from, it.into) }

    /** What a scoreboard shows for what isn't kept (deaths, best times: rsmod-backlog "boss records"). */
    public const val NOT_KEPT: String = "-"

    /**
     * What a peek (`entry.peek`) says. Authored (not Wiki): the Wiki's update notes say only that the peek shows
     * "the number of other players currently in the boss room", not the line. Worded for a loc's peek and an npc's answer alike (Cerberus's Key Master "Listen").
     */
    public fun peekMessage(inside: Int): String =
        when (inside) {
            0 -> "There are no adventurers in the boss room."
            1 -> "There is 1 adventurer in the boss room."
            else -> "There are $inside adventurers in the boss room."
        }

    internal var specs: List<BossSpec> = emptyList()
    /** Every loaded spec, [arena] or not: [onSpawn] hooks are for any boss (a world boss with no [arena] respawns too). */
    private var allSpecs: List<BossSpec> = emptyList()
    private var enterAction: ((Player, BossSpec) -> Unit)? = null
    private var clearAction: ((BossSpec) -> Unit)? = null
    internal val resetHooks = HashMap<String, MutableList<() -> Unit>>()
    private val spawnHooks = HashMap<String, MutableList<(Npc) -> Unit>>()
    /** Npc name (`main`, variants, spawns_as) -> spec key, only for specs with a spawn hook: every other npc is one lookup. */
    private var hooked: Map<String, String> = emptyMap()

    /** `spawn_mode = on_entry` npcs the arena spawned (identity). */
    internal val owned: MutableSet<Npc> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    internal fun install(specs: List<BossSpec>, enter: (Player, BossSpec) -> Unit, all: List<BossSpec> = specs, clear: (BossSpec) -> Unit = {}) {
        this.specs = specs
        this.allSpecs = all
        this.enterAction = enter
        this.clearAction = clear
        indexSpawnHooks()
        // Not resetHooks: boss scripts may start before this one (ClassGraph order, rsmod-backlog#1249);
        // onReset replaces a hook from the same place instead.
        owned.clear()
    }

    /**
     * Whether [npc] gets the boss engine (specials, tips, auto-prayer, KC, drops, pet): always for a
     * `world` boss, only the arena's own spawn for an `on_entry` boss; true for any other npc.
     */
    public fun isBoss(npc: Npc): Boolean {
        val name = npc.type.internalName ?: return true
        val spec = specs.firstOrNull { name in it.npc.names } ?: return true
        return spec.arena.spawnMode != "on_entry" || npc in owned
    }

    /** Marks [npc] as an arena spawn (the arena's own spawns; tests spawning a boss directly). */
    public fun adopt(npc: Npc) {
        owned += npc
    }

    /** The player has entered boss [key]'s arena (call after moving them in). */
    public fun enter(player: Player, key: String) {
        val spec = specs.firstOrNull { it.key == key } ?: return // BossArenaScript not loaded (tests)
        enterAction?.invoke(player, spec)
    }

    /** Whether [coords] is in boss [key]'s arena (false for a spec without one, or none loaded). */
    public fun inside(key: String, coords: CoordGrid): Boolean = specs.firstOrNull { it.key == key }?.contains(coords) == true

    /**
     * For content that fights in [key]'s arena without its boss (Dragon Slayer II's Vorkath in his crater), when nobody is
     * inside: the on-entry boss the arena spawned goes, now or once his death is over. The next entry brings him back.
     */
    public fun clear(key: String) {
        val spec = specs.firstOrNull { it.key == key } ?: return
        clearAction?.invoke(spec)
    }

    /**
     * `[arena] refuse` with `outside = true`, by spec key: its range. A player it holds for is no part of that arena,
     * even on its tiles (another fight shares them): [passesOver].
     */
    internal val outsiders = HashMap<String, BossTravel.ResolvedRange>()

    /**
     * Whether [player] is no part of boss [key]'s arena though they may stand in it: its `refuse.outside` holds for
     * them (Dragon Slayer II's battle on Galvek's deck before the quest is complete). Such a player isn't moved by its
     * login or logout, isn't counted inside (its resets, its "already out"), and its boss's area damage passes over them.
     * False for every arena without `outside`.
     */
    public fun passesOver(key: String, player: Player): Boolean = outsiders[key]?.holds(player) == true && !partOf(key, player)

    /** `[arena] refuse` `part_of`, by spec key: its range (the refusal's varbit). Absent: [partOf] is false. */
    internal val partOfs = HashMap<String, BossTravel.ResolvedRange>()

    /**
     * Whether [player] is one of the players `refuse.outside` would pass over whom `refuse.part_of` makes part of boss
     * [key]'s arena after all (Dragon Slayer II at 201, in its own fight with Galvek). They count inside and its boss's
     * area damage reaches them, but the arena never moves them on login or logout: their content does. False for every
     * arena without `part_of`.
     */
    public fun partOf(key: String, player: Player): Boolean = partOfs[key]?.holds(player) == true

    /** [passesOver] for the boss [npc] (his `main`, a variant or a form of his): false for any other npc. */
    public fun passesOver(npc: Npc, player: Player): Boolean {
        if (outsiders.isEmpty()) return false
        val name = npc.type.internalName ?: return false
        val key = specs.firstOrNull { name in it.npc.names }?.key ?: return false
        return passesOver(key, player)
    }

    /** How often a player inside an arena is checked for having left it (the leave resets). */
    internal const val INSIDE_CHECK_TICKS: Int = 4

    /**
     * A player is in [key]'s arena without its entry (Hespori's cave, entered before the Harvest that is the entry):
     * their leaving is checked as an entered player's, so the last one out resets the boss.
     */
    public fun watchInside(player: Player) {
        player.softTimer(ArenaTimers.inside, INSIDE_CHECK_TICKS)
    }

    /**
     * Run after a player leaves [key]'s arena through its exit; register any time. Like [onReset], a hook from the same
     * place (the same lambda, so the same class) replaces the earlier one: a script started again (a new world, each
     * test) keeps one hook per boss, and the old one, with the world its script holds, is let go.
     */
    internal val exitHooks = java.util.concurrent.ConcurrentHashMap<String, MutableList<(Player) -> Unit>>()

    public fun onExit(key: String, hook: (Player) -> Unit) {
        val hooks = exitHooks.getOrPut(key) { java.util.concurrent.CopyOnWriteArrayList() }
        hooks.removeAll { it.javaClass == hook.javaClass }
        hooks += hook
    }

    /**
     * Runs [hook] on every reset of boss [key] (clear special/phase state). Works whether the boss
     * script starts before or after [BossArenaScript] (rsmod-backlog#1249). A hook from the same
     * place (the same lambda, so the same class) replaces the earlier one: a script started again (a
     * new world, each test) keeps one hook per boss, on its live state.
     */
    public fun onReset(key: String, hook: () -> Unit) {
        val hooks = resetHooks.getOrPut(key) { ArrayList() }
        hooks.removeAll { it.javaClass == hook.javaClass }
        hooks += hook
    }

    /**
     * Runs [hook] on boss [key]'s npc (`main` or a variant, the arena's own for an on-entry boss) each time it
     * appears: spawned, and after every respawn, once the respawn has reset it; for any loaded spec, with an [arena]
     * or without (W2 12-22: the Tormented Demon's every_attacks count went on into his respawn). Like [onReset], a hook from the
     * same place replaces the earlier one, and it works whichever script starts first.
     */
    public fun onSpawn(key: String, hook: (Npc) -> Unit) {
        val hooks = spawnHooks.getOrPut(key) { ArrayList() }
        hooks.removeAll { it.javaClass == hook.javaClass }
        hooks += hook
        indexSpawnHooks()
    }

    private fun indexSpawnHooks() {
        hooked =
            allSpecs
                .filter { it.key in spawnHooks }
                .flatMap { spec -> spec.npc.names.map { it to spec.key } }
                .toMap()
    }

    internal fun spawned(npc: Npc) {
        val key = hooked[npc.type.internalName ?: return] ?: return
        if (!isBoss(npc)) return
        spawnHooks[key]?.forEach { it(npc) }
    }
}

internal fun BossSpec.contains(coords: CoordGrid): Boolean {
    val sw = arena.southWest ?: return false
    val ne = arena.northEast ?: return false
    return coords.level == sw.level && coords.x in sw.x..ne.x && coords.z in sw.z..ne.z
}

/** [player] stands in this arena and is part of it ([BossArenas.passesOver] doesn't hold for them). */
internal fun BossSpec.holds(player: Player): Boolean = contains(player.coords) && !BossArenas.passesOver(key, player)

internal fun SpecCoord.grid(): CoordGrid = CoordGrid(x, z, level)

internal object ArenaTimers : TimerReferences() {
    /** Custom timer (65731, world range): is the player still inside a boss arena? */
    val inside = find("boss_arena")
}
