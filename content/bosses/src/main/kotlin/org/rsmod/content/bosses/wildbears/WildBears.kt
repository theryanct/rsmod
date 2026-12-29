package org.rsmod.content.bosses.wildbears

import jakarta.inject.Inject
import java.util.ArrayDeque
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Callisto and Artio (OSRS Wiki "Callisto", "Callisto/Strategies", "Artio"): the hook
 * `wild_bear_attacks` of specs/callisto.toml and specs/artio.toml. Arenas, stats, drops and KC come
 * from the specs; per bear only the numbers differ ([Bear]):
 * - Melee when he can reach the player: in the open he walks in to melee. Ranged (his crescent projectile) only while
 *   his next step toward the player is blocked ("until he can reach his target").
 * - His melee is "extremely accurate" with a minimum hit (Mod Ash: 35 Callisto, 15 Artio) and
 *   Protect from Melee only reduces it by ~50%.
 * - Occasionally (spec `[estimates] knockback_one_in`; unsourced: Wiki says "occasionally send out
 *   a slow magic attack", no rate, so 1 in 5 is an estimate that may be too frequent) a slow magic
 *   orb instead: without Protect from Magic when it lands the player is knocked back up to 3 tiles
 *   and stunned; damage is 5 for a full knockback, +15 per tile it could not complete (50 against a wall).
 * - At 66% and 33% health he roars and deploys bear traps across the den; after the second roar
 *   fresh traps come with every attack. A trap snares (binds) and deals up to 15.
 * Not built: the melee splash and the orb's 3x3 splash onto other players (multi-player only),
 * him breaking free of binds as he roars (npcs are not frozen here).
 */
public class WildBearsScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcList: NpcList,
    private val players: PlayerList,
    private val worldRepo: WorldRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private class Bear(val key: String, val npc: String, val minHit: Int, val rangedMax: Int, val speed: Int)

    private class State(
        val roars: MutableSet<Int> = HashSet(),
        /** Live traps: tile -> ticks left. */
        val traps: MutableMap<CoordGrid, Int> = HashMap(),
        /** His per-tick timer runs (traps to count down, or a walk in to watch). */
        var trapsQueued: Boolean = false,
        /** The player he walks in to (reach 1); his way is checked each tick until he reaches them or it closes. */
        var walkingTo: Player? = null,
    )

    private class Estimates(val knockbackOneIn: Int, val stunTicks: Int, val trapCount: Int, val trapTicks: Int, val bindTicks: Int)

    private val steps by lazy { StepValidator(collision) }
    private val states = IdentityHashMap<Npc, State>()
    private val specs: Map<String, BossSpec> by lazy { BossSpecLoader.loadAll().filter { it.key in KEYS }.associateBy { it.npc.main } }
    private val estimates = HashMap<String, Estimates>()

    /** Rolled melee damage per (bear, target), consumed by the hit modifier in queue order. */
    private val pendingMelee = HashMap<Long, ArrayDeque<Int>>()

    override fun ScriptContext.startup() {
        for (bear in BEARS) NpcAttackChoosers.register(bear.npc) { npc, target -> chooseAttack(bear, npc, target) }
        PlayerHitModifiers.register { target -> meleeThroughPrayer(this, target) }
        onEvent<NpcAttackHitEvent> {
            val bear = bearOf(npc) ?: return@onEvent
            if (type == HitType.Melee) pendingMelee.getOrPut(key(npc.slotId, target)) { ArrayDeque() }.addLast(damage)
            if (states[npc]?.roars?.contains(LAST_ROAR) == true) placeTraps(bear, npc)
        }
        onEvent<NpcKilledEvent> { if (bearOf(npc) != null) clear(npc) }
        for (bear in BEARS) BossArenas.onReset(bear.key) { for (npc in states.keys.filter { it.type.internalName == bear.npc }) clear(npc) }
        onNpcQueueWithArgs<Player>(BearQueues.orb) { orbLands(npc, it.args) }
        onNpcTimer(BearTimers.traps) { trapTick(npc) }
    }

    private fun bearOf(npc: Npc): Bear? = BEARS.firstOrNull { it.npc == npc.type.internalName }?.takeIf { BossArenas.isBoss(npc) }

    private fun estimates(bear: Bear): Estimates =
        estimates.getOrPut(bear.key) {
            val e = checkNotNull(specs[bear.npc]) { "no boss spec for ${bear.npc}" }.estimates
            fun int(k: String) = (e[k] as Number).toInt()
            Estimates(int("knockback_one_in"), int("stun_ticks"), int("trap_count"), int("trap_ticks"), int("trap_bind_ticks"))
        }

    /* Attack choice */

    private fun chooseAttack(bear: Bear, npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        val state = states.getOrPut(npc) { State() }
        val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
        val roar = ROARS.firstOrNull { percent <= it && it !in state.roars }
        if (roar != null) {
            state.roars += roar
            return NpcAttackChoice.Special(bear.speed) { boss, _ -> roar(bear, boss) }
        }
        // "If he cannot attack with melee, he will begin using a much weaker ranged attack until he can reach
        // his target" (Wiki "Callisto/Strategies"): in the open he walks in; he shoots only when his way is blocked.
        if (!NpcAttackChoosers.meleeReach(npc, target) && canStepToward(npc, target)) {
            setReach(npc, 1)
            state.walkingTo = target
            tickEvery(npc, state)
            return NpcAttackChoice.Melee(bear.speed)
        }
        // Next to the player or blocked: his ranged reach, so he is asked again when the player steps away.
        setReach(npc, RANGED_REACH)
        state.walkingTo = null
        if (WildBears.forceOrb ?: (random.of(estimates(bear).knockbackOneIn) == 0)) {
            return NpcAttackChoice.Special(bear.speed) { boss, player -> sendOrb(boss, player) }
        }
        // Every attack of his at the infobox's speed, his melee too (Artio 5; the cache's attack rate is 4).
        if (NpcAttackChoosers.meleeReach(npc, target)) return NpcAttackChoice.Melee(bear.speed)
        return NpcAttackChoice.Ranged(
            maxHit = bear.rangedMax,
            speed = bear.speed,
            anim = BearSeqs.ranged,
            impact = BearSpots.ranged_impact,
            travel = BearSpots.ranged_projectile,
        )
    }

    /**
     * His ap range: 1 walks him in to melee, [RANGED_REACH] lets him attack from afar. Kept in [NpcApRanges] (his mode
     * rebuilds the interaction every tick) and set on the live interaction for this tick, as Obor's.
     */
    private fun setReach(npc: Npc, range: Int) {
        NpcApRanges[npc] = range
        npc.interaction?.apRange = range
    }

    /** Whether his next step toward [target] is open, as an npc steps: diagonally, else along x, else along z. */
    private fun canStepToward(npc: Npc, target: Player): Boolean {
        val (dx, dz) = awayFrom(npc, target.coords)
        val size = npc.visType.size
        val at = npc.coords
        return listOf(dx to dz, dx to 0, 0 to dz).any { (x, z) ->
            (x != 0 || z != 0) && steps.canTravel(at.level, at.x, at.z, x, z, size)
        }
    }

    /* Melee: minimum hit, ~50% through Protect from Melee */

    private fun meleeThroughPrayer(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc || hit.type != HitType.Melee) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        val bear = BEARS.firstOrNull { it.npc == npc.type.internalName } ?: return
        val rolled = pendingMelee[key(slot, target)]?.pollFirst() ?: return
        if (rolled <= 0) return
        val landed = maxOf(rolled, bear.minHit)
        hit.damage = if (target.vars[varbits.protect_from_melee] == 1) landed / 2 else landed
    }

    private fun key(npcSlot: Int, target: Player): Long = (npcSlot.toLong() shl 32) or target.slotId.toLong()

    /* The knockback orb */

    private fun sendOrb(npc: Npc, target: Player) {
        npc.anim(BearSeqs.magic)
        npc.queue(BearQueues.orb, ORB_FLIGHT_TICKS, target)
    }

    private fun orbLands(npc: Npc, target: Player) {
        val bear = bearOf(npc) ?: return
        if (npc.hitpoints <= 0 || !target.isSlotAssigned || target.coords.level != npc.coords.level) return
        if (target.vars[varbits.protect_from_magic] == 1) {
            target.spotanim(BearSpots.orb_impact)
            return
        }
        val (dx, dz) = awayFrom(npc, target.coords)
        var moved = 0
        var at = target.coords
        val traps = states[npc]?.traps.orEmpty()
        while (moved < KNOCKBACK_TILES && (dx != 0 || dz != 0)) {
            val next = at.translate(dx, dz)
            if (!steps.canTravel(at.level, at.x, at.z, dx, dz) || next in traps) break
            at = next
            moved++
        }
        if (moved > 0) PathingEntityCommon.telejump(target, collision, at)
        val damage = KNOCKBACK_BASE_DAMAGE + KNOCKBACK_WALL_DAMAGE * (KNOCKBACK_TILES - moved)
        target.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
        // A Wiki stun ("knocked back and stunned"; Wiki "Stun (status)" lists Callisto and Artio): no moving and
        // no attacking, held through freeze immunity, the module's one stun (rsmod-backlog#1399). Its stunned
        // spotanim replaces orb_impact on a stun; a player who prays magic keeps the impact only.
        BossSpecAttacks.stunPlayer(npc, target, estimates(bear).stunTicks)
        target.mes("You're knocked back and stunned!") // Authored (not Wiki).
    }

    /** The step that moves [from] directly away from [npc]'s footprint (0,0 under him). */
    private fun awayFrom(npc: Npc, from: CoordGrid): Pair<Int, Int> {
        val size = npc.visType.size
        val dx =
            when {
                from.x < npc.coords.x -> -1
                from.x > npc.coords.x + size - 1 -> 1
                else -> 0
            }
        val dz =
            when {
                from.z < npc.coords.z -> -1
                from.z > npc.coords.z + size - 1 -> 1
                else -> 0
            }
        return dx to dz
    }

    /* Roar and bear traps */

    private fun roar(bear: Bear, npc: Npc) {
        npc.anim(BearSeqs.roar)
        npc.spotanim(BearSpots.enrage)
        placeTraps(bear, npc)
    }

    private fun placeTraps(bear: Bear, npc: Npc) {
        val spec = specs[bear.npc] ?: return
        val state = states.getOrPut(npc) { State() }
        val e = estimates(bear)
        val sw = spec.arena.southWest ?: return
        val ne = spec.arena.northEast ?: return
        state.traps.clear()
        var tries = 0
        while (state.traps.size < e.trapCount && tries++ < e.trapCount * 20) {
            val c = CoordGrid(random.of(sw.x, ne.x), random.of(sw.z, ne.z), sw.level)
            if (collision[c.x, c.z, c.level] and BLOCKING != 0 || underNpc(npc, c)) continue
            state.traps[c] = e.trapTicks
            worldRepo.spotanimMap(BearSpots.trap, c)
        }
        WildBears.lastTraps.clear()
        WildBears.lastTraps += state.traps.keys
        tickEvery(npc, state)
    }

    /** Starts his per-tick timer ([trapTick]) unless it runs. */
    private fun tickEvery(npc: Npc, state: State) {
        if (!state.trapsQueued) {
            state.trapsQueued = true
            // A repeating npc timer, not a queue re-added from its own handler: that re-ran inside one tick
            // while another queue was pending and could hang the server (CI 48169149068, Zulrah).
            npc.timer(BearTimers.traps, 1)
        }
    }

    /**
     * His walk in: once he is next to the player, or his way closes, his ranged reach again, so he is asked for an
     * attack (melee, or a shot while blocked) as before. Without it a closed way would leave him standing.
     */
    private fun walkTick(npc: Npc, state: State) {
        val target = state.walkingTo ?: return
        if (!target.isSlotAssigned || NpcAttackChoosers.meleeReach(npc, target) || !canStepToward(npc, target)) {
            state.walkingTo = null
            setReach(npc, RANGED_REACH)
        }
    }

    private fun trapTick(npc: Npc) {
        val state = states[npc] ?: return npc.clearTimer(BearTimers.traps)
        val bear = bearOf(npc)
        walkTick(npc, state)
        // Each check is one tick: count the traps' remaining ticks down and drop expired ones.
        for (c in state.traps.keys.toList()) state.traps[c] = state.traps.getValue(c) - 1
        state.traps.values.removeAll { it <= 0 }
        if (bear == null || npc.hitpoints <= 0 || (state.traps.isEmpty() && state.walkingTo == null)) {
            state.trapsQueued = false
            npc.clearTimer(BearTimers.traps)
            return
        }
        val e = estimates(bear)
        for (player in players) {
            if (player.coords !in state.traps) continue
            state.traps.remove(player.coords)
            player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(1, TRAP_MAX_HIT))
            player.freeze(e.bindTicks, source = npc)
            player.mes("You've been caught in a bear trap!") // Authored (not Wiki).
        }
    }

    private fun underNpc(npc: Npc, c: CoordGrid): Boolean {
        val size = npc.visType.size
        return c.x in npc.coords.x until npc.coords.x + size && c.z in npc.coords.z until npc.coords.z + size
    }

    private fun clear(npc: Npc) {
        states.remove(npc)
        NpcApRanges.clear(npc)
        pendingMelee.keys.removeAll { (it shr 32).toInt() == npc.slotId }
    }

    private companion object {
        val KEYS = setOf("callisto", "artio")
        /** Wiki infoboxes (max hit, attack speed) and Mod Ash's melee minimums (35 / 15). */
        val BEARS =
            listOf(
                Bear(key = "callisto", npc = "callisto", minHit = 35, rangedMax = 31, speed = 4),
                Bear(key = "artio", npc = "callisto_singles", minHit = 15, rangedMax = 17, speed = 5),
            )
        /** "At specific health intervals (66% and 33%)". */
        val ROARS = listOf(66, 33)
        const val LAST_ROAR = 33
        /** His reach when he can't walk in (api/combat npc_hybrid.tsv). */
        const val RANGED_REACH = 10
        /** Strategies: "The attack will attempt to knock the player back 3 tiles" ... 5 / +15 / 50. */
        const val KNOCKBACK_TILES = 3
        const val KNOCKBACK_BASE_DAMAGE = 5
        const val KNOCKBACK_WALL_DAMAGE = 15
        /** "a slow magic attack": its flight before it lands (estimate; the knockback is on landing). */
        const val ORB_FLIGHT_TICKS = 3
        /** "Getting caught in a trap will deal up to 15 damage". */
        const val TRAP_MAX_HIT = 15
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** Test seams. */
public object WildBears {
    /** true: every attack is the knockback orb; false: never; null: the estimate's 1 in N. */
    @Volatile public var forceOrb: Boolean? = null
    /** The tiles of the last traps placed. */
    public val lastTraps: MutableList<CoordGrid> = ArrayList()
}

internal object BearQueues : QueueReferences() {
    /** Custom queue (65524, skilling range): the knockback orb landing. */
    val orb = find("wild_bear_orb")
}

internal object BearTimers : TimerReferences() {
    /** Custom timer (65794, world range): the bears' per-tick check (traps, and a walk in to melee). */
    val traps = find("wild_bear_traps_tick")
}

internal object BearSeqs : SeqReferences() {
    val ranged = find("npc_callisto_attack_ranged01")
    val magic = find("npc_callisto_attack_magic01")
    val roar = find("npc_callisto_enraged01")
}

internal object BearSpots : SpotanimReferences() {
    val ranged_projectile = find("fx_callisto_ranged_projectile")
    val ranged_impact = find("fx_callisto_ranged_impact")
    val orb_impact = find("fx_callisto_enrage_small")
    val enrage = find("fx_callisto_enrage")
    val trap = find("fx_callisto_trap")
}
