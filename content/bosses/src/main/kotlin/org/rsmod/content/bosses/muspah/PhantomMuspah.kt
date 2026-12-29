package org.rsmod.content.bosses.muspah

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.content.bosses.toolkit.grid
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Phantom Muspah's own parts (specs/phantom_muspah.toml runs his stats, his attacks by form, drops and his lair).
 * Wiki "Phantom Muspah/Strategies" (Forms, Fight overview, Shielded phase, Shield Skip):
 * - His forms: he spawns Ranged or Melee ("can spawn in ranged or melee form"). He switches "after taking 100 damage in
 *   the Ranged form ... or 80 damage in the Melee form. After switching forms for the first time, it must also take
 *   damage at least four times". Only players' hits count ("Thrall damage does not count"), hits of 0 don't (Wiki
 *   Changes, 5 August 2026), nor damage while he teleports. Each switch slams spikes round the arena, one on the
 *   player's tile.
 * - Spikes: one on a player "will knock the player back to a clear tile and heal the boss for ~75% of the damage dealt".
 *   They stay to the end of the fight. A slam never puts one under him nor beside a player (so no one is boxed in);
 *   all go at his reset and at his death (his loot stays reachable).
 * - His specials "at 75% and 50% health" (637 and 425): a Ranged spawn first the lightning clouds, a Melee spawn first
 *   the homing spikes; the other at 50%. Clouds: he teleports round the arena (his Teleporting form, still attackable)
 *   leaving clouds that drift ("up to 20 damage"), and ends in the north-east. Homing spikes: 2-4 of the standing
 *   spikes (none beside the player, none under him) move 1 tile per 2 ticks towards the player, never diagonally,
 *   never through an idle spike; they harden after 34 ticks or when his shield starts.
 * - Below 127 (Shielded phase): he teleports to the middle; a shockwave of up to 80 hits each player with no spike
 *   between them and him, and corrupts more than his magic; 5 ticks after the teleport his shield (75; "drained by 2
 *   after each attack"; Smite drains it by a quarter of the hit, as Smite drains prayer; he heals "50% of the damage
 *   inflicted, rounded down"); his defence back to 200 (it never goes below 125). Shield skip: "If Muspah's health
 *   reaches zero before the shield is applied, the shield phase is cancelled and Muspah instead restores 1 health";
 *   "any further damage will fail the shield skip". Then his Post-shield form: spikes every four attacks, grown from
 *   the standing ones.
 * - Corruption: his accurate magic hit drains 3, 6 and 9 prayer, 6 seconds apart (Wiki "Corruption (status)").
 * Only the Post-shield form dies; any other at 0 waits at 1 hitpoint.
 * Estimates (the Wiki gives no number; another server's code where it had one): [SLAM_SPIKES], [FINAL_SPIKES],
 * [GROW_SPIKES], [SPIKE_MIN]-[SPIKE_MAX], the clouds' [CLOUD_HOPS], [CLOUD_HOP_TICKS], [CLOUDS_PER_HOP],
 * [CLOUD_DRIFT_MIN]-[CLOUD_DRIFT_MAX], [SHOCKWAVE_TICKS], [SHOCKWAVE_CORRUPTION].
 */
public class PhantomMuspahScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val mapClock: MapClock,
    private val ai: AiPlayerInteractions,
) : PluginScript() {
    public enum class State {
        Ranged,
        Melee,
        Clouds,
        Windup,
        Shielded,
        Final,
    }

    /** A homing spike: where it is, and the tick it last moved. */
    public class Homing(public var at: CoordGrid, internal var loc: LocInfo)

    /** A cloud: its npc, where it drifts and how many tiles are left. */
    internal class Cloud(val npc: Npc, val dx: Int, val dz: Int, var left: Int, val hit: MutableSet<Player> = mutableSetOf())

    /** One prayer drain of corruption: what is drained on each of the next ticks. */
    internal class Corruption(var nextAt: Int, val drains: ArrayDeque<Int>)

    /** One fight of his. */
    public class Fight(public val npc: Npc) {
        public var state: State = State.Ranged
        /** The form he spawned in (his specials' order). */
        public var spawnedMelee: Boolean = false
        /** Damage and damaging hits in this form (players only). */
        public var formDamage: Int = 0
        public var formHits: Int = 0
        /** He has switched once (from then on four hits are needed too). */
        public var switched: Boolean = false
        public var specialsDone: Int = 0
        /** Standing spikes, by tile. */
        internal val spikes = LinkedHashMap<CoordGrid, LocInfo>()
        public val homing: MutableList<Homing> = ArrayList()
        public var homingUntil: Int = -1
        internal val clouds = ArrayList<Cloud>()
        public var cloudHopsLeft: Int = 0
        public var nextHopAt: Int = -1
        /** The player he had when his hops began, his target again after the last one. */
        internal var hopTarget: Player? = null
        /** His hunt range before his clouds: none while he hops, this one again after. */
        internal var huntBefore: Int = -1
        /** The form the clouds return him to. */
        internal var beforeClouds: State = State.Ranged
        public var windupAt: Int = -1
        public var zeroed: Boolean = false
        public var skipFailed: Boolean = false
        public var shield: Int = 0
        /** Post-shield attacks since the last spikes. */
        public var finalAttacks: Int = 0
        internal val corruption = IdentityHashMap<Player, Corruption>()
        public var over: Boolean = false

        public val spikeTiles: Set<CoordGrid>
            get() = spikes.keys.toSet() + homing.map { it.at }
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        NpcWanderRules.holdInPlace(MuspahNpcs.ranged.id)
        BossArenas.onSpawn(KEY) { npc -> start(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight) }
        onModifyNpcHit(MuspahNpcs.shielded) { shieldHit(npc, hit) }
        onEvent<NpcHitEvents.AnyImpact> { if (isMuspah(npc)) impact(npc, hit) }
        onEvent<NpcAttackHitEvent> { if (isMuspah(npc)) attacked(npc, target, type, damage, accurate) }
        for (type in MuspahNpcs.undying) onNpcQueue(type, queues.death) { holdOn() }
        // His teleporting form only hops: a hit on it gives no retaliation (which would give him a target, a route and an
        // action delay of its own; canRetaliate passes on his Int.MAX_VALUE delay, which overflows).
        onNpcQueue(MuspahNpcs.teleporting, queues.com_retaliate_player) {}
        onEvent<GameLifecycle.StartCycle> { tick() }
        live = this@PhantomMuspahScript
    }

    private fun isMuspah(npc: Npc): Boolean = npc.type.internalName == MAIN

    private fun start(npc: Npc) {
        fights.remove(npc)?.let { end(it) }
        val fight = Fight(npc)
        fights[npc] = fight
        fight.spawnedMelee = random.of(2) == 0
        show(fight, if (fight.spawnedMelee) State.Melee else State.Ranged)
    }

    private fun end(fight: Fight) {
        fight.over = true
        fights.remove(fight.npc)
        for (loc in fight.spikes.values) runCatching { locRepo.del(loc, Int.MAX_VALUE) }
        fight.spikes.clear()
        for (h in fight.homing) runCatching { locRepo.del(h.loc, Int.MAX_VALUE) }
        fight.homing.clear()
        for (cloud in fight.clouds) if (cloud.npc.isSlotAssigned) runCatching { npcRepo.del(cloud.npc, Int.MAX_VALUE) }
        fight.clouds.clear()
        fight.corruption.clear()
        NpcApRanges.clear(fight.npc)
    }

    /* His forms */

    /** [fight]'s npc shows [state]'s form, with that form's levels. */
    private fun show(fight: Fight, state: State) {
        val npc = fight.npc
        fight.state = state
        val type =
            when (state) {
                State.Ranged, State.Windup -> MuspahNpcs.ranged
                State.Melee -> MuspahNpcs.melee
                State.Clouds -> MuspahNpcs.teleporting
                State.Shielded -> MuspahNpcs.shielded
                State.Final -> MuspahNpcs.final
            }
        if (type.id == npc.type.id) {
            if (npc.transmog != null) npc.resetTransmog()
        } else {
            npc.transmog(npcTypes[type], Int.MAX_VALUE)
        }
        val (ranged, magic) =
            when (state) {
                State.Shielded -> SHIELDED_RANGED to SHIELDED_MAGIC
                State.Final -> FINAL_RANGED to FINAL_MAGIC
                else -> NORMAL_RANGED to NORMAL_MAGIC
            }
        npc.rangedLvl = ranged
        npc.magicLvl = magic
        val reach = if (state == State.Melee) 1 else REACH
        NpcApRanges[npc] = reach
        npc.interaction?.apRange = reach
    }

    private fun switchForm(fight: Fight) {
        fight.switched = true
        fight.formDamage = 0
        fight.formHits = 0
        show(fight, if (fight.state == State.Melee) State.Ranged else State.Melee)
        fight.npc.anim(MuspahSeqs.transform)
        slam(fight, SLAM_SPIKES, onPlayers = true)
    }

    /* Player hits */

    private fun impact(npc: Npc, hit: Hit) {
        val fight = fights[npc] ?: return
        if (fight.over) return
        if (fight.state == State.Final) {
            // His killing blow: his spikes and clouds go before his loot falls.
            if (npc.hitpoints <= 0) end(fight)
            return
        }
        if (npc.hitpoints <= 0) {
            // Only the Post-shield form dies: any other waits at 1 (the shield skip's "0 health" in the windup).
            npc.hitpoints = 1
            npc.clearQueue(queues.death)
            if (fight.state == State.Windup) {
                if (fight.zeroed) fight.skipFailed = true else fight.zeroed = true
                return
            }
        } else if (fight.state == State.Windup && fight.zeroed && hit.damage > 0) {
            fight.skipFailed = true
        }
        when (fight.state) {
            State.Ranged, State.Melee, State.Clouds -> Unit
            else -> return
        }
        if (npc.hitpoints < FINAL_STAND_HP) {
            windup(fight)
            return
        }
        if (fight.state != State.Clouds && hit.isFromPlayer && hit.damage > 0 && !isThrall(hit)) {
            fight.formDamage += hit.damage
            fight.formHits++
            val needed = if (fight.state == State.Ranged) RANGED_SWITCH_DAMAGE else MELEE_SWITCH_DAMAGE
            if (fight.formDamage >= needed && (!fight.switched || fight.formHits >= SWITCH_HITS)) switchForm(fight)
        }
        if (fight.state != State.Clouds) specials(fight)
    }

    /** A thrall's hit (ThrallScript: its resurrect spell rides as the hit's secondary obj). */
    private fun isThrall(hit: Hit): Boolean = THRALL_SPELLS.any { hit.isSecondaryObj(it) }

    private fun specials(fight: Fight) {
        val hp = fight.npc.hitpoints
        val due = SPECIAL_HP.count { hp <= it }
        if (fight.specialsDone >= due) return
        val first = fight.specialsDone == 0
        fight.specialsDone++
        // A Ranged spawn: the clouds first; a Melee spawn: the homing spikes first.
        val clouds = first != fight.spawnedMelee
        if (clouds) clouds(fight) else homing(fight)
    }

    private fun shieldHit(npc: Npc, hit: HitBuilder) {
        val fight = fights[npc] ?: return
        if (fight.state != State.Shielded) return
        // "immune to all regular sources of damage": Smite takes a quarter of the hit off his shield instead.
        if (hit.isFromPlayer) {
            val source = hit.sourceUid?.let { PlayerUid(it).resolve(players) }
            if (source != null && source.vars[varbits.smite] == 1) drainShield(npc, hit.damage / SMITE_DIVISOR)
        }
        hit.damage = 0
    }

    /** Takes [amount] off [npc]'s prayer shield (Smite; enchanted sapphire bolts, rsmod-backlog#1453, will call it). */
    public fun drainShield(npc: Npc, amount: Int) {
        val fight = fights[npc] ?: return
        if (fight.state != State.Shielded || amount <= 0) return
        fight.shield -= amount
        if (fight.shield <= 0) postShield(fight)
    }

    private fun StandardNpcAccess.holdOn() {
        if (npc.hitpoints <= 0) npc.hitpoints = 1
    }

    /* His attacks */

    private fun attacked(npc: Npc, target: Player, type: HitType, damage: Int, accurate: Boolean) {
        val fight = fights[npc] ?: return
        if (fight.over) return
        if (type == HitType.Magic && accurate) corrupt(fight, target, CORRUPTION)
        when (fight.state) {
            State.Shielded -> {
                // Soul Split: half the damage dealt (Wiki "Soul Split": "50% of the damage inflicted"), rounded down: his
                // shielded attacks are `hits` with as_attack (specs/phantom_muspah.toml), told with what prayer left of
                // them. Then the shield's own drain.
                npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + damage / 2)
                fight.shield -= SHIELD_DRAIN
                if (fight.shield <= 0) postShield(fight)
            }
            State.Final -> {
                if (++fight.finalAttacks >= FINAL_SPIKES_EVERY) {
                    fight.finalAttacks = 0
                    grow(fight, GROW_SPIKES)
                }
            }
            else -> Unit
        }
    }

    private fun corrupt(fight: Fight, target: Player, drains: List<Int>) {
        val now = clock()
        fight.corruption[target] = Corruption(now + CORRUPTION_TICKS, ArrayDeque(drains))
    }

    /* The final stand */

    private fun windup(fight: Fight) {
        endClouds(fight, toForm = false)
        val npc = fight.npc
        show(fight, State.Windup)
        npc.abortRoute()
        spec.arena.spawn?.let { npc.telejump(collision, it.grid()) }
        npc.anim(MuspahSeqs.explosion)
        fight.windupAt = clock()
        npc.actionDelay = clock() + VULNERABLE_TICKS + 1
    }

    private fun shockwave(fight: Fight) {
        val npc = fight.npc
        val centre = npc.coords.translate(SIZE / 2, SIZE / 2)
        for (player in inside()) {
            if (blocked(fight, centre, player.coords)) continue
            player.queueHit(npc, 1, HitType.Typeless, random.of(0, SHOCKWAVE_MAX))
            corrupt(fight, player, SHOCKWAVE_CORRUPTION)
        }
    }

    /** A spike on the line from [from] to [to] (its tiles between them) stops the shockwave. */
    public fun blocked(fight: Fight, from: CoordGrid, to: CoordGrid): Boolean {
        val spikes = fight.spikeTiles
        return line(from, to).any { it != from && it != to && it in spikes }
    }

    private fun shieldUp(fight: Fight) {
        val npc = fight.npc
        if (fight.zeroed && !fight.skipFailed) {
            // The shield skip: no shield, 1 hitpoint.
            npc.hitpoints = 1
            toFinal(fight)
            return
        }
        endHoming(fight)
        show(fight, State.Shielded)
        fight.shield = SHIELD
        npc.defenceLvl = SHIELD_DEFENCE
        npc.actionDelay = clock() + 1
    }

    private fun postShield(fight: Fight) {
        toFinal(fight)
        slam(fight, FINAL_SPIKES, onPlayers = true)
    }

    private fun toFinal(fight: Fight) {
        show(fight, State.Final)
        fight.finalAttacks = 0
        fight.npc.anim(MuspahSeqs.transform)
    }

    /* Spikes */

    /** [count] new spikes on free arena tiles, and one under each player when [onPlayers]. */
    private fun slam(fight: Fight, count: Int, onPlayers: Boolean) {
        val free = freeSpikeTiles(fight)
        for (tile in shuffled(free).take(count)) addSpike(fight, tile)
        if (onPlayers) for (player in inside()) spikeOn(fight, player)
    }

    /** Post-shield: [count] new spikes beside the standing ones ("growing from existing clusters"). */
    private fun grow(fight: Fight, count: Int) {
        val near = fight.spikes.keys.flatMap { s -> CARDINAL.map { (dx, dz) -> s.translate(dx, dz) } }.toSet()
        val free = freeSpikeTiles(fight).filter { it in near }
        for (tile in shuffled(free).take(count)) addSpike(fight, tile)
    }

    /** Tiles a slam may take: walkable floor of his lair, not under him, not on or beside any player. */
    public fun freeSpikeTiles(fight: Fight): List<CoordGrid> {
        val sw = spec.arena.southWest?.grid() ?: return emptyList()
        val ne = spec.arena.northEast?.grid() ?: return emptyList()
        val near = inside().flatMap { p -> AROUND.map { (dx, dz) -> p.coords.translate(dx, dz) } + p.coords }.toSet()
        val spikes = fight.spikeTiles
        val out = ArrayList<CoordGrid>()
        for (x in sw.x..ne.x) for (z in sw.z..ne.z) {
            val tile = CoordGrid(x, z, sw.level)
            if (tile in near || under(fight.npc, tile) || tile in spikes || !walkable(tile)) continue
            out += tile
        }
        return out
    }

    /**
     * A spike under [player], new or standing: knocked to the clearest tile beside, hurt, and he heals ~75% of it
     * (Strategies: "Standing on a spike will knock the player back to a clear tile and heal the boss"). A new one stays.
     */
    private fun spikeOn(fight: Fight, player: Player) {
        val tile = player.coords
        if (under(fight.npc, tile)) return
        val to = clearTileBeside(fight, tile) ?: return
        PathingEntityCommon.telejump(player, collision, to)
        spikeHit(fight, player)
        if (tile !in fight.spikeTiles) addSpike(fight, tile)
    }

    /**
     * Each tick: a player who stands on a spike is knocked off it. They may run through spikes (Wiki trivia: they "allow
     * the player to run through them"), so only the tile a tick ends on counts.
     */
    private fun standingOnSpikes(fight: Fight) {
        if (fight.spikes.isEmpty()) return
        for (player in inside()) if (player.coords in fight.spikes) spikeOn(fight, player)
    }

    private fun spikeHit(fight: Fight, player: Player) {
        val npc = fight.npc
        val damage = minOf(player.hitpoints, random.of(SPIKE_MIN, SPIKE_MAX))
        player.queueHit(npc, 1, HitType.Typeless, damage)
        npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + damage * SPIKE_HEAL_PERCENT / 100)
        player.mes("The spike knocks you back!")
    }

    /** The tile beside [tile] (not diagonal first) with the most free tiles round it; null when none is free. */
    internal fun clearTileBeside(fight: Fight, tile: CoordGrid): CoordGrid? =
        AROUND.map { (dx, dz) -> tile.translate(dx, dz) }
            .filter { free(fight, it) }
            .maxByOrNull { t -> AROUND.count { (dx, dz) -> free(fight, t.translate(dx, dz)) } }

    private fun free(fight: Fight, tile: CoordGrid): Boolean =
        spec.contains(tile) && walkable(tile) && !under(fight.npc, tile) && tile !in fight.spikeTiles

    private fun addSpike(fight: Fight, tile: CoordGrid) {
        fight.spikes[tile] = locRepo.add(tile, MuspahLocs.spike, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
    }

    /* Homing spikes */

    private fun homing(fight: Fight) {
        val npc = fight.npc
        val target = inside().minByOrNull { npc.coords.chebyshevDistance(it.coords) } ?: return
        npc.anim(MuspahSeqs.summon)
        val eligible =
            fight.spikes.keys.filter { s ->
                !under(npc, s) && inside().none { p -> p.coords.chebyshevDistance(s) <= 1 }
            }
        val count = random.of(HOMING_MIN, HOMING_MAX)
        for (tile in shuffled(eligible).take(count)) {
            val loc = fight.spikes.remove(tile) ?: continue
            locRepo.del(loc, Int.MAX_VALUE)
            val moving = locRepo.add(tile, MuspahLocs.homing, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
            fight.homing += Homing(tile, moving)
        }
        fight.homingUntil = clock() + HOMING_TICKS
        if (fight.homing.isEmpty()) fight.homingUntil = -1
        target.mes("The spikes come for you!")
    }

    private fun stepHoming(fight: Fight) {
        val target = inside().minByOrNull { fight.npc.coords.chebyshevDistance(it.coords) } ?: return
        for (h in fight.homing.toList()) {
            val dx = Integer.signum(target.coords.x - h.at.x)
            val dz = Integer.signum(target.coords.z - h.at.z)
            val tries =
                if (Math.abs(target.coords.x - h.at.x) >= Math.abs(target.coords.z - h.at.z)) listOf(dx to 0, 0 to dz)
                else listOf(0 to dz, dx to 0)
            val next = tries.filter { it != (0 to 0) }.map { (x, z) -> h.at.translate(x, z) }.firstOrNull { t ->
                t == target.coords || (free(fight, t) && inside().none { it.coords == t })
            } ?: continue
            locRepo.del(h.loc, Int.MAX_VALUE)
            h.at = next
            if (next == target.coords) {
                // It reaches the player: as a spike under them.
                fight.homing.remove(h)
                spikeOn(fight, target)
                if (next !in fight.spikes) addSpike(fight, next)
                continue
            }
            h.loc = locRepo.add(next, MuspahLocs.homing, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
        }
    }

    /** The homing spikes harden where they stand. */
    private fun endHoming(fight: Fight) {
        for (h in fight.homing) {
            locRepo.del(h.loc, Int.MAX_VALUE)
            if (h.at !in fight.spikes) addSpike(fight, h.at)
        }
        fight.homing.clear()
        fight.homingUntil = -1
    }

    /* Lightning clouds */

    private fun clouds(fight: Fight) {
        fight.beforeClouds = fight.state
        fight.hopTarget = (fight.npc.interaction as? InteractionPlayer)?.target
        fight.huntBefore = fight.npc.huntRange
        fight.npc.setHunt(0)
        show(fight, State.Clouds)
        fight.cloudHopsLeft = CLOUD_HOPS
        fight.nextHopAt = clock() + 1
        fight.npc.actionDelay = Int.MAX_VALUE
        fight.npc.abortRoute()
    }

    private fun hop(fight: Fight) {
        val npc = fight.npc
        fight.cloudHopsLeft--
        val last = fight.cloudHopsLeft <= 0
        val spots = freeSpots(fight)
        val to = if (last) spots.maxByOrNull { it.x + it.z } else spots.getOrNull(random.of(spots.size.coerceAtLeast(1)))
        npc.anim(MuspahSeqs.teleport)
        if (to != null) land(fight, to, last)
        if (last) {
            endClouds(fight, toForm = true)
            return
        }
        for (i in 0 until CLOUDS_PER_HOP) {
            val (dx, dz) = DIRECTIONS[random.of(DIRECTIONS.size)]
            val cloud = Npc(npcTypes[MuspahNpcs.cloud], npc.coords.translate(SIZE / 2, SIZE / 2))
            npcRepo.add(cloud, CLOUD_LIFE)
            fight.clouds += Cloud(cloud, dx, dz, random.of(CLOUD_DRIFT_MIN, CLOUD_DRIFT_MAX))
        }
        fight.nextHopAt = clock() + CLOUD_HOP_TICKS
    }

    /**
     * A hop to [to]. The telejump clears his target, and with none he falls into his wander mode for a tick, which puts
     * a held type (holdInPlace, [startup]) back on his spawn tile: the hop was undone (trace 52461707154, every hop and
     * the last one to the north-east; Wiki "Muspah will always appear to the north-east when the move is finished").
     * Between hops he waits where he landed (no mode: no wander, no walk, no attack: [holdHops]); after the [last] he
     * takes the player he had again if they are still a target in the lair, otherwise the nearest one inside.
     */
    private fun land(fight: Fight, to: CoordGrid, last: Boolean) {
        val npc = fight.npc
        val had = (npc.interaction as? InteractionPlayer)?.target ?: fight.hopTarget
        npc.telejump(collision, to)
        if (!last) {
            fight.hopTarget = had
            npc.noneMode()
            return
        }
        fight.hopTarget = null
        val inside = inside()
        val target = had?.takeIf { it in inside } ?: inside.minByOrNull { npc.coords.chebyshevDistance(it.coords) } ?: return
        npc.opPlayer2(target, ai)
    }

    /** Where his 5x5 can land: every tile walkable floor, no spike, no player. */
    private fun freeSpots(fight: Fight): List<CoordGrid> {
        val sw = spec.arena.southWest?.grid() ?: return emptyList()
        val ne = spec.arena.northEast?.grid() ?: return emptyList()
        val spikes = fight.spikeTiles
        val players = inside().map { it.coords }.toSet()
        val out = ArrayList<CoordGrid>()
        for (x in sw.x..ne.x - SIZE + 1) for (z in sw.z..ne.z - SIZE + 1) {
            val at = CoordGrid(x, z, sw.level)
            var ok = true
            loop@ for (i in 0 until SIZE) for (j in 0 until SIZE) {
                val t = at.translate(i, j)
                if (!spec.contains(t) || !walkable(t) || t in spikes || t in players) {
                    ok = false
                    break@loop
                }
            }
            if (ok) out += at
        }
        return out
    }

    private fun driftClouds(fight: Fight) {
        for (cloud in fight.clouds.toList()) {
            if (!cloud.npc.isSlotAssigned || cloud.left <= 0) {
                if (cloud.npc.isSlotAssigned) runCatching { npcRepo.del(cloud.npc, Int.MAX_VALUE) }
                fight.clouds.remove(cloud)
                continue
            }
            val next = cloud.npc.coords.translate(cloud.dx, cloud.dz)
            if (!spec.contains(next)) {
                cloud.left = 0
                continue
            }
            cloud.npc.teleport(collision, next)
            cloud.left--
            for (player in inside()) {
                if (player.coords == next && cloud.hit.add(player)) {
                    player.queueHit(fight.npc, 1, HitType.Typeless, random.of(0, CLOUD_MAX))
                }
            }
        }
    }

    /**
     * Between hops: still and quiet (no hunt: [clouds] sets his range to 0 until [endClouds]), whatever gave him a mode
     * or a delay since. Nobody left in the lair: the arena's reset takes him, in this state as in any other.
     */
    private fun holdHops(fight: Fight) {
        val npc = fight.npc
        if (npc.mode != NpcMode.None) npc.noneMode()
        npc.actionDelay = Int.MAX_VALUE
    }

    private fun endClouds(fight: Fight, toForm: Boolean) {
        if (fight.state != State.Clouds) return
        fight.cloudHopsLeft = 0
        fight.nextHopAt = -1
        if (fight.huntBefore >= 0) fight.npc.setHunt(fight.huntBefore)
        fight.huntBefore = -1
        if (toForm) {
            show(fight, fight.beforeClouds)
            fight.npc.actionDelay = clock() + 1
            specials(fight)
        }
    }

    /*
     * His timers: every fight, once a tick as the tick starts. Never a world-queue entry that queues itself again (two
     * fights' loops reach each other in the same walk of the world queue and the tick never ends).
     */

    private fun tick() {
        if (fights.isEmpty()) return
        tickFights()
    }

    private fun tickFights() {
        for (fight in fights.values.toList()) {
            if (fight.over) continue
            val npc = fight.npc
            if (!npc.isSlotAssigned) {
                end(fight)
                continue
            }
            val now = clock()
            if (npc.defenceLvl < DEFENCE_FLOOR) npc.defenceLvl = DEFENCE_FLOOR
            corruptionTick(fight, now)
            standingOnSpikes(fight)
            if (fight.homing.isNotEmpty()) {
                if (now >= fight.homingUntil) endHoming(fight)
                else if ((fight.homingUntil - now) % HOMING_STEP_TICKS == 0) stepHoming(fight)
            }
            if (fight.clouds.isNotEmpty()) driftClouds(fight)
            if (fight.state == State.Clouds) holdHops(fight)
            if (fight.state == State.Clouds && fight.nextHopAt in 0..now) hop(fight)
            if (fight.state == State.Windup) {
                val since = now - fight.windupAt
                if (since == SHOCKWAVE_TICKS) shockwave(fight)
                if (since >= VULNERABLE_TICKS) shieldUp(fight)
            }
        }
    }

    private fun corruptionTick(fight: Fight, now: Int) {
        val gone = ArrayList<Player>()
        for ((player, c) in fight.corruption) {
            if (!player.isValidTarget() || !spec.contains(player.coords)) {
                gone += player
                continue
            }
            if (now < c.nextAt) continue
            player.statSub(stats.prayer, constant = c.drains.removeFirst(), percent = 0)
            c.nextAt = now + CORRUPTION_TICKS
            if (c.drains.isEmpty()) gone += player
        }
        gone.forEach { fight.corruption.remove(it) }
    }

    /* Helpers */

    /**
     * This tick, wherever it is read. The map clock moves on after the world queue and the npcs (GameCycle), so it is
     * this tick's from [tick] (the start of the tick), from a hit landing from the world queue and from an npc's own
     * turn alike, where an npc's clock is still the last tick's before its turn. Every tick count of his (action
     * delays, the windup, the clouds, the homing spikes, the corruption) is set from it.
     */
    private fun clock(): Int = mapClock.cycle

    private fun inside(): List<Player> = players.filter { it.isValidTarget() && spec.contains(it.coords) }

    private fun under(npc: Npc, at: CoordGrid): Boolean {
        val sw = npc.coords
        val size = npc.visType.size
        return at.level == sw.level && at.x in sw.x until sw.x + size && at.z in sw.z until sw.z + size
    }

    private fun walkable(tile: CoordGrid): Boolean =
        collision.isZoneAllocated(tile.x, tile.z, tile.level) &&
            (collision[tile.x, tile.z, tile.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private fun <T> shuffled(list: List<T>): List<T> {
        val out = list.toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = random.of(i + 1)
            val t = out[i]
            out[i] = out[j]
            out[j] = t
        }
        return out
    }

    /* Tests */

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /** Starts a fight of [npc]'s as his arena's spawn does. */
    public fun track(npc: Npc): Fight {
        start(npc)
        return fights.getValue(npc)
    }

    /** [npc]'s fight in [state] now (tests: a form without the damage that brings it). */
    public fun force(npc: Npc, state: State) {
        val fight = fights[npc] ?: return
        when (state) {
            State.Windup -> windup(fight)
            State.Shielded -> {
                windup(fight)
                fight.zeroed = false
                shieldUp(fight)
            }
            State.Final -> toFinal(fight)
            State.Clouds -> clouds(fight)
            else -> show(fight, state)
        }
    }

    /** One slam of [count] spikes (tests). */
    public fun slamNow(npc: Npc, count: Int) {
        fights[npc]?.let { slam(it, count, onPlayers = true) }
    }

    /** A spike on [tile] (tests). */
    public fun spikeAt(npc: Npc, tile: CoordGrid) {
        fights[npc]?.let { addSpike(it, tile) }
    }

    /** The homing spikes start now (tests). */
    public fun homingNow(npc: Npc) {
        fights[npc]?.let { homing(it) }
    }

    public fun spikesOf(npc: Npc): Set<CoordGrid> = fights[npc]?.spikeTiles ?: emptySet()

    public fun cloudsOf(npc: Npc): List<Npc> = fights[npc]?.clouds?.map { it.npc }.orEmpty()

    public fun corruptionOf(npc: Npc, player: Player): List<Int> = fights[npc]?.corruption?.get(player)?.drains?.toList().orEmpty()

    public companion object {
        public const val KEY: String = "phantom_muspah"
        public const val MAIN: String = "muspah"
        /** His spec's own hooks (specs/phantom_muspah.toml `hooks`): each is a part of this script. */
        public val HOOKS: List<String> =
            listOf("muspah_forms", "muspah_spikes", "muspah_specials", "muspah_final_stand", "muspah_corruption")

        /** The running script (tests). */
        @Volatile public var live: PhantomMuspahScript? = null

        public const val SIZE: Int = 5
        /** His ranged and magic reach (the spec's range 10). */
        private const val REACH = 10

        /** "100 damage in the Ranged form ... or 80 damage in the Melee form"; "at least four times". */
        public const val RANGED_SWITCH_DAMAGE: Int = 100
        public const val MELEE_SWITCH_DAMAGE: Int = 80
        public const val SWITCH_HITS: Int = 4

        /** "special attacks at 75% and 50% health" of 850. */
        public val SPECIAL_HP: List<Int> = listOf(637, 425)
        /** "Upon reaching less than 127 health". */
        public const val FINAL_STAND_HP: Int = 127
        /** "a 5-tick vulnerability between Muspah's teleport and shield application". */
        public const val VULNERABLE_TICKS: Int = 5
        /** Estimate: the shockwave lands this many ticks after his teleport (another server's code: 3). */
        public const val SHOCKWAVE_TICKS: Int = 3
        /** "it will deal up to 80 damage". */
        public const val SHOCKWAVE_MAX: Int = 80

        /** "The prayer shield has 75 health, and is drained by 2 after each attack." */
        public const val SHIELD: Int = 75
        public const val SHIELD_DRAIN: Int = 2
        /** Smite drains a quarter of the hit (Wiki "Smite"). */
        public const val SMITE_DIVISOR: Int = 4
        /** "where Muspah's defence resets to 200"; "can be reduced down to 125". */
        public const val SHIELD_DEFENCE: Int = 200
        public const val DEFENCE_FLOOR: Int = 125
        /** Infobox: Ranged and Magic levels 280/150, Shielded 336/180, Post-shield 335/179. */
        private const val NORMAL_RANGED = 280
        private const val NORMAL_MAGIC = 150
        private const val SHIELDED_RANGED = 336
        private const val SHIELDED_MAGIC = 180
        private const val FINAL_RANGED = 335
        private const val FINAL_MAGIC = 179
        /** "The spikes will emerge every four attacks". */
        public const val FINAL_SPIKES_EVERY: Int = 4

        /** Wiki "Corruption (status)": 3, 6 and 9 prayer, every 6 seconds. */
        public val CORRUPTION: List<Int> = listOf(3, 6, 9)
        public const val CORRUPTION_TICKS: Int = 10
        /** Estimate: the shockwave's corruption ("will drain more prayer points"), twice his magic's. */
        public val SHOCKWAVE_CORRUPTION: List<Int> = listOf(6, 12, 18)

        /** Estimates: spikes per slam (beside the one on the player), after the shield, grown every four attacks. */
        public const val SLAM_SPIKES: Int = 6
        public const val FINAL_SPIKES: Int = 12
        public const val GROW_SPIKES: Int = 6
        /** Estimate: a spike's damage (another server's code: 15-25); "heal the boss for ~75%". */
        public const val SPIKE_MIN: Int = 15
        public const val SPIKE_MAX: Int = 25
        public const val SPIKE_HEAL_PERCENT: Int = 75

        /** "2-4 spikes", "1 tile per 2 ticks", "After 34 ticks, the spikes harden". */
        public const val HOMING_MIN: Int = 2
        public const val HOMING_MAX: Int = 4
        public const val HOMING_STEP_TICKS: Int = 2
        public const val HOMING_TICKS: Int = 34

        /** Estimates (another server's code): his teleports, their spacing, clouds per teleport and their drift. */
        public const val CLOUD_HOPS: Int = 8
        public const val CLOUD_HOP_TICKS: Int = 2
        public const val CLOUDS_PER_HOP: Int = 2
        public const val CLOUD_DRIFT_MIN: Int = 3
        public const val CLOUD_DRIFT_MAX: Int = 6
        /** "Getting hit by a cloud will deal up to 20 damage". */
        public const val CLOUD_MAX: Int = 20
        private const val CLOUD_LIFE = 30

        /** The nine Resurrect spells (ThrallScript). */
        private val THRALL_SPELLS =
            listOf(
                objs.spell_resurrect_lesser_ghost, objs.spell_resurrect_lesser_skeleton, objs.spell_resurrect_lesser_zombie,
                objs.spell_resurrect_superior_ghost, objs.spell_resurrect_superior_skeleton, objs.spell_resurrect_superior_zombie,
                objs.spell_resurrect_greater_ghost, objs.spell_resurrect_greater_skeleton, objs.spell_resurrect_greater_zombie,
            )

        private val CARDINAL = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        private val AROUND = CARDINAL + listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
        private val DIRECTIONS = AROUND

        /** The tiles from [from] to [to] (Bresenham), both ends included. */
        internal fun line(from: CoordGrid, to: CoordGrid): List<CoordGrid> {
            val out = ArrayList<CoordGrid>()
            var x = from.x
            var z = from.z
            val dx = Math.abs(to.x - x)
            val dz = -Math.abs(to.z - z)
            val sx = if (x < to.x) 1 else -1
            val sz = if (z < to.z) 1 else -1
            var err = dx + dz
            while (true) {
                out += CoordGrid(x, z, from.level)
                if (x == to.x && z == to.z) break
                val e2 = 2 * err
                if (e2 >= dz) {
                    err += dz
                    x += sx
                }
                if (e2 <= dx) {
                    err += dx
                    z += sz
                }
            }
            return out
        }
    }
}

/**
 * His lair, from his spawn tile (arena.spawn [2845, 4256], the south-west tile of his 5x5): its open tiles with a line
 * to him (his arena's area, the cache map) are at most 14 off (focused 52427592203; the entry landing [2858, 4259] is
 * 13 off: rsmod-backlog#1626 1b, focused 52421726391). An npc drops its target once that is more than maxRange + attackRange from its spawn tile
 * (NpcInteractionProcessor.isWithinMaxOpRange), measured from that tile, not from where he stands after walking: with
 * the default 7 and his type's reach of 1 (his 10 is NpcApRanges only) he gave up on anyone 9 off, and his hunt (the
 * default 5) never took a player on the landing, far west or far south-west. 13 + 1 reaches the lair's farthest tile and
 * nothing over; his hunt reaches as far. Ours (not Wiki numbers), from the floor; Wiki infobox: aggressive. On every
 * type he takes (his forms are transmogs; the leash reads his own type, the shown one is set too in case a check reads it).
 */
public object MuspahNpcEditor : NpcEditor() {
    init {
        for (type in listOf(MuspahNpcs.ranged, MuspahNpcs.melee, MuspahNpcs.teleporting, MuspahNpcs.shielded, MuspahNpcs.final)) {
            edit(type) {
                maxRange = LAIR_REACH - 1
                huntRange = LAIR_REACH
            }
        }
    }

    /** His lair's farthest open tile with a line to him, from his spawn tile. */
    const val LAIR_REACH: Int = 14
}

internal object MuspahNpcs : NpcReferences() {
    val ranged = find("muspah")
    val melee = find("muspah_melee")
    val teleporting = find("muspah_teleport")
    val shielded = find("muspah_soulsplit")
    val final = find("muspah_final")
    val cloud = find("muspah_projectile")
    /** Every form but the Post-shield one waits at 1 hitpoint. */
    val undying: List<NpcType> = listOf(ranged, melee, teleporting, shielded)
}

internal object MuspahLocs : LocReferences() {
    val spike: LocType = find("muspah_spike")
    val homing: LocType = find("muspah_spike_follow")
}

internal object MuspahSeqs : SeqReferences() {
    val transform = find("npc_muspah_transform_appear_02")
    val explosion = find("npc_muspah_attack_explosion_01")
    val summon = find("npc_muspah_attack_summon_01")
    val teleport = find("npc_muspah_teleport_appear_01")
}
