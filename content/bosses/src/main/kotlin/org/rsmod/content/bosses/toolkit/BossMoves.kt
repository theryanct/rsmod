package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues as queueTypes
import org.rsmod.api.config.refs.varps
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.stun
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.freeze.unstun
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.ui.ifCloseSub
import org.rsmod.api.player.ui.ifOpenFullOverlay
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.events.EventBus
import org.rsmod.events.UnboundEvent
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.interf.UnpackedInterfaceType
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/** A [BossMoves.EFFECTS] effect of a special, started on [npc]'s attack at [target] (BossSpecAttacks passes it on). */
public data class BossMoveEvent(val npc: Npc, val target: Player, val effect: SpecEffect) : UnboundEvent

/**
 * [player]'s quest stage moved on (the quest publishes it): the lasting pools a quest_boss threw at them (each hurts
 * only them) end at once, he alive or not. A live boss's pools (no single target) are not touched.
 */
public data class BossQuestPoolsEnd(val player: Player) : UnboundEvent

/**
 * The multi-tick specials (see SCHEMA.md, "specials"): each runs over several ticks from the attack that starts it, on
 * the world's queue, and ends with the fight (his arena's reset or his respawn). Built for Vardorvis (Wiki "Vardorvis",
 * "Vardorvis/Strategies"), with every number a param:
 * - `dash_strikes`: he darts beside the player [count by hitpoints] times, a tick apart; each dart cracks the tile the
 *   player stands on, which strikes whoever is on it `land_ticks` later.
 * - `sweeping_hazards`: npcs (axes) appear at some of the given `paths` and, after `windup_ticks`, sweep across the
 *   arena, striking each player they pass once, with a bleed after it.
 * - `gaze`: an npc (his head) rises near the arena's middle and fires a projectile; unless the player prays against
 *   its style it drains prayer and turns protection prayers off for a while.
 * - `qte`: the player is held and must click every model of an overlay within `window_ticks`, or is hurt.
 * Built for Amoxliatl (Wiki "Amoxliatl", "Amoxliatl/Strategies", "Unstable ice"):
 * - `scatter_strikes`: tiles around the player, the player's own among them, strike whoever is on one `land_ticks` later.
 * - `lasting_pool`: a loc forms on the player's tile `delay_ticks` later and hurts whoever stands on it each tick, for
 *   `ticks`.
 * - `breakable_blocks`: npcs (ice blocks) land near the player; only melee hurts them, and a melee hit is the player's
 *   max hit at attack speed 1. Those left after `ticks` shatter: each heals the boss and leaves `pool`s around it.
 *
 * One instance: the fights its tick walks are the ones [startMove] (tests) adds to, whoever injects it.
 */
@Singleton
public class BossMovesScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val queues: WorldQueueList,
    private val clock: MapClock,
    private val types: TypeListMap,
    private val locRepo: LocRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private lateinit var events: EventBus

    /** Main npc name -> spec, for the bosses whose specials use a move. */
    private val specs = HashMap<String, BossSpec>()

    /** Each boss's fight; a reset or respawn starts a new one, and whatever the old one still had queued does nothing. */
    private val fights = IdentityHashMap<Npc, Fight>()

    private class Fight {
        val spawned = ArrayList<Npc>()
        var qtes = 0
        /** Lasting pools: tile -> its loc, until (clock) and damage. */
        val pools = HashMap<CoordGrid, Pool>()
        /** The tiles of his last scatter_strikes, fixed as it was cast (tests). */
        var strikes: Set<CoordGrid> = emptySet()
        /** A quest_boss's target -> the clock their pools were last ended at ([BossQuestPoolsEnd]); one cast before it never forms. */
        val poolsEnded = IdentityHashMap<Player, Int>()
    }

    /**
     * [formed]: the clock as it formed; it first hurts on the next tick. [only]: a quest_boss's pool hurts only the
     * player he threw it at. [wornId]: a worn obj (-1: none) that lowers its damage to [wornMin]..[wornMax].
     */
    private class Pool(
        val loc: UnpackedLocType?,
        val formed: Int,
        val until: Int,
        val min: Int,
        val max: Int,
        val drain: Int = 0,
        val only: Player? = null,
        val wornId: Int = -1,
        val wornMin: Int = 0,
        val wornMax: Int = 0,
    )

    /** Bleeds on players: [started] (clock; its first tick is the next), until, the last tick it hit, where the player stood. */
    private class Bleed(val damage: Int, val every: Int, val started: Int, val until: Int, var lastHit: Int, var at: CoordGrid)

    private val bleeds = IdentityHashMap<Player, Bleed>()

    /** Players whose protection prayers are off, until (clock). */
    private val prayerLocked = IdentityHashMap<Player, Int>()

    /** Open overlays: player -> (fight, the move's params, models left). */
    private class Qte(val fight: Fight, val npc: Npc, val p: Map<String, Any?>, val left: MutableSet<Int>)

    private val qtes = IdentityHashMap<Player, Qte>()

    /** Players held by an entangle: until (clock), clicks so far, the last tick one counted, their action delay before. */
    private class Hold(
        val fight: Fight,
        val npc: Npc,
        val spec: BossSpec,
        val p: Map<String, Any?>,
        val until: Int,
        val actionDelayBefore: Int,
        val actionDelaySet: Int,
        var clicks: Int = 0,
    )

    private val holds = IdentityHashMap<Player, Hold>()

    /** Held players, for tests. */
    public fun heldPlayers(): Set<Player> = holds.keys.toSet()

    override fun ScriptContext.startup() {
        events = eventBus
        // A quest_boss's lasting_pool too (only that move: BossAttackRules refuses its others); his fight ends with him
        // (tickLasting), not with an arena's reset.
        val questPools = BossSpecLoader.loadQuestBosses().filter { s -> s.specials.any { sp -> sp.effects.any { it.effect == "lasting_pool" } } }
        for (spec in BossSpecLoader.loadAll() + questPools) {
            val moves = spec.specials.flatMap { it.effects }.filter { it.effect in EFFECTS }
            if (moves.isEmpty()) continue
            for (move in moves) check(spec, move)
            specs[spec.npc.main] = spec
            if (spec.questBoss) continue
            BossArenas.onReset(spec.key) { endFights(spec) }
            BossArenas.onSpawn(spec.key) { npc -> endFight(npc) }
            for (move in moves.filter { it.effect == "qte" }) registerQte(this, move.params)
            for (move in moves.filter { it.effect == "breakable_blocks" }) registerBlocks(this, move.params)
        }
        // Lasting pools and bleeds: one walk a tick, as the tick starts (just before the world queue), never queued
        // again from inside the world queue's walk. That walk reads each node's next as it reaches it, so an action that
        // queues itself for the next tick is walked again in the same walk when another node follows it; two such loops
        // (two fights' pools, or a pool and a bleed) follow each other for ever and the cycle never ends.
        onEvent<GameLifecycle.StartCycle> { tickLasting() }
        onEvent<BossQuestPoolsEnd> { endPoolsOf(player) }
        if (specs.isEmpty()) return
        onEvent<BossMoveEvent> { start(npc, target, effect) }
        // entangle: each tick of the boss's timer (the npc phase, after the players' clicks became routes) and his death.
        onNpcTimer(BossMoveTimers.entangle) { entangleTick(npc) }
        onEvent<NpcKilledEvent> { releaseAll(npc) }
        AreaBlocks.register(
            AreaBlocks.Block(owner = "boss_moves_gaze", teleport = false, prayer = true) { player ->
                (prayerLocked[player] ?: return@Block false) > clock.cycle
            }
        )
    }

    /** Names in the params that the cache must have; boot fails on a typo. */
    private fun check(spec: BossSpec, move: SpecEffect) {
        val problems = moveProblems(move)
        if (problems.isNotEmpty()) throw BossSpecException("boss spec ${spec.key}: ${move.effect}: " + problems.joinToString("; "))
    }

    /** What is wrong with [move]'s params (tests read it; [check] fails boot on it). */
    public fun moveProblems(move: SpecEffect): List<String> {
        val p = move.params
        val problems = ArrayList<String>()
        for (k in listOf("npc")) (p[k] as? String)?.let { if (types.npcs.types.values.none { t -> t.internalName == it }) problems += "unknown npc '$it'" }
        for (k in listOf("anim", "windup_anim")) (p[k] as? String)?.let { if (types.seqs.types.values.none { t -> t.internalName == it }) problems += "unknown seq '$it'" }
        for (k in listOf("loc")) (p[k] as? String)?.let { if (types.locs.types.values.none { t -> t.internalName == it }) problems += "unknown loc '$it'" }
        ((p["pool"] as? Map<*, *>)?.get("loc") as? String)?.let { if (types.locs.types.values.none { t -> t.internalName == it }) problems += "unknown loc '$it'" }
        for (k in listOf("warn_spotanim", "strike_spotanim", "projectile", "rise_spotanim", "spotanim")) {
            (p[k] as? String)?.let { if (spot(it) == null) problems += "unknown spotanim '$it'" }
        }
        // Amoxliatl's: every range a [lo, hi] (lo <= hi), and every pool a loc, its ticks and its damage.
        // Only for these effects: qte's damage is one number (Vardorvis, CI 51199511438 failed boot on it).
        if (move.effect in RANGED_EFFECTS) for (k in listOf("count", "damage", "heal")) if (k in p && !isRange(p[k])) problems += "$k is [lo, hi]"
        val pools = listOfNotNull(p.takeIf { move.effect == "lasting_pool" }, (p["pool"] as? Map<*, *>)?.takeIf { move.effect == "breakable_blocks" })
        if (move.effect == "breakable_blocks" && p["pool"] !is Map<*, *>) problems += "breakable_blocks needs pool = { loc, ticks, damage }"
        if (move.effect == "breakable_blocks" && !isRange(p["count"])) problems += "breakable_blocks needs count = [lo, hi]"
        if (move.effect == "breakable_blocks" && !isRange(p["heal"])) problems += "breakable_blocks needs heal = [lo, hi]"
        if (move.effect == "scatter_strikes" && (!isRange(p["count"]) || !isRange(p["damage"]))) problems += "scatter_strikes needs count and damage"
        if (move.effect == "scatter_strikes") {
            if ("style" in p && p["style"] !in STRIKE_STYLES) problems += "scatter_strikes' style is melee, ranged or magic"
            if ("prayer_blocks" in p) {
                if ("style" !in p) problems += "scatter_strikes' prayer_blocks needs a style a prayer protects from"
                val share = p["prayer_blocks"]
                if (share !is Number || share.toInt() !in 0..99) problems += "scatter_strikes' prayer_blocks is a share from 0 to 99"
            }
            if ("stun_ticks" in p) {
                val stun = p["stun_ticks"]
                if (stun !is Number || stun.toDouble() != stun.toInt().toDouble() || stun.toInt() < 1) {
                    problems += "scatter_strikes' stun_ticks is a number of ticks from 1"
                }
            }
            if (AoeTarget.LANDS_AFTER_DEATH in p && p[AoeTarget.LANDS_AFTER_DEATH] !is Boolean) problems += "scatter_strikes' lands_after_death is true or false"
        }
        for (pool in pools) {
            // A loc, or for a lasting_pool a spotanim instead (no loc in the cache: Duke Sucellus's gas), not both.
            val shown = pool["spotanim"] is String && move.effect == "lasting_pool"
            if (pool["loc"] !is String && !shown) problems += "a pool needs a loc (a lasting_pool: or a spotanim)"
            if (pool["loc"] is String && pool["spotanim"] != null) problems += "a pool is a loc or a spotanim, not both"
            if (pool["end_spotanim"] != null && !shown) problems += "a pool's end_spotanim needs its spotanim"
            (pool["end_spotanim"] as? String)?.let { if (spot(it) == null) problems += "unknown spotanim '$it'" }
            if (((pool["ticks"] as? Number)?.toInt() ?: 0) < 1) problems += "a pool needs ticks from 1"
            if (!isRange(pool["damage"])) problems += "a pool needs damage = [lo, hi]"
            (pool["spread"] as? Number)?.let { if (it.toInt() !in 0..2) problems += "a pool's spread is 0 to 2" }
        }
        if (move.effect == "lasting_pool") {
            if ("at_nearest" in p && atTiles(p["at_nearest"]) == null) problems += "lasting_pool's at_nearest is [[x, z], ..]"
            val listed = atTiles(p["at_nearest"])?.size
            if ("nearest" in p) {
                val nth = (p["nearest"] as? Number)?.toInt()
                if (listed == null) problems += "lasting_pool's nearest needs at_nearest"
                else if (nth == null || nth !in 1..listed) problems += "lasting_pool's nearest is from 1 to the tiles in at_nearest ($listed)"
            }
            if ("spread" in p && "at_nearest" !in p) problems += "lasting_pool's spread needs at_nearest (on the player's tile it is one tile: around_player)"
            if ("around_player" in p) {
                if (((p["around_player"] as? Number)?.toInt() ?: -1) !in 1..2) problems += "lasting_pool's around_player is 1 or 2"
                if ("at_nearest" in p) problems += "lasting_pool's around_player can't go with at_nearest: one place"
            }
            if ("worn_damage" in p) {
                val worn = p["worn_damage"] as? Map<*, *>
                val item = worn?.get("item") as? String
                if (worn == null || worn.keys != setOf("item", "damage") || item == null || !isRange(worn["damage"])) {
                    problems += "lasting_pool's worn_damage is { item, damage = [lo, hi] }"
                } else if (types.objs.types.values.none { it.internalName == item }) {
                    problems += "lasting_pool's worn_damage: unknown item '$item'"
                }
            }
            // `loc_footprint`: one loc, as big as the square, on its south-west tile (Zulrah's 3x3 venom cloud).
            if ("loc_footprint" in p) {
                if (p["loc_footprint"] !is Boolean) problems += "lasting_pool's loc_footprint is true or false"
                if (p["loc_footprint"] == true && (p["loc"] !is String || ((p["spread"] as? Number)?.toInt() ?: 0) < 1)) {
                    problems += "lasting_pool's loc_footprint needs a loc and a spread from 1"
                }
            }
            if ("prayer_drain" in p && ((p["prayer_drain"] as? Number)?.toInt() ?: 0) < 1) problems += "lasting_pool's prayer_drain is a number from 1"
            if ("below_hp_percent" in p && ((p["below_hp_percent"] as? Number)?.toInt() ?: 0) !in 1..99) {
                problems += "lasting_pool's below_hp_percent is from 1 to 99"
            }
        }
        if (move.effect == "sweeping_hazards") problems += sweepProblems(p)
        if (move.effect == "entangle") {
            if (((p["ticks"] as? Number)?.toInt() ?: 0) < 1) problems += "entangle's ticks is a number from 1"
            if ("damage" in p && ((p["damage"] as? Number)?.toInt() ?: -1) < 0) problems += "entangle's damage is a number from 0"
            if ("loosen" in p && ((p["loosen"] as? Number)?.toInt() ?: -1) < 0) problems += "entangle's loosen is a number from 0"
            if ("loosen" in p && p["loosen_message"] !is String) problems += "entangle's loosen needs its loosen_message"
        }
        if (move.effect == "qte") {
            if (iface(p["interface"] as? String) == null) problems += "unknown interface '${p["interface"]}'"
            val most = (p["most"] as? Number)?.toInt() ?: 0
            for (n in 1..most) {
                if (component(p, n) == null) problems += "no component ${p["interface"]}:${p["model"]}$n"
                if (varbit(p, n) == null) problems += "no varbit ${p["varbit"]}$n"
            }
            for (k in listOf("setup_script", "fade_script")) (p[k] as? String)?.let { if (script(it) == null) problems += "unknown clientscript '$it'" }
        }
        return problems
    }

    /**
     * [effect] of [spec]'s (a made-up spec) at [target] now, as a [BossMoveEvent] runs it for a spec boot loaded. Tests
     * only: boot never calls it.
     */
    public fun startMove(spec: BossSpec, npc: Npc, target: Player, effect: SpecEffect) {
        specs[spec.npc.main] = spec
        start(npc, target, effect)
    }

    private fun start(npc: Npc, target: Player, effect: SpecEffect) {
        val spec = specs[npc.type.internalName ?: return] ?: return
        val fight = fights.getOrPut(npc) { Fight() }
        when (effect.effect) {
            "dash_strikes" -> dash(fight, npc, target, effect.params)
            "sweeping_hazards" -> sweep(spec, fight, npc, effect.params)
            "gaze" -> gaze(spec, fight, npc, target, effect.params)
            "qte" -> qte(fight, npc, target, effect.params)
            "scatter_strikes" -> scatter(spec, fight, npc, target, effect.params)
            "lasting_pool" -> {
                val p = effect.params
                // `below_hp_percent`: only while his hitpoints are below that share (Duke Sucellus's second flare).
                val below = (p["below_hp_percent"] as? Number)?.toInt()
                if (below != null && npc.hitpoints * 100 >= below * npc.baseHitpointsLvl.coerceAtLeast(1)) return
                val near = nearestOf(p["at_nearest"], target.coords, (p["nearest"] as? Number)?.toInt() ?: 1)
                if (near != null) {
                    // `at_nearest`: on the listed tile nearest the player (the `nearest`-th), `spread` round it.
                    val tiles = around(near, (p["spread"] as? Number)?.toInt() ?: 0)
                    later(fight, npc, ticks(p, "delay_ticks", 0)) { pool(fight, npc, tiles, p, onFloor = true) }
                    return
                }
                // The tile the player stood on: a floor, whatever the map's flags say (the test map's tile under the
                // player read BLOCK_WALK, CI 51209336427, and the pool never formed). `around_player = S`: the square
                // of S round it (the rune dragon's bolts, avoided by running 4-5 squares away).
                val at = target.coords
                val tiles = around(at, (p["around_player"] as? Number)?.toInt() ?: 0)
                val only = if (spec.questBoss) target else null
                val cast = clock.cycle
                later(fight, npc, ticks(p, "delay_ticks", 0)) {
                    // Not if the target's stage moved on between the cast and now ([BossQuestPoolsEnd]).
                    if (only != null && (fight.poolsEnded[only] ?: -1) >= cast) return@later
                    pool(fight, npc, tiles, p, onFloor = true, only = only)
                }
            }
            "breakable_blocks" -> blocks(spec, fight, npc, target, effect.params)
            "entangle" -> entangle(spec, fight, npc, target, effect.params)
        }
    }

    /** Runs [action] [ticks] from now, unless [npc]'s fight has ended or he is dead. */
    private fun later(fight: Fight, npc: Npc, ticks: Int, action: () -> Unit) {
        queues.add(ticks) {
            if (fights[npc] === fight && npc.isSlotAssigned && npc.hitpoints > 0) action()
        }
    }

    /** [later], but also once he is dead: only his fight's end (a reset, his respawn) stops it. */
    private fun laterEvenDead(fight: Fight, npc: Npc, ticks: Int, action: () -> Unit) {
        queues.add(ticks) { if (fights[npc] === fight) action() }
    }

    private fun endFight(npc: Npc) {
        val fight = fights.remove(npc) ?: return
        for (spawned in fight.spawned) if (spawned.isSlotAssigned) npcRepo.del(spawned, Int.MAX_VALUE)
        for ((tile, pool) in fight.pools) pool.loc?.let { loc -> locRepo.findExact(tile, loc)?.let { locRepo.del(it, Int.MAX_VALUE) } }
        fight.pools.clear()
        for ((player, qte) in qtes.entries.toList()) if (qte.fight === fight) finishQte(player, qte, hurt = false)
        for ((player, hold) in holds.entries.toList()) if (hold.fight === fight) release(player, hold)
        if (npc.isSlotAssigned) npc.clearTimer(BossMoveTimers.entangle)
    }

    private fun endFights(spec: BossSpec) {
        val names = setOf(spec.npc.main) + spec.npc.variants
        for (npc in fights.keys.toList()) if (npc.type.internalName in names) endFight(npc)
    }

    /* dash_strikes */

    private fun dash(fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val darts = byHitpoints(p["count_by_hp"], npc.hitpoints)
        val first = (p["first_ticks"] as? Number)?.toInt() ?: 1
        val land = (p["land_ticks"] as? Number)?.toInt() ?: 3
        for (i in 0 until darts) {
            later(fight, npc, first + i) {
                if (!target.isSlotAssigned || target.coords.level != npc.coords.level) return@later
                beside(npc, target)?.let {
                    PathingEntityCommon.teleport(npc, collision, it)
                    // A teleport ends his interaction: he goes on fighting the player (CI 51195808248: he stopped).
                    npc.opPlayer2(target, aiInteractions)
                }
                (p["anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }?.let { npc.anim(it) }
                npc.facePlayer(target)
                val crack = target.coords
                spot(p["warn_spotanim"] as? String)?.let { world.spotanimMap(it, crack) }
                later(fight, npc, land) {
                    spot(p["strike_spotanim"] as? String)?.let { world.spotanimMap(it, crack) }
                    strikeTiles(npc, setOf(crack), p)
                }
            }
        }
    }

    /** A tile beside [target] that [npc] fits on, south-west corner (the Wiki: he darts around the player). */
    private fun beside(npc: Npc, target: Player): CoordGrid? {
        val size = npc.visType.size
        val sides = buildList { for (o in -size..1) { add(o to 1); add(o to -size); add(1 to o); add(-size to o) } }.distinct().toMutableList()
        while (sides.isNotEmpty()) {
            val (dx, dz) = sides.removeAt(random.of(sides.size))
            val sw = target.coords.translate(dx, dz)
            if (sw != npc.coords && fits(npc, sw)) return sw
        }
        return null
    }

    private fun fits(npc: Npc, sw: CoordGrid): Boolean {
        val size = npc.visType.size
        for (x in 0 until size) {
            for (z in 0 until size) {
                val t = sw.translate(x, z)
                val underHim = t.x in npc.coords.x until npc.coords.x + size && t.z in npc.coords.z until npc.coords.z + size
                if (!underHim && (collision[t.x, t.z, t.level] and BLOCKED) != 0) return false
            }
        }
        return true
    }

    /** Whoever stands on one of [tiles]: 0..`max_hit`, through prayer unless the params give `prayer_blocks`. */
    private fun strikeTiles(npc: Npc, tiles: Set<CoordGrid>, p: Map<String, Any?>) {
        val max = (p["max_hit"] as? Number)?.toInt() ?: 0
        for (player in players) {
            if (player.coords !in tiles || BossArenas.passesOver(npc, player)) continue
            player.queueHit(npc, 1, HitType.Typeless, random.of(0..max))
        }
    }

    /* scatter_strikes */

    private fun scatter(spec: BossSpec, fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val (fewest, most) = range(p["count"])
        val radius = ticks(p, "radius", 6)
        val centre = target.coords
        val open = ArrayList<CoordGrid>()
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                val t = centre.translate(dx, dz)
                if (t != centre && spec.contains(t) && walkable(t)) open += t
            }
        }
        val tiles = (listOf(centre) + some(open, random.of(fewest, most) - 1)).toSet()
        fight.strikes = tiles
        val spot = spot(p["spotanim"] as? String)
        if (spot != null) for (t in tiles) world.spotanimMap(spot, t)
        val (min, max) = range(p["damage"])
        // `style` + `prayer_blocks` (Duke Sucellus's slam): the strike is that style and its protection prayer takes
        // that share off; without them, typeless as before.
        val type = STRIKE_STYLES[p["style"] as? String]
        val share = (p["prayer_blocks"] as? Number)?.toInt()
        // `stun_ticks`: whoever it strikes is stunned too (Zulrah's tail: "20-30 damage and be stunned").
        val stunTicks = (p["stun_ticks"] as? Number)?.toInt()
        // `lands_after_death`: it lands though he died meanwhile (Zulrah: "existing attacks will cause damage even after
        // it is killed"); his fight's end (a reset: leave, logout) still takes it.
        val afterDeath = p[AoeTarget.LANDS_AFTER_DEATH] == true
        val landTicks = ticks(p, "land_ticks", 3)
        val strike: () -> Unit = strike@{
            // An npc that left the world can't deal its hit (it is dropped): its stun goes with it, both or neither.
            if (!npc.isSlotAssigned) return@strike
            for (player in players) {
                if (player.coords !in tiles || BossArenas.passesOver(npc, player)) continue
                if (type == null) {
                    player.queueHit(npc, 1, HitType.Typeless, random.of(min, max))
                } else {
                    val modifier = share?.let { PartialPrayerHitModifier(it) } ?: SpecialStandardHitModifier
                    player.queueHit(npc, 1, type, random.of(min, max), modifier = modifier)
                }
                if (stunTicks != null) {
                    BossSpecAttacks.stunPlayer(npc, player, stunTicks)
                    BossSpecEngine.strikeStuns++
                }
            }
        }
        if (afterDeath) laterEvenDead(fight, npc, landTicks, strike) else later(fight, npc, landTicks, strike)
    }

    private fun walkable(t: CoordGrid): Boolean = (collision[t.x, t.z, t.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    /* lasting_pool, and the pools breakable_blocks leave */

    /** `at_nearest`'s tile that is the [nth] nearest [to] (1: the nearest; ties in the list's order), or null: no list. */
    internal fun nearestOf(value: Any?, to: CoordGrid, nth: Int): CoordGrid? {
        val tiles = atTiles(value)?.map { (x, z) -> CoordGrid(x, z, to.level) } ?: return null
        val sorted = tiles.withIndex().sortedWith(compareBy({ it.value.chebyshevDistance(to) }, { it.index })).map { it.value }
        return sorted.getOrNull(nth - 1)
    }

    /** `at_nearest`: [[x, z], ..] (any level: the player's), or null if it isn't one. */
    internal fun atTiles(value: Any?): List<Pair<Int, Int>>? {
        val rows = (value as? List<*>)?.map { r -> (r as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null } ?: return null
        if (rows.isEmpty() || rows.any { it.size != 2 }) return null
        return rows.map { it[0] to it[1] }
    }

    /** The square of [spread] round [centre]. */
    private fun around(centre: CoordGrid, spread: Int): List<CoordGrid> =
        buildList { for (dx in -spread..spread) for (dz in -spread..spread) add(centre.translate(dx, dz)) }

    /** [onFloor]: the tiles are known floor (where the player stood), so the map isn't asked. */
    private fun pool(fight: Fight, npc: Npc, tiles: Collection<CoordGrid>, p: Map<*, *>, onFloor: Boolean = false, only: Player? = null) {
        // A loc, or (`spotanim`, Duke Sucellus's gas: no loc in the cache) a spotanim as it forms and `end_spotanim`.
        val loc = (p["loc"] as? String)?.let { name -> types.locs.types.values.first { it.internalName == name } }
        val ticks = (p["ticks"] as Number).toInt()
        val (min, max) = range(p["damage"])
        val drain = (p["prayer_drain"] as? Number)?.toInt() ?: 0
        // `worn_damage = { item, damage }`: a player wearing item takes that instead (insulated boots, the rune dragon's bolts).
        val worn = p["worn_damage"] as? Map<*, *>
        val wornId = (worn?.get("item") as? String)?.let { name -> types.objs.types.values.first { it.internalName == name }.id } ?: -1
        val (wornMin, wornMax) = if (worn != null) range(worn["damage"]) else 0 to 0
        val formed = ArrayList<CoordGrid>()
        // `loc_footprint`: one loc covers the square, from its south-west tile; without it, one loc per tile.
        val footprint = if (p["loc_footprint"] == true) tiles.minWithOrNull(compareBy({ it.x }, { it.z })) else null
        for (t in tiles) {
            if ((!onFloor && !walkable(t)) || t in fight.pools) continue
            fight.pools[t] = Pool(loc, clock.cycle, clock.cycle + ticks, min, max, drain, only, wornId, wornMin, wornMax)
            formed += t
            if (loc != null && (footprint == null || t == footprint)) locRepo.add(t, loc, ticks, LocAngle.West, LocShape.CentrepieceStraight)
        }
        if (loc == null && formed.isNotEmpty()) {
            // On the middle tile: the cloud covers the square.
            val middle = formed[formed.size / 2]
            spot(p["spotanim"] as? String)?.let { world.spotanimMap(it, middle) }
            spot(p["end_spotanim"] as? String)?.let { end -> later(fight, npc, ticks) { world.spotanimMap(end, middle) } }
        }
    }

    /** Each tick as it starts: every fight's pools, then every bleed (see startup). */
    private fun tickLasting() {
        val now = clock.cycle
        if (fights.isNotEmpty()) for ((npc, fight) in fights.entries.toList()) poolTick(fight, npc, now)
        // A quest_boss's fight (no arena resets it) goes once he is gone and his pools are over.
        if (fights.isNotEmpty()) {
            fights.entries.removeIf { (npc, fight) ->
                !npc.isSlotAssigned && fight.pools.isEmpty() && specs[npc.type.internalName.orEmpty()]?.questBoss == true
            }
        }
        if (bleeds.isNotEmpty()) for ((player, bleed) in bleeds.entries.toList()) bleedTick(player, bleed, now)
        if (holds.isNotEmpty()) for ((player, hold) in holds.entries.toList()) if (holdGone(player, hold)) release(player, hold)
    }

    /**
     * Each tick: whoever stands on a pool is hurt; a pool whose time is up is gone (its loc went by its duration). A
     * pool hurts from the tick after it formed, and not while he is dead or gone; his fight's end (a reset or his
     * respawn) takes its pools with it.
     */
    private fun poolTick(fight: Fight, npc: Npc, now: Int) {
        if (fight.pools.isEmpty()) return
        fight.pools.values.removeIf { it.until <= now }
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        for (player in players) {
            val pool = fight.pools[player.coords] ?: continue
            if (pool.formed >= now || BossArenas.passesOver(npc, player)) continue
            if (pool.only != null && player !== pool.only) continue
            val worn = pool.wornId >= 0 && player.worn.objs.any { it?.id == pool.wornId }
            player.queueHit(npc, 1, HitType.Typeless, if (worn) random.of(pool.wornMin, pool.wornMax) else random.of(pool.min, pool.max))
            // `prayer_drain`: that many prayer points each tick on it (Duke Sucellus's gas).
            if (pool.drain > 0) player.statSub(stats.prayer, pool.drain, 0)
        }
    }

    /** [BossQuestPoolsEnd]: every fight's pools thrown at [player] alone go, with their locs, and none cast before forms. */
    private fun endPoolsOf(player: Player) {
        for ((npc, fight) in fights) {
            // A live boss's fight is never touched (his pools have no single target).
            if (specs[npc.type.internalName.orEmpty()]?.questBoss != true) continue
            fight.poolsEnded[player] = clock.cycle
            val mine = fight.pools.filterValues { it.only === player }
            for ((tile, pool) in mine) {
                pool.loc?.let { loc -> locRepo.findExact(tile, loc)?.let { locRepo.del(it, Int.MAX_VALUE) } }
                fight.pools.remove(tile)
            }
        }
    }

    /** Pool tiles (tests). */
    public fun poolTiles(npc: Npc): Set<CoordGrid> = fights[npc]?.pools?.keys?.toSet().orEmpty()

    /** The tiles of his last scatter_strikes (tests). */
    public fun lastStrikes(npc: Npc): Set<CoordGrid> = fights[npc]?.strikes.orEmpty()

    /* breakable_blocks */

    /** The blocks of each boss's fight: block -> its fight and boss. */
    private val blockOwners = IdentityHashMap<Npc, Pair<Fight, Npc>>()

    private fun blocks(spec: BossSpec, fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        val (fewest, most) = range(p["count"])
        val radius = ticks(p, "radius", 2)
        val centre = target.coords
        val open = ArrayList<CoordGrid>()
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                val t = centre.translate(dx, dz)
                if (t != centre && spec.contains(t) && walkable(t) && (collision[t.x, t.z, t.level] and CollisionFlag.BLOCK_NPCS) == 0) open += t
            }
        }
        val ticks = ticks(p, "ticks", 15)
        (p["message"] as? String)?.let { target.mes(it) }
        val placed = some(open, random.of(fewest, most)).map { at ->
            val block = Npc(type, at)
            npcRepo.add(block, ticks + 2)
            // It stands where it lands.
            block.mode = NpcMode.None
            fight.spawned += block
            blockOwners[block] = fight to npc
            block
        }
        later(fight, npc, ticks) {
            val (healMin, healMax) = range(p["heal"])
            val pool = p["pool"] as Map<*, *>
            val spread = ticks(pool, "spread", 1)
            for (block in placed) {
                blockOwners.remove(block)
                if (!block.isSlotAssigned || block.hitpoints <= 0) continue
                npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, random.of(healMin, healMax)))
                val tiles = (-spread..spread).flatMap { dx -> (-spread..spread).map { dz -> block.coords.translate(dx, dz) } }
                npcRepo.del(block, Int.MAX_VALUE)
                pool(fight, npc, tiles, pool)
            }
        }
    }

    /** Only melee hurts a block, and a melee hit is the attacker's max hit, at attack speed 1 (Wiki "Unstable ice"). */
    private fun registerBlocks(script: ScriptContext, p: Map<String, Any?>) {
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        script.onModifyNpcHit(type) {
            val attacker = if (hit.isFromPlayer) hit.sourceSlot?.let { players[it] } else null
            if (attacker == null || hit.type != HitType.Melee) {
                hit.damage = 0
                return@onModifyNpcHit
            }
            hit.damage = maxOf(attacker.vars[varps.com_maxhit], npc.hitpoints)
            attacker.actionDelay = clock.cycle + 1
        }
        // Destroyed: gone at once (no drops, no death anim of its own). It never hits back.
        script.onNpcQueue(type, queueTypes.death) {
            blockOwners.remove(npc)
            npcRepo.del(npc, Int.MAX_VALUE)
        }
        script.onNpcQueue(type, queueTypes.com_retaliate_player) {}
    }

    /** [n] of [tiles] at random (all of them if there are fewer). */
    private fun some(tiles: List<CoordGrid>, n: Int): List<CoordGrid> {
        val left = tiles.toMutableList()
        return List(n.coerceIn(0, left.size)) { left.removeAt(random.of(left.size)) }
    }

    private fun isRange(value: Any?): Boolean {
        val list = (value as? List<*>)?.map { (it as? Number)?.toInt() ?: return false } ?: return false
        return list.size == 2 && list[0] in 0..list[1]
    }

    private fun range(value: Any?): Pair<Int, Int> {
        val list = (value as List<*>).map { (it as Number).toInt() }
        return list[0] to list[1]
    }

    private fun ticks(p: Map<*, *>, key: String, default: Int): Int = (p[key] as? Number)?.toInt() ?: default

    /* sweeping_hazards */

    private fun sweep(spec: BossSpec, fight: Fight, npc: Npc, p: Map<String, Any?>) {
        val centre = spec.arena.spawn?.let { CoordGrid(it.x, it.z, it.level) } ?: npc.spawnCoords
        val extra = (p["extra_percent"] as? Number)?.toInt() ?: 0
        var count = byHitpoints(p["count_by_hp"], npc.hitpoints)
        val extraBelow = (p["extra_below"] as? Number)?.toInt() ?: Int.MAX_VALUE
        val extraAbove = (p["extra_above"] as? Number)?.toInt() ?: 0
        if (npc.hitpoints in extraAbove until extraBelow && extra > 0 && random.of(1, 100) <= extra) count++
        val pool = (p["paths"] as List<*>).map { path -> (path as List<*>).map { (it as Number).toInt() } }.toMutableList()
        val chosen = List(minOf(count, pool.size)) { pool.removeAt(random.of(pool.size)) }
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        val size = (p["size"] as? Number)?.toInt() ?: type.size
        val windup = (p["windup_ticks"] as? Number)?.toInt() ?: 4
        val steps = (p["steps"] as List<*>).map { (it as Number).toInt() }
        val windupAnim = (p["windup_anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }
        val anim = (p["anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }
        // Opt-in `hit_once`: the whole sweep strikes a player once, by whichever hazard reaches them first (Galvek's
        // tsunami: a player stepping into the next column isn't struck again). Without it each hazard strikes once.
        val once = if (p["hit_once"] == true) HashSet<Player>() else null
        for ((dx, dz, hx, hz) in chosen) {
            val axe = Npc(type, centre.translate(dx, dz))
            npcRepo.add(axe, windup + steps.size + 2)
            fight.spawned += axe
            windupAnim?.let { axe.anim(it) }
            val struck = once ?: HashSet<Player>()
            var from = axe.coords
            for ((i, step) in steps.withIndex()) {
                val legFrom = from
                val legTo = from.translate(hx * step, hz * step)
                later(fight, npc, windup + i) {
                    if (!axe.isSlotAssigned) return@later
                    PathingEntityCommon.teleport(axe, collision, legTo)
                    anim?.let { axe.anim(it) }
                    val x1 = minOf(legFrom.x, legTo.x)
                    val z1 = minOf(legFrom.z, legTo.z)
                    val x2 = maxOf(legFrom.x, legTo.x) + size - 1
                    val z2 = maxOf(legFrom.z, legTo.z) + size - 1
                    for (player in players) {
                        val c = player.coords
                        if (c.level != axe.coords.level || c.x !in x1..x2 || c.z !in z1..z2) continue
                        if (BossArenas.passesOver(npc, player) || !struck.add(player)) continue
                        axeHit(npc, player, p)
                    }
                }
                from = legTo
            }
        }
    }

    private fun axeHit(npc: Npc, player: Player, p: Map<String, Any?>) {
        val max = (p["max_hit"] as? Number)?.toInt() ?: 0
        // Opt-in `min_hit`: a hit rolls from it (Galvek's tsunami, Mod Ash: "70-120 inclusive"). Without it, from 0.
        val min = (p["min_hit"] as? Number)?.toInt() ?: 0
        if (p["style"] == TYPELESS) {
            // Opt-in `style = "typeless"`: no prayer stands in its way (a wave, not a weapon).
            player.queueHit(npc, 1, HitType.Typeless, random.of(min..max))
        } else {
            val share = (p["prayer_blocks"] as? Number)?.toInt()
            val modifier = share?.let { PartialPrayerHitModifier(it) } ?: SpecialStandardHitModifier
            player.queueHit(npc, 1, HitType.Melee, random.of(min..max), modifier = modifier)
        }
        val bleed = p["bleed"] as? Map<*, *> ?: return
        val damage = (bleed["damage"] as Number).toInt()
        val every = (bleed["every"] as Number).toInt()
        val ticks = (bleed["ticks"] as Number).toInt()
        addBleed(player, damage, every, ticks)
    }

    /**
     * `sweeping_hazards`' opt-in keys: `min_hit` from 1 up to its `max_hit`; `style` only "typeless" (left out: the
     * melee hit a prayer meets), which no prayer meets, so it can't go with `prayer_blocks`.
     */
    private fun sweepProblems(p: Map<String, Any?>): List<String> {
        val problems = ArrayList<String>()
        if ("hit_once" in p && p["hit_once"] != true) problems += "hit_once is true or left out"
        if ("min_hit" in p) {
            val min = p["min_hit"] as? Number
            val max = (p["max_hit"] as? Number)?.toInt()
            when {
                min == null || min.toDouble() != min.toInt().toDouble() || min.toInt() < 1 -> problems += "sweeping_hazards' min_hit is a number from 1"
                max == null || min.toInt() > max -> problems += "sweeping_hazards' min_hit needs a max_hit at least as high"
            }
        }
        if ("style" in p) {
            if (p["style"] != TYPELESS) problems += "sweeping_hazards' style is \"typeless\" or left out"
            else if ("prayer_blocks" in p) problems += "sweeping_hazards' typeless hit meets no prayer: prayer_blocks can't go with it"
        }
        return problems
    }

    /** A bleed on [player] from now (a new one takes the place of the one they had). */
    private fun addBleed(player: Player, damage: Int, every: Int, ticks: Int) {
        val now = clock.cycle
        bleeds[player] = Bleed(damage, every, now, now + ticks, now, player.coords)
    }

    /** A bleed of [damage] every [every] ticks for [ticks] on [player] now, as a sweeping axe's. Tests only. */
    public fun startBleed(player: Player, damage: Int, every: Int, ticks: Int) {
        addBleed(player, damage, every, ticks)
    }

    /**
     * Each tick of a bleed: it hits every `every` ticks, and every tick the player has moved (Wiki: "3 damage every 3
     * ticks, or every tick if moving, for 14 ticks"; it doesn't end with a teleport). Prayer doesn't touch it. A logout
     * or its time up ends it.
     */
    private fun bleedTick(player: Player, bleed: Bleed, now: Int) {
        if (bleeds[player] !== bleed) return
        if (!player.isSlotAssigned || now > bleed.until) {
            bleeds.remove(player)
            return
        }
        if (bleed.started >= now) return
        val moved = player.coords != bleed.at
        bleed.at = player.coords
        if (moved || now - bleed.lastHit >= bleed.every) {
            bleed.lastHit = now
            player.queueHit(1, HitType.Typeless, bleed.damage, hitmark = hitmark_groups.bleed)
        }
    }

    /* gaze */

    private fun gaze(spec: BossSpec, fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val centre = spec.arena.spawn?.let { CoordGrid(it.x, it.z, it.level) } ?: npc.spawnCoords
        val spread = (p["spread"] as? Number)?.toInt() ?: 3
        val size = npc.visType.size
        val tiles =
            buildList {
                for (dx in -spread..spread) for (dz in -spread..spread) {
                    val t = centre.translate(dx, dz)
                    val nearHim = t.x in npc.coords.x - 1..npc.coords.x + size && t.z in npc.coords.z - 1..npc.coords.z + size
                    if (!nearHim) add(t)
                }
            }
        val at = if (tiles.isEmpty()) centre else tiles[random.of(tiles.size)]
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        val flight = (p["flight_ticks"] as? Number)?.toInt() ?: 3
        val head = Npc(type, at)
        npcRepo.add(head, flight + 3)
        fight.spawned += head
        head.facePlayer(target)
        (p["message"] as? String)?.let { target.mes(it) }
        spot(p["projectile"] as? String)?.let { world.projAnim(head, target, it, projanims.magic_spell) }
        val style = BossAttackRules.styleType(p["style"] as? String ?: "ranged") ?: HitType.Ranged
        later(fight, npc, flight) {
            if (!target.isSlotAssigned || prayed(style, target)) return@later
            val drain = (p["prayer_drain"] as? Number)?.toInt() ?: 0
            if (drain > 0) target.statSub(stats.prayer, drain, 0)
            protectionOff(target)
            prayerLocked[target] = clock.cycle + ((p["lock_ticks"] as? Number)?.toInt() ?: 0)
            (p["locked_message"] as? String)?.let { target.mes(it) }
        }
    }

    /** Turns [player]'s protection prayers off (the others stay on). */
    private fun protectionOff(player: Player) {
        for (prayer in listOf(varbits.protect_from_melee, varbits.protect_from_missiles, varbits.protect_from_magic)) {
            if (player.vars[prayer] != 0) VarPlayerIntMapSetter.set(player, prayer, 0)
        }
        if (player.vars[varbits.enabled_prayers] == 0) player.disablePrayers() else player.appearance.overheadIcon = null
    }

    /* qte */

    private fun registerQte(context: ScriptContext, p: Map<String, Any?>) {
        val most = (p["most"] as Number).toInt()
        for (n in 1..most) {
            val component = checkNotNull(component(p, n))
            context.onIfOverlayButton(component) { click(player, n) }
        }
    }

    private fun qte(fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        if (target in qtes) return
        val fewest = (p["fewest"] as Number).toInt()
        val most = (p["most"] as Number).toInt()
        val count = minOf(most, fewest + fight.qtes)
        fight.qtes++
        val window = (p["window_ticks"] as? Number)?.toInt() ?: 5
        target.abortRoute()
        target.clearInteraction()
        target.freeze(window + 1, source = npc, immunityTicks = 0)
        (p["message"] as? String)?.let { target.mes(it) }
        for (n in 1..count) VarPlayerIntMapSetter.set(target, checkNotNull(varbit(p, n)), 1)
        val iface = checkNotNull(iface(p["interface"] as String))
        target.ifOpenFullOverlay(iface, events)
        for (n in 1..count) target.ifSetEvents(checkNotNull(component(p, n)), -1..-1, IfEvent.Op1)
        (p["setup_script"] as? String)?.let { script(it) }?.let { target.runClientScript(it, count) }
        val qte = Qte(fight, npc, p, (1..count).toMutableSet())
        qtes[target] = qte
        BossAttackLimits.limit(npc, emptySet())
        queues.add(window) { if (qtes[target] === qte) finishQte(target, qte, hurt = true) }
    }

    private fun click(player: Player, n: Int) {
        val qte = qtes[player] ?: return
        if (!qte.left.remove(n)) return
        VarPlayerIntMapSetter.set(player, checkNotNull(varbit(qte.p, n)), 0)
        if (qte.left.isEmpty()) finishQte(player, qte, hurt = true)
    }

    private fun finishQte(player: Player, qte: Qte, hurt: Boolean) {
        qtes.remove(player)
        BossAttackLimits.limit(qte.npc, null)
        val most = (qte.p["most"] as Number).toInt()
        for (n in 1..most) varbit(qte.p, n)?.let { if (player.vars[it] != 0) VarPlayerIntMapSetter.set(player, it, 0) }
        (qte.p["fade_script"] as? String)?.let { script(it) }?.let { player.runClientScript(it) }
        val iface = iface(qte.p["interface"] as String)
        if (iface != null) queues.add(1) { if (player.isSlotAssigned) player.ifCloseSub(iface, events) }
        if (!hurt || !player.isSlotAssigned) return
        if (qte.left.isEmpty()) {
            (qte.p["escape_message"] as? String)?.let { player.mes(it) }
        } else {
            (qte.p["fail_message"] as? String)?.let { player.mes(it) }
            player.queueHit(1, HitType.Typeless, (qte.p["damage"] as Number).toInt())
        }
    }

    /* entangle */

    /**
     * Holds [target] `ticks` ticks (Wiki "Hespori": the vines hold the player, "preventing movement and attacks"): a
     * freeze for the walk, the action delay for the attacks, a stun for Auto Retaliate. Each click on a tile or an npc
     * while held counts in [entangleTick]; still held at the end, `damage`.
     */
    private fun entangle(spec: BossSpec, fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        if (target in holds || !target.isValidTarget()) return
        val ticks = ticks(p, "ticks", 10)
        // The npc is the source: his death ends the freeze; the range is the arena's, not the freeze's default 12.
        if (!target.freeze(ticks + 1, source = npc, immunityTicks = 0, range = ENTANGLE_RANGE)) return
        val now = clock.cycle
        val delay = maxOf(target.actionDelay, now + ticks + 1)
        holds[target] = Hold(fight, npc, spec, p, until = now + ticks, actionDelayBefore = target.actionDelay, actionDelaySet = delay)
        target.stun(ticks)
        target.actionDelay = delay
        target.abortRoute()
        target.clearInteraction()
        (p["message"] as? String)?.let { target.mes(it) }
        val flight = spot(p["projectile"] as? String)?.let { world.projAnim(npc, target, it, projanims.magic_spell).durations }
        spot(p["spotanim"] as? String)?.let { if (flight != null) target.spotanim(it, delay = flight.clientDelay) else target.spotanim(it) }
        npc.timer(BossMoveTimers.entangle, 1)
    }

    /** Each tick of [npc]'s entangle timer: his held players' clicks, the end of each hold, and every way out. */
    private fun entangleTick(npc: Npc) {
        val now = clock.cycle
        for ((player, hold) in holds.entries.toList()) {
            if (hold.npc !== npc) continue
            if (holdGone(player, hold)) {
                release(player, hold)
                continue
            }
            // A click this tick: a walk (the route phase made it a route) or an op on an npc, Attack included (Wiki:
            // "clicking repeatedly on either a new tile or the Hespori"; its strategy: "clicking to move or attack").
            // Counted once a tick, and dropped: the player stays put and doesn't attack. Authored: an op on another npc
            // (a flower) counts too.
            val clicked = player.routeRequest != null || player.routeDestination.isNotEmpty() || player.interaction != null
            if (clicked) {
                player.abortRoute()
                player.clearInteraction()
                hold.clicks++
                val loosen = ticks(hold.p, "loosen", 5)
                if (hold.clicks > loosen) {
                    release(player, hold)
                    (hold.p["free_message"] as? String)?.let { player.mes(it) }
                    continue
                }
                (hold.p["loosen_message"] as? String)?.let { player.mes(it) }
            }
            if (now >= hold.until) {
                release(player, hold)
                player.queueHit(1, HitType.Typeless, ticks(hold.p, "damage", 0))
            }
        }
        if (holds.values.none { it.npc === npc }) npc.clearTimer(BossMoveTimers.entangle)
    }

    /**
     * Every way out of a hold but the clicks and its end: the player left the arena, died or logged out, or his fight
     * ended or he died or is gone. Checked each tick from [tickLasting] too, which needs no one near him: with nobody
     * left in the cave his npc sleeps (region sleep) and his entangle timer stops, so a player who left would stay held.
     */
    private fun holdGone(player: Player, hold: Hold): Boolean {
        val npc = hold.npc
        return !player.isValidTarget() || !hold.spec.contains(player.coords) || fights[npc] !== hold.fight ||
            !npc.isSlotAssigned || npc.hitpoints <= 0
    }

    /** Frees [player]: no freeze, stun or held action delay is left behind. */
    private fun release(player: Player, hold: Hold) {
        if (holds[player] !== hold) return
        holds.remove(player)
        player.unfreeze(clearImmunity = true)
        player.unstun()
        // Back to what it was, unless something else has set it since.
        if (player.actionDelay == hold.actionDelaySet) player.actionDelay = maxOf(hold.actionDelayBefore, clock.cycle)
    }

    /** His death frees whoever he holds. */
    private fun releaseAll(npc: Npc) {
        for ((player, hold) in holds.entries.toList()) if (hold.npc === npc) release(player, hold)
    }

    /* Lookups */

    private fun spot(name: String?): SpotanimType? = name?.let { n -> types.spotanims.types.values.firstOrNull { it.internalName == n } }

    private fun iface(name: String?): UnpackedInterfaceType? = name?.let { n -> types.interfaces.types.values.firstOrNull { it.internalName == n } }

    private fun component(p: Map<String, Any?>, n: Int): UnpackedComponentType? {
        val name = "${p["interface"]}:${p["model"]}$n"
        return types.components.types.values.firstOrNull { it.internalName == name }
    }

    private fun varbit(p: Map<String, Any?>, n: Int): VarBitType? {
        val name = "${p["varbit"]}$n"
        return types.varbits.types.values.firstOrNull { it.internalName == name }
    }

    private fun script(name: String): Int? =
        types.clientscripts.types.values.firstOrNull { it.internalName == name || it.internalName == "[clientscript,$name]" }?.id

    public companion object {
        /** The effects this script runs (BossSpecAttacks passes them on as [BossMoveEvent]s). */
        public val EFFECTS: Set<String> =
            setOf("dash_strikes", "sweeping_hazards", "gaze", "qte", "scatter_strikes", "lasting_pool", "breakable_blocks", "entangle")
        /** `sweeping_hazards`' `style` that meets no prayer. */
        private const val TYPELESS: String = "typeless"
        /** How far from him an entangle holds (his arena's reach; leaving the arena frees the player anyway). */
        private const val ENTANGLE_RANGE: Int = 64
        /** The effects whose count, damage and heal are [lo, hi] ranges (Amoxliatl's). */
        private val RANGED_EFFECTS: Set<String> = setOf("scatter_strikes", "lasting_pool", "breakable_blocks")
        /** scatter_strikes' `style`: the protection prayer it meets. */
        internal val STRIKE_STYLES: Map<String, HitType> = mapOf("melee" to HitType.Melee, "ranged" to HitType.Ranged, "magic" to HitType.Magic)

        /** Tiles a dart can't land on (the fork's mask: scenery, walls, npcs and players). */
        private const val BLOCKED: Int =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS

        /**
         * `count_by_hp = [[above, count], ..]`, highest first: the count of the first entry his hitpoints are above
         * (Vardorvis's axes: `[[690, 1], [230, 2], [0, 3]]`).
         */
        public fun byHitpoints(table: Any?, hitpoints: Int): Int {
            val rows = (table as? List<*>).orEmpty().map { row -> (row as List<*>).map { (it as Number).toInt() } }
            return rows.firstOrNull { hitpoints > it[0] }?.get(1) ?: rows.lastOrNull()?.get(1) ?: 1
        }
    }
}

/** Custom timer 65736 (world range): a boss's entangle, each tick while he holds a player. */
internal object BossMoveTimers : TimerReferences() {
    val entangle = find("boss_moves_entangle")
}
