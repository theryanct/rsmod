package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.FREEZE_IMMUNITY_TICKS
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Runs every boss spec's `[[specials]]` (SCHEMA.md). One engine for all bosses: a spec names an
 * effect from the vocabulary and its params; unique mechanics are named Kotlin hooks, never forks.
 *
 * Built so far: `burrow`, `teleport`, `heal` (triggered `on_hit_chance` within `hp_between`). A spec
 * using an effect or trigger that is not built yet fails boot, so nothing silently does nothing.
 */
public class BossSpecEngineScript
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val players: PlayerList,
    private val seqTypes: SeqTypeList,
    private val npcList: NpcList,
    private val statTypes: StatTypeList,
    // TypeListMap, not SpotanimTypeList: the test injector binds only the map (BossDropMultiplierTest).
    private val types: TypeListMap,
    private val mapClock: MapClock,
    private val unequipOp: WornUnequipOp,
    private val npcTypes: NpcTypeList,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val seqsByName by lazy { seqTypes.values.associateBy { it.internalName } }
    private val spotsByName by lazy { types.spotanims.types.values.associateBy { it.internalName } }

    /**
     * The special each npc is running ([PendingSpecial] steps once a tick). A run that has not
     * stepped for over a tick is over: its npc died or respawned (respawn clears the queue).
     */
    private val running = java.util.IdentityHashMap<Npc, PendingSpecial>()

    /** When each npc may next burrow/teleport (map clock). */
    private val relocateCooldown = java.util.IdentityHashMap<Npc, Int>()

    private fun isRunning(npc: Npc): Boolean =
        running[npc]?.let { mapClock.cycle - it.lastStep <= 1 } == true

    override fun ScriptContext.startup() {
        for (spec in BossSpecLoader.loadAll()) {
            for (special in spec.specials) {
                if (special.effect !in BUILT_EFFECTS) {
                    throw BossSpecException("boss spec ${spec.key}: effect '${special.effect}' is not built yet")
                }
                val unbuilt = special.trigger.keys - BUILT_TRIGGERS
                if (unbuilt.isNotEmpty()) {
                    throw BossSpecException("boss spec ${spec.key}: trigger $unbuilt is not built yet")
                }
            }
            val onAttack = spec.specials.filter { "on_attack_percent" in it.trigger && it.effect != "pierce" }
            if (onAttack.isNotEmpty()) attackEffects[spec.npc.main] = spec to onAttack
            val hitTime = spec.specials.filter { it.effect == "pierce" || it.effect == "damage_per_missing_hp" }
            if (hitTime.isNotEmpty()) hitModifiers[spec.npc.main] = spec to hitTime
            val afterAttacks = spec.specials.filter { "after_attacks" in it.trigger }
            if (afterAttacks.isNotEmpty()) attackSpecials[spec.npc.main] = spec to afterAttacks
            if (SPEC_ATTACKS_HOOK in spec.hooks) registerAttacks(spec)
            val onHit = spec.specials.filter { "on_hit_chance" in it.trigger }
            if (onHit.isEmpty()) continue
            BossHitHooks.register(spec.npc.main, "spec:${spec.key}") {
                if (!hit.isFromPlayer || hit.type == HitType.Typeless || npc.hitpoints <= 0 || !BossArenas.isBoss(npc)) {
                    return@register
                }
                // One roll per landed hit, none mid-special (underground) or just surfaced.
                if (isRunning(npc) || mapClock.cycle < (relocateCooldown[npc] ?: 0)) return@register
                val attacker = hit.resolvePlayerSource(players)
                val special = onHit.firstOrNull { rolls(npc, it) } ?: return@register
                fire(spec, special, npc, attacker)
            }
        }
        onEvent<NpcAttackHitEvent> {
            // A plain attack counts down a `cooldown_attacks` window (Chaos Fanatic: 12 reds).
            specialCooldown.computeIfPresent(npc) { _, left -> if (left > 1) left - 1 else null }
            countAttack(npc, target)
            attackEffect(npc, target, damage, accurate)
        }
        if (hitModifiers.isNotEmpty()) PlayerHitModifiers.register { target -> modifyHit(this, target) }
        onNpcQueueWithArgs<PendingSpecial>(SpecQueues.special) { stepSpecial(it.args) }
        // A boss mid-special retaliates once it ends, as when the special held him delayed: until
        // then his retaliation would re-engage (and move) him and reset his attack delay.
        val held = HashSet<String>()
        for (spec in BossSpecLoader.loadAll()) {
            if (spec.specials.none { it.telegraphTicks > 0 || it.effect in WAITING_EFFECTS }) continue
            held += spec.npc.main
            held += spec.npc.variants
            spec.attacks.mapNotNullTo(held) { it.whenForm }
        }
        for (type in npcTypes.values) {
            if ((type.internalName ?: continue) !in held) continue
            onNpcQueue(type, queues.com_retaliate_player) {
                if (isRunning(npc)) npc.queue(queues.com_retaliate_player, 1) else npc.combatDefaultRetaliateOp(aiInteractions)
            }
        }
    }

    /* on_attack_percent: effects on the player each boss attack may apply (Barrows set effects). */

    private val attackEffects = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()

    /** Plain attacks left before a spec_attacks special may be picked again (`cooldown_attacks`). */
    private val specialCooldown = java.util.IdentityHashMap<Npc, Int>()
    private val hitModifiers = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()

    private fun attackEffect(npc: Npc, target: Player, damage: Int, accurate: Boolean) {
        val (spec, specials) = attackEffects[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc) || npc.hitpoints <= 0) return
        for (special in specials) {
            if (special.trigger["needs_damage"] == true && damage <= 0) continue
            // Wiki "per successful hit": the accuracy roll passed (prayer-blocked and 0 rolls count).
            if (special.trigger["needs_hit"] == true && !accurate) continue
            val percent = (special.trigger["on_attack_percent"] as Number).toInt()
            if (!BossSpecEngine.alwaysTrigger && random.of(1, 100) > percent) continue
            BossSpecEngine.fired += "${spec.key}:${special.name}"
            CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
            val p = special.params
            when (special.effect) {
                "stat_drain" -> {
                    val stat = statsByName[p["stat"]] ?: continue
                    val amount = (p["amount"] as? Number)?.toInt() ?: 0
                    val percentOf = (p["percent"] as? Number)?.toInt() ?: 0
                    target.statSub(stat, constant = amount, percent = percentOf)
                    (p["message"] as? String)?.let { target.mes(it) }
                }
                "energy_drain" -> {
                    val pct = (p["percent"] as? Number)?.toInt() ?: 0
                    target.runEnergy = (target.runEnergy - target.runEnergy * pct / 100).coerceAtLeast(0)
                    (p["message"] as? String)?.let { target.mes(it) }
                }
                "heal_by_damage" -> {
                    if (damage > 0) npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + damage)
                }
                // Freeze/bind (api/player PlayerFreeze): params ticks, optional immunity_ticks,
                // message (sent only when the freeze lands, not during immunity).
                "freeze" -> {
                    val ticks = (p["ticks"] as? Number)?.toInt() ?: continue
                    val immunity = (p["immunity_ticks"] as? Number)?.toInt() ?: FREEZE_IMMUNITY_TICKS
                    if (target.freeze(ticks, source = npc, immunityTicks = immunity)) {
                        (p["message"] as? String)?.let { target.mes(it) }
                    }
                }
                "player_teleport" -> playerTeleport(npc, target, special)
                "unequip" -> unequip(target, special)
            }
        }
    }

    /**
     * Chaos Elemental's Confusion: the player lands on a free tile `min`-`max` tiles away, farther
     * from the boss than before (Wiki: "somewhere nearby, away from it").
     */
    private fun playerTeleport(npc: Npc, target: Player, special: SpecSpecial) {
        val p = special.params
        val min = (p["min"] as? Number)?.toInt() ?: 2
        val max = (p["max"] as? Number)?.toInt() ?: 5
        val dest = awayTile(npc, target.coords, min, max) ?: return
        PathingEntityCommon.telejump(target, collision, dest)
        (p["message"] as? String)?.let { target.mes(it) }
    }

    /**
     * Chaos Elemental's Madness / Chaos Fanatic's disarm: up to `max` worn items go to free inventory
     * slots; a full inventory blocks it (Wiki strategies: inventory-blocking food).
     */
    private fun unequip(target: Player, special: SpecSpecial) {
        val p = special.params
        val max = (p["max"] as? Number)?.toInt() ?: 4
        // Optional `slots`: Wearpos names (e.g. ["RightHand"]) the effect may take from.
        val only = (p["slots"] as? List<*>)?.mapNotNull { n -> Wearpos.entries.firstOrNull { it.name.equals(n as? String, ignoreCase = true) }?.slot }
        val slots = (0 until target.worn.size).filter { target.worn[it] != null && (only == null || it in only) }.toMutableList()
        // Fisher-Yates on the game random (tests can pin it).
        for (i in slots.size - 1 downTo 1) {
            val j = random.of(0, i)
            slots[i] = slots[j].also { slots[j] = slots[i] }
        }
        var moved = 0
        for (slot in slots) {
            if (moved >= max || target.inv.freeSpace() == 0) break
            if (unequipOp.unequip(target, slot, target.worn, target.inv) is WornUnequipResult.Success) moved++
        }
        if (moved > 0) (p["message"] as? String)?.let { target.mes(it) }
    }

    /** A free tile [min]-[max] tiles from [from] that is farther from [npc] than [from] (20 tries). */
    private fun awayTile(npc: Npc, from: CoordGrid, min: Int, max: Int): CoordGrid? {
        val centre = npc.coords.translate(npc.type.size / 2, npc.type.size / 2)
        val now = from.chebyshevDistance(centre)
        repeat(AWAY_TRIES) {
            val dx = random.of(-max, max)
            val dz = random.of(-max, max)
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) < min) return@repeat
            val c = from.translate(dx, dz)
            if (c.chebyshevDistance(centre) <= now) return@repeat
            if (!collision.isZoneValid(c) || collision[c.x, c.z, c.level] and BLOCKING != 0) return@repeat
            return c
        }
        return null
    }

    /** Hit-time specials (on the queued hit, before it lands): pierce and damage_per_missing_hp. */
    private fun modifyHit(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc) return
        val npc = npcList[hit.sourceSlot ?: return] ?: return
        val (spec, specials) = hitModifiers[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc)) return
        for (special in specials) {
            val p = special.params
            when (special.effect) {
                "pierce" -> {
                    val percent = (special.trigger["on_attack_percent"] as? Number)?.toInt() ?: 0
                    if (!BossSpecEngine.alwaysTrigger && random.of(1, 100) > percent) continue
                    BossSpecEngine.fired += "${spec.key}:${special.name}"
                    CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
                    val max = (p["max_hit"] as? Number)?.toInt() ?: spec.attacks.firstOrNull()?.maxHit ?: 0
                    val protectedMax = (p["max_hit_protected"] as? Number)?.toInt() ?: max
                    val prayed = target.vars[varbits.protect_from_melee] == 1
                    hit.damage = random.of(0, if (prayed) protectedMax else max)
                }
                "damage_per_missing_hp" -> {
                    val per = (p["percent_per_hp"] as? Number)?.toInt() ?: 1
                    val missing = (npc.baseHitpointsLvl - npc.hitpoints).coerceAtLeast(0)
                    if (missing > 0 && hit.damage > 0) {
                        hit.damage = hit.damage * (100 + missing * per) / 100
                    }
                }
            }
        }
    }

    private val statsByName by lazy { statTypes.values.associateBy { it.internalName } }

    /* after_attacks: every N basic attacks (N rolled in [lo, hi]) a special, alternating. */

    private val attackSpecials = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()
    private val attackState = HashMap<Npc, AttackState>()

    private class AttackState(var count: Int, var due: Int, var last: SpecSpecial?)

    /**
     * A special in progress. It steps once a tick from its queue (re-queued each tick) instead of
     * waiting with `delay()`: a delayed npc runs none of its queues, so every hit on the boss (the
     * player's included) waited for the special to end (#1208).
     */
    private class PendingSpecial(val spec: BossSpec, val special: SpecSpecial, val target: Player?) {
        var step = Step.Begin
        var resolved: SpecSpecial = special
        var repeats = 1
        var done = 0
        /** Map clock the current wait ends on (telegraph, landing, out anim). */
        var waitUntil = 0
        var lastStep = 0
        /** Whether a wait held him (no mode, no attacks): he re-engages his target at the end. */
        var held = false
        var landings: List<CoordGrid> = emptyList()
        var spots: List<CoordGrid> = emptyList()

        val relocates: Boolean
            get() = special.effect == "burrow" || special.effect == "teleport"
    }

    private enum class Step {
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

    private fun countAttack(npc: Npc, target: Player) {
        val (spec, specials) = attackSpecials[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc)) return
        val state = attackState.getOrPut(npc) { AttackState(0, roll(specials[0]), null) }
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
     * `delay()`: no mode (set again each tick, after hunt), and his retaliation waits (startup).
     */
    private fun StandardNpcAccess.stepSpecial(p: PendingSpecial) {
        val now = this@BossSpecEngineScript.mapClock.cycle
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
            if (special.effect == "charge" && chargePath(npc, target, special) == null) {
                attackState[npc]?.let { st ->
                    attackSpecials[npc.type.internalName ?: ""]?.second?.firstOrNull { it !== special }
                        ?.also { st.last = it }
                } ?: return Step.Done
            } else special
        val resolved = p.resolved
        BossSpecEngine.fired += "${p.spec.key}:${resolved.name}"
        CombatHooks.notify { this.special(npc, "${p.spec.key}:${resolved.name}", resolved.trigger) }
        p.repeats = (resolved.params["repeats"] as? List<*>)?.let {
            this@BossSpecEngineScript.random.of((it[0] as Number).toInt(), (it[1] as Number).toInt())
        } ?: 1
        return Step.Telegraph
    }

    private fun StandardNpcAccess.telegraph(p: PendingSpecial, now: Int): Step {
        val resolved = p.resolved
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
            "charge" -> charge(npc, target, resolved)
            "aoe_tiles" -> aoeTiles(npc, target, resolved)
            "aoe_target" -> {
                throwAoe(p, target, now)
                return Step.Land
            }
            "unequip" -> unequip(target, resolved)
            "player_teleport" -> playerTeleport(npc, target, resolved)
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
        val target = p.target
        if (npc.hitpoints > 0 && target != null && players.any { it === target }) {
            npc.opPlayer2(target, aiInteractions)
        } else {
            npc.resetMode()
        }
    }

    /** The tiles a charge sweeps (the boss's footprint at each step), or null if a wall blocks it. */
    private fun chargePath(npc: Npc, target: Player, special: SpecSpecial): List<CoordGrid>? {
        val tiles = (special.params["tiles"] as? Number)?.toInt() ?: 4
        val (dx, dz) = facing(npc, target.coords)
        val size = npc.type.size
        val swept = ArrayList<CoordGrid>()
        for (step in 1..tiles) {
            val base = npc.coords.translate(dx * step, dz * step)
            for (x in 0 until size) for (z in 0 until size) {
                val c = base.translate(x, z)
                // Walls and scenery block it; other npcs (the field's cows) never do.
                if (collision[c.x, c.z, c.level] and BLOCKING != 0) return null
                swept += c
            }
        }
        return swept
    }

    private fun charge(npc: Npc, target: Player, special: SpecSpecial) {
        val path = chargePath(npc, target, special) ?: return
        val tiles = (special.params["tiles"] as? Number)?.toInt() ?: 4
        val (dx, dz) = facing(npc, target.coords)
        animNamed(npc, special.params["anim"])
        val hitTiles = path.toSet()
        npc.telejump(collision, npc.coords.translate(dx * tiles, dz * tiles))
        damagePlayersOn(npc, hitTiles, special)
    }

    /** `aoe_tiles` (Brutus's slam): 3 tiles in front if the target is square-on, an L if diagonal. */
    private fun aoeTiles(npc: Npc, target: Player, special: SpecSpecial) {
        animNamed(npc, special.params["anim"])
        val size = npc.type.size
        val sw = npc.coords
        val (dx, dz) = facing(npc, target.coords)
        val tiles = HashSet<CoordGrid>()
        // The row (or column) of tiles just outside the footprint on each side the target is on.
        if (dx != 0) for (z in 0 until size) tiles += sw.translate(if (dx > 0) size else -1, z)
        if (dz != 0) for (x in 0 until size) tiles += sw.translate(x, if (dz > 0) size else -1)
        if (dx != 0 && dz != 0) tiles += sw.translate(if (dx > 0) size else -1, if (dz > 0) size else -1)
        // Both slams also hit the tiles under him.
        for (x in 0 until size) for (z in 0 until size) tiles += sw.translate(x, z)
        damagePlayersOn(npc, tiles, special)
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
        val rng = this@BossSpecEngineScript.random
        val from = target.coords
        val landings = ArrayList<CoordGrid>()
        landings += from
        repeat(count - 1) { landings += from.translate(rng.of(-spread, spread), rng.of(-spread, spread)) }
        run.landings = landings
        animNamed(npc, p["anim"])
        run.waitUntil = now + landTicks
    }

    private fun StandardNpcAccess.land(run: PendingSpecial): Step {
        if (npc.hitpoints <= 0) return Step.Done
        BossSpecEngine.aoeLandings++
        val radius = (run.resolved.params["radius"] as? Number)?.toInt() ?: 1
        val tiles = HashSet<CoordGrid>()
        for (c in run.landings) for (dx in -radius..radius) for (dz in -radius..radius) tiles += c.translate(dx, dz)
        damagePlayersOn(npc, tiles, run.resolved)
        return Step.Next
    }

    private fun damagePlayersOn(npc: Npc, tiles: Set<CoordGrid>, special: SpecSpecial) {
        val range = special.params["damage"] as? List<*> ?: return
        val lo = (range[0] as Number).toInt()
        val hi = (range[1] as Number).toInt()
        for (player in players) {
            if (player.coords !in tiles) continue
            player.queueHit(npc, 0, HitType.Typeless, random.of(lo, hi))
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

    private fun rolls(npc: Npc, special: SpecSpecial): Boolean {
        val range = special.trigger["hp_between"] as? List<*>
        if (range != null) {
            val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
            val lo = (range[0] as Number).toInt()
            val hi = (range[1] as Number).toInt()
            if (percent !in lo..hi) return false
        }
        val chance = (special.trigger["on_hit_chance"] as Number).toInt()
        return BossSpecEngine.alwaysTrigger || random.of(chance) == 0
    }

    private fun fire(spec: BossSpec, special: SpecSpecial, npc: Npc, attacker: Player?) {
        BossSpecEngine.fired += "${spec.key}:${special.name}"
        CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
        when (special.effect) {
            "burrow",
            "teleport" -> start(npc, PendingSpecial(spec, special, attacker))
            "heal" -> heal(special, npc)
        }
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
        val out = (p["out_anim"] as? String)?.let { seqsByName[it] }
        out?.let {
            anim(it)
            BossSpecEngine.relocationAnims += BossSpecEngine.RelocationAnim(it.internalName, npc.coords)
        }
        (p["out_spot"] as? String)?.let { spotsByName[it] }?.let { spotanim(it) }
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
        run.waitUntil = this@BossSpecEngineScript.mapClock.cycle + (out?.tickDuration ?: 0).coerceAtLeast(1)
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
        (p["in_anim"] as? String)?.let { seqsByName[it] }?.let {
            BossSpecEngine.relocationAnims += BossSpecEngine.RelocationAnim(it.internalName, npc.coords)
        }
        (p["in_spot"] as? String)?.let { spotsByName[it] }?.let { spotanim(it) }
        return Step.Done
    }

    private fun heal(special: SpecSpecial, npc: Npc) {
        val p = special.params
        val max = npc.baseHitpointsLvl
        val amount =
            (p["amount"] as? Number)?.toInt() ?: ((p["percent"] as? Number)?.toInt() ?: 0) * max / 100
        npc.hitpoints = (npc.hitpoints + amount).coerceAtMost(max)
    }

    /**
     * `hooks = ["spec_attacks"]`: the boss fights with its spec `[[attacks]]` (weighted pick per
     * attack; a melee style, or any range-1 attack, only when the player stands in melee reach,
     * which uses the npc's own melee). `when` limits an attack to one form (the shown npc);
     * `special` runs that `[[specials]]` entry as the attack (Vet'ion's lightning). The npc also
     * needs its ranged reach in api/combat npc_hybrid.tsv.
     */
    private fun registerAttacks(spec: BossSpec) {
        val choices =
            spec.attacks.map { a ->
                val seq = a.anim?.let { seqsByName[it] }
                val special =
                    a.special?.let { name ->
                        spec.specials.firstOrNull { it.name == name }
                            ?: throw BossSpecException("boss spec ${spec.key}: attack ${a.name} names unknown special '$name'")
                    }
                val choice: NpcAttackChoice =
                    when {
                        special != null ->
                            NpcAttackChoice.Special(a.speed) { npc, target ->
                                if (a.cooldownAttacks > 0) specialCooldown[npc] = a.cooldownAttacks
                                start(npc, PendingSpecial(spec, special, target))
                            }
                        a.style == "ranged" -> NpcAttackChoice.Ranged(a.maxHit, a.speed, anim = seq)
                        a.style == "magic" -> NpcAttackChoice.Magic(a.maxHit, a.speed, anim = seq)
                        a.style.startsWith("melee") -> NpcAttackChoice.Melee
                        else -> throw BossSpecException("boss spec ${spec.key}: attack style '${a.style}' has no spec_attacks mapping")
                    }
                Triple(a, choice, a.style.startsWith("melee") || a.range <= 1)
            }
        // `skip_if_inv_full` specials are never chosen into a full pack (Wiki Chaos Elemental
        // strategies: inventory-blocking food makes it "never use its Madness attack").
        val skipWhenFull =
            spec.attacks.filter { a -> spec.specials.firstOrNull { it.name == a.special }?.params?.get("skip_if_inv_full") == true }
                .map { it.name }.toSet()
        NpcAttackChoosers.register(spec.npc.main) { npc, target ->
            if (!BossArenas.isBoss(npc)) return@register null
            val reach = NpcAttackChoosers.meleeReach(npc, target)
            val form = npc.visType.internalName
            // While a `cooldown_attacks` window runs only plain attacks are picked (the chooser runs
            // every tick; the window counts real attacks, see NpcAttackHitEvent).
            val cooling = (specialCooldown[npc] ?: 0) > 0
            val usable =
                choices.filter {
                    (!it.third || reach) &&
                        (it.first.whenForm == null || it.first.whenForm == form) &&
                        !(cooling && it.first.special != null) &&
                        !(it.first.name in skipWhenFull && target.inv.freeSpace() == 0)
                }
            if (usable.isEmpty()) return@register null
            BossSpecEngine.forceSpecial?.let { forced -> usable.firstOrNull { it.first.special == forced }?.let { return@register it.second } }
            var roll = random.of(usable.sumOf { it.first.weight.coerceAtLeast(1) })
            usable.first { roll -= it.first.weight.coerceAtLeast(1); roll < 0 }.second
        }
    }

    private fun animNamed(npc: Npc, name: Any?) {
        val seq = (name as? String)?.let { seqsByName[it] } ?: return
        npc.anim(seq)
    }

    private companion object {
        /** Authored (Wiki: "slow-moving"): ticks from the throw to the landing. */
        const val AOE_LAND_TICKS = 4
        const val SPEC_ATTACKS_HOOK = "spec_attacks"
        /** Specials that wait (besides a telegraph): the boss is held until they end. */
        val WAITING_EFFECTS = setOf("aoe_target", "burrow", "teleport")
        val BUILT_EFFECTS =
            setOf(
                "burrow", "teleport", "heal", "charge", "aoe_tiles",
                "stat_drain", "energy_drain", "heal_by_damage", "damage_per_missing_hp", "pierce", "freeze",
                "player_teleport", "unequip", "aoe_target",
            )
        val BUILT_TRIGGERS =
            setOf("on_hit_chance", "hp_between", "after_attacks", "cycle", "on_attack_percent", "needs_damage", "needs_hit", "passive")
        const val AWAY_TRIES = 20
        val BLOCKING =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.WALL_NORTH or
                CollisionFlag.WALL_EAST or CollisionFlag.WALL_SOUTH or CollisionFlag.WALL_WEST
    }
}

/** Test seams for the generated spec tests. */
public object BossSpecEngine {
    /** Every special fired, as "boss:special" (tests assert each fires). */
    public val fired: MutableList<String> = ArrayList()

    /**
     * Every burrow/teleport out and in anim, with where the npc stood when it played (tests: an
     * npc's pending sequence is cleared by the end of the tick, so it can't be read afterwards).
     */
    public val relocationAnims: MutableList<RelocationAnim> = ArrayList()

    /** Every `aoe_target` landing so far (tests: a special cut short must not land). */
    public var aoeLandings: Int = 0

    public data class RelocationAnim(val seq: String?, val at: CoordGrid)

    /** Tests: every chance roll succeeds and after_attacks specials come on the first attack. */
    public var alwaysTrigger: Boolean = false

    /** Tests: the first after_attacks special to use (by name), instead of a random one. */
    public var forceSpecial: String? = null
}

/** Open light sources a boss's dirt or water can put out, to their unlit form (lanterns are covered). */
public object BossLights : ObjReferences() {
    private val openPairs =
        listOf(
            find("lit_candle") to find("unlit_candle"),
            find("lit_black_candle") to find("unlit_black_candle"),
            find("torch_lit") to find("torch_unlit"),
            find("oil_lamp_lit") to find("oil_lamp_unlit"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    private val open: Map<ObjType, ObjType> by lazy { openPairs.toMap() }

    /** Puts out [player]'s open lights; true if any went out. */
    public fun douse(player: Player): Boolean {
        var changed = false
        for ((slot, obj) in player.inv.objs.withIndex()) {
            if (obj == null) continue
            val unlit = open.entries.firstOrNull { obj.isType(it.key) }?.value ?: continue
            player.inv[slot] = InvObj(unlit, obj.count)
            changed = true
        }
        return changed
    }
}

internal object SpecQueues : QueueReferences() {
    /** Custom queue (65701, world range): a boss's telegraphed special (charge, slam). */
    val special = find("boss_special")
}
