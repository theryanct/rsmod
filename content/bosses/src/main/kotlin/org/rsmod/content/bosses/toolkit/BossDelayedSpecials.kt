package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.NPC_SOURCE_RANGE
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The specials that take more than one tick: announced, or landing later than they are thrown, so that the player can
 * step away. They come after a number of attacks (`after_attacks`), or someone starts them ([start]).
 *
 * As with [BossSpecAttacks], everyone who runs bosses has an own instance, which knows only the bosses registered with
 * it: the engine script one for the listed bosses, each quest's boss one ([QuestBossFight]).
 */
public class BossDelayedSpecials
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val players: PlayerList,
    private val mapClock: MapClock,
    private val aiInteractions: AiPlayerInteractions,
    private val worldRepo: WorldRepository,
    private val worldQueues: WorldQueueList,
) {
    private lateinit var attacks: BossSpecAttacks

    /** Before anything else: its owner's. */
    internal fun use(attacks: BossSpecAttacks) {
        this.attacks = attacks
    }

    /** [spec]'s `after_attacks` specials come with [countAttack]. */
    internal fun register(spec: BossSpec) {
        val afterAttacks = spec.specials.filter { "after_attacks" in it.trigger }
        if (afterAttacks.isNotEmpty()) for (n in spec.npc.fought) attackSpecials[n] = spec to afterAttacks
    }

    /** Runs the specials of every npc that has no [run] of its own. */
    internal fun runByDefault(script: ScriptContext) {
        script.onNpcQueueWithArgs<PendingSpecial>(SpecQueues.special) { stepSpecial(it.args) }
    }

    /** Runs the specials of one npc [type]. */
    internal fun run(script: ScriptContext, type: NpcType) {
        script.onNpcQueueWithArgs<PendingSpecial>(type, SpecQueues.special) { stepSpecial(it.args) }
        holdRetaliation(script, type)
    }

    /**
     * A boss mid-special retaliates once it ends, as when the special held him delayed: until then his retaliation
     * would re-engage (and move) him and reset his attack delay.
     */
    internal fun holdRetaliation(script: ScriptContext, type: NpcType) {
        script.onNpcQueue(type, queues.com_retaliate_player) {
            if (isRunning(npc)) npc.queue(queues.com_retaliate_player, 1) else npc.combatDefaultRetaliateOp(aiInteractions)
        }
    }

    internal fun start(npc: Npc, spec: BossSpec, special: SpecSpecial, target: Player?): Unit =
        start(npc, PendingSpecial(spec, special, target))

    /**
     * His far `every_ticks` specials ([BossAttackRules.isFarEvery]), on each tick of his timer: at the player he fights,
     * from any distance on his level, but not while that player is in a chat, a jump or a scene.
     */
    internal fun everyTicks(spec: BossSpec, npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (npc.hitpoints <= 0 || !target.isValidTarget() || target.coords.level != npc.coords.level) return
        if (target.isAccessProtected) return
        for (special in spec.specials) {
            if (!BossAttackRules.isFarEvery(special)) continue
            val every = (special.trigger[BossAttackRules.EVERY_TICKS] as? Number)?.toInt() ?: continue
            if (mapClock.cycle % every != 0) continue
            throwFree(npc, spec, special, target)
        }
    }

    /**
     * A far `every_ticks` aoe_target: thrown at [target]'s tile without holding him, its tiles marked by `tile_spotanim`
     * from the throw, landing after `land_ticks` on the world queue. Nothing lands once he is dead or gone, or [target]
     * has left his level; a quest's boss hurts only [target].
     */
    private fun throwFree(npc: Npc, spec: BossSpec, special: SpecSpecial, target: Player) {
        val p = special.params
        val count = (p["count"] as? Number)?.toInt() ?: 3
        val spread = (p["spread"] as? Number)?.toInt() ?: 2
        val landTicks = (p["land_ticks"] as? Number)?.toInt() ?: AOE_LAND_TICKS
        val from = target.coords
        val landings = ArrayList<CoordGrid>()
        if (p[AoeTarget.DISTINCT] == true) {
            landings += AoeTarget.distinctLandings(from, count, spread, onFrom = true, exclude = emptySet()) { random.of(it) }
        } else {
            landings += from
            repeat(count - 1) { landings += from.translate(random.of(-spread, spread), random.of(-spread, spread)) }
        }
        val run = PendingSpecial(spec, special, target).also { it.landings = landings; it.onWorld = true }
        attacks.happens(spec, special, npc)
        BossSpecEngine.recordThrow(landings.toList())
        animNamed(npc, p["anim"])
        (p["tile_spotanim"] as? String)?.let { name -> for (c in landings) worldRepo.spotanimMap(attacks.spot(name), c) }
        later(landTicks) {
            if (npc.hitpoints <= 0 || !npc.isSlotAssigned || target.coords.level != npc.coords.level) return@later
            BossSpecEngine.aoeLandings++
            strike(npc, landings, run)
        }
    }

    /** Mid-special (underground), or just surfaced. */
    internal fun isBusy(npc: Npc): Boolean = isRunning(npc) || mapClock.cycle < (relocateCooldown[npc] ?: 0)

    /**
     * The special each npc is running ([PendingSpecial] steps once a tick). A run that has not
     * stepped for over a tick is over: its npc died or respawned (respawn clears the queue).
     */
    private val running = java.util.IdentityHashMap<Npc, PendingSpecial>()

    /** When each npc may next burrow/teleport (map clock). */
    private val relocateCooldown = java.util.IdentityHashMap<Npc, Int>()

    private fun isRunning(npc: Npc): Boolean =
        running[npc]?.let { mapClock.cycle - it.lastStep <= 1 } == true

    /* after_attacks: every N basic attacks (N rolled in [lo, hi]) a special, alternating. */

    private val attackSpecials = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()
    private val attackState = HashMap<Npc, AttackState>()

    private class AttackState(var count: Int, var due: Int, var last: SpecSpecial?)

    /**
     * A special in progress. It steps once a tick from its queue (re-queued each tick) instead of
     * waiting with `delay()`: a delayed npc runs none of its queues, so every hit on the boss (the
     * player's included) waited for the special to end (#1208).
     */
    internal class PendingSpecial(val spec: BossSpec, val special: SpecSpecial, val target: Player?) {
        var step = Step.Begin
        var resolved: SpecSpecial = special
        var repeats = 1
        var done = 0
        /** Map clock the current wait ends on (telegraph, landing, out anim). */
        var waitUntil = 0
        var lastStep = 0
        /** Whether a wait held him (no mode, no attacks): he re-engages his target at the end. */
        var held = false
        /** A scene: what comes after it, and when he swings ([scene]). */
        var then: () -> Unit = {}
        var swings: Map<Int, List<BossAttackRules.Hit>> = emptyMap()

        /** A quest's boss: the direction he warned in. Null: he aims when he moves. */
        var aim: Pair<Int, Int>? = null
        var landings: List<CoordGrid> = emptyList()
        /** `aoe_target` with `split` or `lands_after_death` ([AoeTarget]): the world queue lands it, not his own. */
        var onWorld = false
        var spots: List<CoordGrid> = emptyList()

        val relocates: Boolean
            get() = special.effect == "burrow" || special.effect == "teleport"
    }

    internal enum class Step {
        Begin,
        Telegraph,
        Effect,
        Land,
        Next,
        Surface,
        Done,
    }

    private fun start(npc: Npc, p: PendingSpecial) {
        p.lastStep = mapClock.cycle
        running[npc] = p
        npc.queue(SpecQueues.special, 1, p)
    }

    /**
     * [special]'s effects happen now, but each of its hits at its own time, if [target] is still near. For its `scene_ticks`
     * he then only stands there, with his anim for each hit, and after them comes [then]; if he is still there, he goes for
     * [target]. Without ticks all of it is now, and he does what he did before.
     */
    internal fun scene(npc: Npc, spec: BossSpec, special: SpecSpecial, target: Player, then: () -> Unit) {
        attacks.runScene(spec, special, npc, target)
        val ticks = (special.trigger.getValue(BossAttackRules.SCENE_TICKS) as Number).toInt()
        if (ticks == 0) return then()
        val now = mapClock.cycle
        val run = PendingSpecial(spec, special, target)
        run.step = Step.Done
        run.waitUntil = now + ticks
        run.held = true
        run.then = then
        // He swings the tick before each hit lands.
        run.swings =
            special.effects.filter { it.effect == "hits" }.flatMap { BossAttackRules.hits(BossAttackRules.sceneAttack(special), it.params) }
                .groupBy { now + (it.delay ?: 1) - 1 }
        npc.noneMode()
        swing(npc, run, now)
        start(npc, run)
    }

    private fun swing(npc: Npc, run: PendingSpecial, now: Int) {
        val hits = run.swings[now] ?: return
        val target = run.target ?: return
        if (npc.hitpoints <= 0 || !isNear(npc, target)) return
        animNamed(npc, run.special.telegraphAnim)
        for (hit in hits) attacks.sceneHit(npc, target, hit)
    }

    internal fun isNear(npc: Npc, player: Player): Boolean =
        player.isValidTarget() && player.coords.level == npc.coords.level && npc.coords.chebyshevDistance(player.coords) <= NEAR

    /** An attack of the boss's: the special is due after enough of them. */
    internal fun countAttack(npc: Npc, target: Player) {
        val (spec, specials) = attackSpecials[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc)) return
        val state =
            attackState.getOrPut(npc) {
                // A quest's boss is a new npc every time.
                if (spec.questBoss) attackState.keys.removeIf { !it.isSlotAssigned }
                AttackState(0, (specials[0].trigger["first_after"] as? Number)?.toInt() ?: roll(specials[0]), null)
            }
        if (++state.count < state.due && !BossSpecEngine.alwaysTrigger) return
        val first = specials.firstOrNull { it.trigger["cycle"] != "alternate" } ?: specials[0]
        val next =
            when {
                specials.size == 1 -> specials[0]
                state.last == null -> if (BossSpecEngine.forceSpecial != null) {
                    specials.first { it.name == BossSpecEngine.forceSpecial }
                } else specials[random.of(specials.size)]
                else -> specials[(specials.indexOf(state.last) + 1) % specials.size]
            }
        state.count = 0
        state.due = roll(first)
        state.last = next
        start(npc, PendingSpecial(spec, next, target))
    }

    private fun roll(special: SpecSpecial): Int {
        val range = special.trigger["after_attacks"] as List<*>
        return random.of((range[0] as Number).toInt(), (range[1] as Number).toInt())
    }

    /**
     * One tick of a special: runs its steps until one starts a wait (telegraph, landing, out anim),
     * then holds the boss and re-queues. Held, he stands and does not attack, as when the wait was a
     * `delay()`: no mode (set again each tick, after hunt), and his retaliation waits ([holdRetaliation]).
     */
    private fun StandardNpcAccess.stepSpecial(p: PendingSpecial) {
        val now = this@BossDelayedSpecials.mapClock.cycle
        // It missed a tick (he was delayed): over, as [isRunning] already says. Vet'ion's first form
        // can die during his lightning; it must not land as his second form rises.
        if (now - p.lastStep > 1) return abandon(p, now)
        p.lastStep = now
        while (now >= p.waitUntil) {
            p.step =
                when (p.step) {
                    Step.Begin -> begin(p)
                    Step.Telegraph -> telegraph(p, now)
                    Step.Effect -> effect(p, now)
                    Step.Land -> land(p)
                    Step.Next -> if (++p.done < p.repeats) Step.Telegraph else Step.Done
                    Step.Surface -> surface(p)
                    Step.Done -> return finish(p, now)
                }
        }
        p.held = true
        swing(npc, p, now)
        if (npc.mode != NpcMode.None) npc.noneMode()
        npc.queue(SpecQueues.special, 1, p)
    }

    private fun StandardNpcAccess.begin(p: PendingSpecial): Step {
        val special = p.special
        if (p.relocates) return relocateOut(p)
        if (npc.hitpoints <= 0) return Step.Done
        val target = p.target ?: return Step.Done
        // A charge that would run into a wall is not used: the other special instead (Wiki).
        p.resolved =
            if (special.effect == "charge" && chargePath(npc, facing(npc, target.coords), special) == null) {
                attackState[npc]?.let { st ->
                    attackSpecials[npc.type.internalName ?: ""]?.second?.firstOrNull { it !== special }
                        ?.also { st.last = it }
                } ?: return Step.Done
            } else special
        val resolved = p.resolved
        attacks.happens(p.spec, resolved, npc)
        p.repeats = (resolved.params["repeats"] as? List<*>)?.let {
            this@BossDelayedSpecials.random.of((it[0] as Number).toInt(), (it[1] as Number).toInt())
        } ?: 1
        return Step.Telegraph
    }

    private fun StandardNpcAccess.telegraph(p: PendingSpecial, now: Int): Step {
        val resolved = p.resolved
        // Who steps aside after the warning is missed. The listed bosses still turn along with the player.
        if (p.spec.questBoss) p.aim = p.target?.let { facing(npc, it.coords) }
        resolved.telegraphText?.let { say(it) }
        animNamed(npc, resolved.telegraphAnim)
        if (resolved.telegraphTicks > 0) p.waitUntil = now + resolved.telegraphTicks
        return Step.Effect
    }

    private fun StandardNpcAccess.effect(p: PendingSpecial, now: Int): Step {
        if (npc.hitpoints <= 0) return Step.Done
        val target = p.target ?: return Step.Done
        val resolved = p.resolved
        when (resolved.effect) {
            "charge" -> charge(npc, target, p)
            "aoe_tiles" -> aoeTiles(npc, target, p)
            "aoe_target" -> {
                throwAoe(p, target, now)
                return Step.Land
            }
            "unequip" -> attacks.unequip(target, resolved.params)
            "player_teleport" -> attacks.playerTeleport(npc, target, resolved.params)
        }
        return Step.Next
    }

    /** Drops a stale special: nothing more lands, and he is let go if it still holds him. */
    private fun StandardNpcAccess.abandon(p: PendingSpecial, now: Int) {
        if (running[npc] !== p) return // a newer special holds him
        if (p.relocates) npc.showAllOps()
        if (npc.mode == NpcMode.None) return finish(p, now)
        running.remove(npc)
    }

    /** Ends a special: the boss re-engages his target after a wait, or takes his default mode. */
    private fun StandardNpcAccess.finish(p: PendingSpecial, now: Int) {
        if (running[npc] === p) running.remove(npc)
        if (p.relocates) {
            val cooldown = (p.special.params["cooldown_ticks"] as? Number)?.toInt() ?: 0
            relocateCooldown[npc] = now + cooldown
            if (p.held) npc.resetMode()
            return
        }
        if (!p.held) return
        // Killed in the middle of a scene: his death goes on from here, not the scene.
        if (npc.hitpoints > 0) p.then()
        if (!npc.isSlotAssigned) return
        val target = p.target
        if (npc.hitpoints > 0 && target != null && players.any { it === target }) {
            npc.opPlayer2(target, aiInteractions)
        } else {
            npc.resetMode()
        }
    }

    /** The tiles a charge sweeps (the boss's footprint at each step), or null if a wall blocks it. */
    private fun chargePath(npc: Npc, aim: Pair<Int, Int>, special: SpecSpecial): List<CoordGrid>? {
        val tiles = (special.params["tiles"] as? Number)?.toInt() ?: 4
        val (dx, dz) = aim
        val size = npc.type.size
        val swept = ArrayList<CoordGrid>()
        for (step in 1..tiles) {
            val base = npc.coords.translate(dx * step, dz * step)
            for (x in 0 until size) for (z in 0 until size) {
                val c = base.translate(x, z)
                // Walls and scenery block it; other npcs (the field's cows) never do.
                if (collision[c.x, c.z, c.level] and BossSpecAttacks.BLOCKING != 0) return null
                swept += c
            }
        }
        return swept
    }

    private fun charge(npc: Npc, target: Player, p: PendingSpecial) {
        val special = p.resolved
        val aim = p.aim ?: facing(npc, target.coords)
        val path = chargePath(npc, aim, special) ?: return
        val tiles = (special.params["tiles"] as? Number)?.toInt() ?: 4
        val (dx, dz) = aim
        animNamed(npc, special.params["anim"])
        val hitTiles = path.toSet()
        npc.telejump(collision, npc.coords.translate(dx * tiles, dz * tiles))
        damagePlayersOn(npc, target, hitTiles, p)
    }

    /** `aoe_tiles` (Brutus's slam): 3 tiles in front if the target is square-on, an L if diagonal. */
    private fun aoeTiles(npc: Npc, target: Player, p: PendingSpecial) {
        animNamed(npc, p.resolved.params["anim"])
        val size = npc.type.size
        val sw = npc.coords
        val (dx, dz) = p.aim ?: facing(npc, target.coords)
        val tiles = HashSet<CoordGrid>()
        // The row (or column) of tiles just outside the footprint on each side the target is on.
        if (dx != 0) for (z in 0 until size) tiles += sw.translate(if (dx > 0) size else -1, z)
        if (dz != 0) for (x in 0 until size) tiles += sw.translate(x, if (dz > 0) size else -1)
        if (dx != 0 && dz != 0) tiles += sw.translate(if (dx > 0) size else -1, if (dz > 0) size else -1)
        // Both slams also hit the tiles under him.
        for (x in 0 until size) for (z in 0 until size) tiles += sw.translate(x, z)
        damagePlayersOn(npc, target, tiles, p)
    }

    /**
     * Projectiles thrown at the ground (Crazy archaeologist's Rain of knowledge, Chaos Fanatic's
     * explosion): one lands on the target's tile at the throw, the rest on random tiles within
     * `spread` of it; after `land_ticks` each damages players within `radius` (1 = 3x3). Players who
     * move off the marked tiles in time take nothing.
     */
    private fun StandardNpcAccess.throwAoe(run: PendingSpecial, target: Player, now: Int) {
        val p = run.resolved.params
        val count = (p["count"] as? Number)?.toInt() ?: 3
        val spread = (p["spread"] as? Number)?.toInt() ?: 2
        val landTicks = (p["land_ticks"] as? Number)?.toInt() ?: AOE_LAND_TICKS
        val rng = this@BossDelayedSpecials.random
        val from = target.coords
        val landings = ArrayList<CoordGrid>()
        if (p[AoeTarget.DISTINCT] == true) {
            landings += AoeTarget.distinctLandings(from, count, spread, onFrom = true, exclude = emptySet()) { rng.of(it) }
        } else {
            landings += from
            repeat(count - 1) { landings += from.translate(rng.of(-spread, spread), rng.of(-spread, spread)) }
        }
        run.landings = landings
        BossSpecEngine.recordThrow(landings.toList())
        animNamed(npc, p["anim"])
        (p["tile_spotanim"] as? String)?.let { name -> for (c in landings) worldRepo.spotanimMap(attacks.spot(name), c) }
        run.waitUntil = now + landTicks
        // split / lands_after_death: the world queue lands them, so they still land if he dies (his own queue
        // stops with him); he is still held until the first landing, as before.
        if (AoeTarget.split(p) != null || p[AoeTarget.LANDS_AFTER_DEATH] == true) {
            run.onWorld = true
            val boss = npc
            later(landTicks) { worldLand(boss, run, landings, first = true) }
        }
    }

    private fun StandardNpcAccess.land(run: PendingSpecial): Step {
        if (npc.hitpoints <= 0) return Step.Done
        // The world queue lands it (throwAoe): his hold ends here.
        if (run.onWorld) return Step.Next
        BossSpecEngine.aoeLandings++
        strike(npc, run.landings, run)
        return Step.Next
    }

    /** [action] [ticks] ticks from now, on the world queue: it runs whether or not he is alive. */
    private fun later(ticks: Int, action: () -> Unit) {
        worldQueues.add(maxOf(1, ticks)) { action() }
    }

    /**
     * A world-queue landing ([PendingSpecial.onWorld]): without `lands_after_death` nothing lands once he is dead.
     * The [first] landing throws `split`'s further things from its first tile (the player's), onto tiles none of
     * [landings] hit.
     */
    private fun worldLand(npc: Npc, run: PendingSpecial, landings: List<CoordGrid>, first: Boolean) {
        val p = run.resolved.params
        if (npc.hitpoints <= 0 && p[AoeTarget.LANDS_AFTER_DEATH] != true) return
        BossSpecEngine.aoeLandings++
        strike(npc, landings, run)
        if (!first) return
        val (more, ticks) = AoeTarget.split(p) ?: return
        val from = landings.firstOrNull() ?: return
        val spread = (p["spread"] as? Number)?.toInt() ?: 2
        val next = AoeTarget.distinctLandings(from, more, spread, onFrom = false, exclude = landings.toSet()) { random.of(it) }
        if (next.isEmpty()) return
        BossSpecEngine.aoeSplits++
        BossSpecEngine.recordThrow(next)
        (p["tile_spotanim"] as? String)?.let { name -> for (c in next) worldRepo.spotanimMap(attacks.spot(name), c) }
        later(ticks) { worldLand(npc, run, next, first = false) }
    }

    /**
     * Each landing hits: without `edge_damage` everyone within `radius` of any of them takes one `damage` hit (one area);
     * with it each landing hits on its own, `damage` on its tile and `edge_damage` around it, and the hits stack.
     */
    private fun strike(npc: Npc, landings: List<CoordGrid>, run: PendingSpecial) {
        val params = run.resolved.params
        val radius = (params["radius"] as? Number)?.toInt() ?: 1
        val edge = AoeTarget.range(params[AoeTarget.EDGE_DAMAGE])
        if (edge == null) {
            val tiles = HashSet<CoordGrid>()
            for (c in landings) for (dx in -radius..radius) for (dz in -radius..radius) tiles += c.translate(dx, dz)
            damagePlayersOn(npc, run.target, tiles, run)
            return
        }
        val damage = AoeTarget.range(params["damage"]) ?: return
        for (player in players) {
            if (run.spec.questBoss && player !== run.target) continue
            if (BossArenas.passesOver(run.spec.key, player)) continue
            for (hit in AoeTarget.edgeHits(player.coords, landings, radius, damage, edge)) {
                player.queueHit(npc, 0, HitType.Typeless, random.of(hit.first, hit.last))
            }
        }
    }

    /**
     * Everyone on [tiles]; a quest's boss hurts only the player whose boss he is ([target]), and none hurts a player his
     * arena passes over ([BossArenas.passesOver]).
     */
    private fun damagePlayersOn(npc: Npc, target: Player?, tiles: Set<CoordGrid>, p: PendingSpecial) {
        for (player in players) {
            if (player.coords !in tiles) continue
            if (p.spec.questBoss && player !== target) continue
            if (BossArenas.passesOver(p.spec.key, player)) continue
            val damage = BossAttackRules.damage(p.resolved.params, player.statBase(stats.hitpoints)) ?: return
            player.queueHit(npc, 0, HitType.Typeless, random.of(damage.first, damage.last))
        }
    }

    /** The direction from the boss's footprint to [to], each axis -1/0/1. */
    private fun facing(npc: Npc, to: CoordGrid): Pair<Int, Int> {
        val size = npc.type.size
        val sw = npc.coords
        val dx = if (to.x < sw.x) -1 else if (to.x >= sw.x + size) 1 else 0
        val dz = if (to.z < sw.z) -1 else if (to.z >= sw.z + size) 1 else 0
        return dx to dz
    }

    /**
     * `burrow`/`teleport`: out anim (+ `out_spot`), optional light dousing, drop targets; she stays
     * put, untargetable, for the out anim's length; then she moves, plays the in anim (+ `in_spot`)
     * and can't burrow again for `cooldown_ticks` (Ryan 12-06: the mole re-dug at once, over and
     * over, and the out anim never showed because the in anim replaced it on the same tick).
     */
    private fun StandardNpcAccess.relocateOut(run: PendingSpecial): Step {
        if (npc.hitpoints <= 0) return Step.Done
        val attacker = run.target
        val p = run.special.params
        val out = (p["out_anim"] as? String)?.let { attacks.seqsByName[it] }
        out?.let {
            anim(it)
            BossSpecEngine.relocationAnims += BossSpecEngine.RelocationAnim(it.internalName, npc.coords)
        }
        (p["out_spot"] as? String)?.let { attacks.spotsByName[it] }?.let { spotanim(it) }
        if (p["douse_lights"] == true) {
            for (player in players) {
                if (player.coords.level != npc.coords.level) continue
                if (npc.coords.chebyshevDistance(player.coords) > npc.type.size) continue
                if (BossLights.douse(player)) {
                    player.mes(p["douse_message"] as? String ?: "Your light source has been extinguished!")
                }
            }
        }
        if (p["clear_target"] != false) attacker?.clearInteraction()
        val minDistance = (p["min_distance"] as? Number)?.toInt() ?: 0
        val spots =
            (p["spots"] as List<*>)
                .map { s -> (s as List<*>).map { (it as Number).toInt() } }
                .map { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }
                .filter { it.chebyshevDistance(npc.coords) > minDistance }
        if (spots.isEmpty()) return Step.Done
        run.spots = spots
        npc.noneMode()
        npc.hideAllOps()
        run.waitUntil = this@BossDelayedSpecials.mapClock.cycle + (out?.tickDuration ?: 0).coerceAtLeast(1)
        npc.untargetableUntil = run.waitUntil
        return Step.Surface
    }

    /** She surfaces at one of her spots (in anim + `in_spot`); dead, her death handles her ops. */
    private fun StandardNpcAccess.surface(run: PendingSpecial): Step {
        if (npc.hitpoints <= 0) return Step.Done
        npc.showAllOps()
        val p = run.special.params
        npc.telejump(collision, run.spots[random.of(run.spots.size)])
        animNamed(npc, p["in_anim"])
        (p["in_anim"] as? String)?.let { attacks.seqsByName[it] }?.let {
            BossSpecEngine.relocationAnims += BossSpecEngine.RelocationAnim(it.internalName, npc.coords)
        }
        (p["in_spot"] as? String)?.let { attacks.spotsByName[it] }?.let { spotanim(it) }
        return Step.Done
    }

    private fun animNamed(npc: Npc, name: Any?): Unit = attacks.animNamed(npc, name)

    private companion object {
        /** Authored (Wiki: "slow-moving"): ticks from the throw to the landing. */
        const val AOE_LAND_TICKS = 4

        /** Ours: as far as a freeze by an npc holds. */
        const val NEAR = NPC_SOURCE_RANGE
    }
}
