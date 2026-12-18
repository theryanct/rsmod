package org.rsmod.content.bosses.vorkath

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.DragonfireGates
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.route.StepFactory
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Vorkath (OSRS Wiki "Vorkath", "Vorkath/Strategies", "Zombified Spawn", "Dragonfire/Vorkath"). His
 * stats, drops and KC come from specs/vorkath.toml; his three dragonfires are api/combat
 * Dragonfire.kt (dragonfire.tsv family "vorkath"). This script is his hook `vorkath`:
 * - He sleeps (`vorkath_sleeping`) until a player who has finished Dragon Slayer II (spec
 *   `requires.quest`) pokes him; he wakes as `vorkath` and fights that player. Killed, he goes back
 *   to sleep at once and can be woken again (Wiki).
 * - Six standard attacks (melee only next to him; magic and ranged, magic more often in melee
 *   reach and ranged more often out of it; dragonfire; the dragonfire bomb), then one of two
 *   specials, alternating; the first is random (Wiki changelog).
 * - Dragonfire bomb: lands on the tile the player stood on when it was fired; 80-120 on that tile,
 *   half one tile away.
 * - Zombified spawn: an icy breath freezes the player, Vorkath takes no damage until the spawn
 *   (38 hp, 10 tiles away) dies or explodes (60 at full health, scaled by its health; none if he
 *   died first). A Crumble Undead that lands always kills it (Wiki "Zombified Spawn": "guaranteed to
 *   instantly kill it"; only a splash, at -64 magic attack or lower, does not). His crater is
 *   single-way combat: api/combat SingleCombatMinions lets the player attack it while he fights them.
 * - Acid and rapid fire: acid pools are thrown (one on the player's tile), then a fireball every
 *   tick at the player's tile (25-41, ignores protection); he takes 50% damage meanwhile; an acid
 *   tile hurts up to 10, which he heals.
 *
 * Authored (not Wiki: it gives no numbers): the bomb's share and fuse, how many pools and where,
 * how long the rapid fire runs and the spawn's walk limit. Not built: the guaranteed Vorkath's head
 * on the 50th kill (the 1/50 drop is).
 */
internal enum class Phase {
    None,
    Zombie,
    Acid,
}

internal class Fight(first: Int) {
    var attacks = 0
    /** The next special: 0 the zombified spawn, 1 the acid. */
    var next = first
    var phase = Phase.None
    var spawn: Npc? = null
    val acid = HashSet<CoordGrid>()
    val pools = ArrayList<LocInfo>()
    /** The player his icy breath froze: freed when the phase ends, however it ends. */
    var frozen: Player? = null
    /** Test hook ([VorkathFight.armBomb]): his next ready attack is the dragonfire bomb. */
    var bombNext = false
    var bombs = 0
}

/**
 * The running fights, and a read/arm hook for tests and diagnostics (like VetionFight.rises): which
 * phase a Vorkath is in, his zombified spawn, his acid tiles, and a way to make his next attack
 * the chosen special instead of waiting for six standard attacks.
 */
public object VorkathFight {
    internal val fights = IdentityHashMap<Npc, Fight>()

    /** "none", "zombie" or "acid" (or "asleep" for a Vorkath not in a fight). */
    public fun phase(boss: Npc): String = fights[boss]?.phase?.name?.lowercase() ?: "asleep"

    public fun spawn(boss: Npc): Npc? = fights[boss]?.spawn

    public fun acidTiles(boss: Npc): Set<CoordGrid> = fights[boss]?.acid?.toSet() ?: emptySet()

    /** Makes his next ready attack the zombified spawn ([acid] false) or the acid phase. */
    public fun arm(boss: Npc, acid: Boolean) {
        val fight = fights[boss] ?: return
        fight.attacks = ATTACKS_PER_SPECIAL
        fight.next = if (acid) 1 else 0
    }

    /** Makes his next ready attack the dragonfire bomb. */
    public fun armBomb(boss: Npc) {
        fights[boss]?.bombNext = true
    }

    /** Bombs he has fired this fight. */
    public fun bombs(boss: Npc): Int = fights[boss]?.bombs ?: 0

    /** Wiki: a special after every six standard attacks. */
    internal const val ATTACKS_PER_SPECIAL: Int = 6
}

public class VorkathScript
@Inject
constructor(
    private val rng: GameRandom,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val varBitTypes: VarBitTypeList,
    private val players: PlayerList,
    private val worldRepo: WorldRepository,
    private val death: NpcDeath,
    private val collision: CollisionFlagMap,
    private val steps: StepFactory,
    private val aiInteractions: AiPlayerInteractions,
    private val clock: MapClock,
) : PluginScript() {
    /**
     * One special in progress: stepped once a tick by re-queueing, never with `delay()`. A suspended
     * `delay()` handler holds the npc "delayed", and a delayed npc runs none of its queues: his queued
     * hits (the player's, which carry the 50% and immunity rules) would wait until the special ended
     * (diag run 49277063601: a 100 hit dealt 0 for the whole acid phase).
     */
    private class SpecialRun(val acid: Boolean, val target: Player) {
        var started = false
        var ticks = 0
        var aimed: CoordGrid? = null
    }

    private val fights: IdentityHashMap<Npc, Fight>
        get() = VorkathFight.fights

    private val crumbled: MutableSet<Npc> = java.util.Collections.newSetFromMap(IdentityHashMap())

    /** Between his special's steps: he keeps his target but does not attack it. */
    private val wait = NpcAttackChoice.Special(1, retaliate = false) { _, _ -> }
    private val ranged by lazy {
        NpcAttackChoice.Ranged(
            maxHit = RANGED_MAX,
            speed = ATTACK_SPEED,
            anim = VorkathSeqs.ranged,
            impact = VorkathSpots.ranged_impact,
            travel = VorkathSpots.ranged_travel,
        )
    }
    private val magic by lazy {
        NpcAttackChoice.Magic(
            maxHit = MAGIC_MAX,
            speed = ATTACK_SPEED,
            anim = VorkathSeqs.magic,
            impact = VorkathSpots.magic_impact,
            travel = VorkathSpots.magic_travel,
        )
    }
    private val bomb = NpcAttackChoice.Special(ATTACK_SPEED) { boss, target -> fireBomb(boss, target) }

    /** Spec `requires.quest` ("<varbit> >= <value>"), read once. */
    private val quest by lazy {
        val text = BossSpecLoader.load(KEY).arena.requires["quest"] as String
        val m = Regex("""(\w+)\s*>=\s*(\d+)""").matchEntire(text.trim()) ?: error("vorkath: bad requires.quest '$text'")
        val varbit = varBitTypes.values.first { it.internalName == m.groupValues[1] }
        varbit to m.groupValues[2].toInt()
    }

    override fun ScriptContext.startup() {
        // Process-wide, so a test world would inherit the last one's fights: a reset then fails on
        // an npc that is not in this world.
        fights.clear()
        val sleeping = VorkathNpcs.sleeping
        val awake = VorkathNpcs.vorkath
        // The Wiki's only option on the sleeping dragon is Poke: bind the first named op.
        when (npcTypes[sleeping].op.indexOfFirst { !it.isNullOrBlank() } + 1) {
            1 -> onOpNpc1(sleeping) { poke(it.npc) }
            2 -> onOpNpc2(sleeping) { poke(it.npc) }
            3 -> onOpNpc3(sleeping) { poke(it.npc) }
            4 -> onOpNpc4(sleeping) { poke(it.npc) }
            5 -> onOpNpc5(sleeping) { poke(it.npc) }
            else -> error("vorkath: vorkath_sleeping has no op")
        }
        // Npc scripts key on the spawn type (the sleeping form); the awake form is a transmog.
        NpcAttackChoosers.register(SLEEPING) { npc, target -> choose(npc, target) }
        // The breath is rolled before the chooser: hold it once a special (or an armed bomb) is due.
        DragonfireGates.register(AWAKE) { npc ->
            fights[npc]?.let { it.phase == Phase.None && it.attacks < ATTACKS_PER_SPECIAL && !it.bombNext } ?: false
        }
        onEvent<NpcAttackHitEvent> {
            val fight = fights[npc] ?: return@onEvent
            if (fight.phase == Phase.None) fight.attacks++
        }
        onModifyNpcHit(awake) { guard(npc, hit.type, hit) }
        onModifyNpcHit(VorkathNpcs.spawn) {
            if (npc in crumbled) {
                crumbled -= npc
                hit.damage = npc.hitpoints
            }
        }
        onEvent<SpellHitEvent> {
            val npc = target as? Npc ?: return@onEvent
            if (spell.id == objs.spell_crumble_undead.id && npc.type.internalName == SPAWN) crumbled += npc
        }
        onNpcQueueWithArgs<SpecialRun>(awake, queues.generic_queue1) { step(it.args) }
        onNpcQueueWithArgs<CoordGrid>(awake, queues.generic_queue2) { landBomb(npc, it.args) }
        onNpcQueue(awake, queues.death) {
            death.deathWithDrops(this)
            sleep(npc)
            // Wiki: "It can immediately be reawoken", not after the default respawn time.
            if (npc.respawns) npc.lifecycleRespawnCycle = clock.cycle + 1
        }
        // The spawn has no drop table, and an npc without one drops bones.
        onNpcQueue(VorkathNpcs.spawn, queues.death) { death.deathNoDrops(this) }
        BossArenas.onReset(KEY) { for (boss in fights.keys.toList()) sleep(boss) }
    }

    /* Waking */

    private fun ProtectedAccess.poke(npc: Npc) {
        val (varbit, needed) = quest
        if (player.vars[varbit] < needed) {
            mes("You aren't ready to face Vorkath yet.") // Authored (not Wiki).
            return
        }
        if (npc in fights) return
        val type = npcTypes[VorkathNpcs.vorkath]
        npc.transmog(type, Int.MAX_VALUE)
        npc.copyStats(type)
        npc.hitpoints = npc.baseHitpointsLvl
        fights[npc] = Fight(first = rng.of(2)) // Wiki: the initial special is random
        BossArenas.enter(player, KEY)
        npc.opPlayer2(player, aiInteractions)
    }

    private fun sleep(npc: Npc) {
        val fight = fights.remove(npc)
        if (fight != null) clearSpecial(fight)
        if (npc.transmog == null) return
        npc.resetTransmog()
        npc.copyStats(npcTypes[VorkathNpcs.sleeping])
        npc.hitpoints = npc.baseHitpointsLvl
    }

    private fun clearSpecial(fight: Fight) {
        fight.spawn?.let { if (alive(it)) npcRepo.del(it, Int.MAX_VALUE) }
        fight.spawn = null
        fight.frozen?.unfreeze(clearImmunity = true)
        fight.frozen = null
        fight.acid.clear()
        for (pool in fight.pools) locRepo.del(pool, Int.MAX_VALUE)
        fight.pools.clear()
        fight.phase = Phase.None
    }

    /* Attacks */

    private fun choose(npc: Npc, target: Player): NpcAttackChoice? {
        val fight = fights[npc] ?: return null
        if (fight.phase != Phase.None) return wait
        val ready = npc.actionDelay <= clock.cycle
        if (ready && fight.bombNext) {
            fight.bombNext = false
            return bomb
        }
        if (ready && fight.attacks >= ATTACKS_PER_SPECIAL) {
            return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player ->
                fights[boss]?.let { f ->
                    val acid = f.next == ACID
                    f.next = if (acid) ZOMBIE else ACID
                    f.attacks = 0
                    f.phase = if (acid) Phase.Acid else Phase.Zombie
                    boss.queue(queues.generic_queue1, 1, SpecialRun(acid, player))
                }
            }
        }
        if (rng.of(100) < BOMB_PERCENT) return bomb
        val reach = NpcAttackChoosers.meleeReach(npc, target)
        // Wiki (Mod Ash): weights 3 magic, 4 ranged; magic is used more in melee reach, ranged out of
        // it. The in-reach split with melee is authored.
        val roll = rng.of(if (reach) 10 else 7)
        return when {
            reach && roll < 3 -> NpcAttackChoice.Melee
            reach -> if (roll < 7) magic else ranged
            else -> if (roll < 3) magic else ranged
        }
    }

    private fun fireBomb(boss: Npc, target: Player) {
        val fight = fights[boss] ?: return
        fight.attacks++
        fight.bombs++
        boss.anim(VorkathSeqs.ranged)
        val tile = target.coords
        worldRepo.projAnim(boss, tile, VorkathSpots.bomb_travel, projanims.magic_spell)
        boss.queue(queues.generic_queue2, BOMB_TICKS, tile)
    }

    private fun landBomb(boss: Npc, tile: CoordGrid) {
        for (p in players) {
            if (p.coords.level != tile.level) continue
            when (p.coords.chebyshevDistance(tile)) {
                0 -> p.queueHit(boss, 0, HitType.Typeless, rng.of(BOMB_MIN, BOMB_MAX))
                1 -> p.queueHit(boss, 0, HitType.Typeless, rng.of(BOMB_MIN / 2, BOMB_MAX / 2))
            }
        }
    }

    /* Damage rules */

    /** No damage until the spawn is gone (zombie phase); half in the acid phase (Wiki). */
    private fun guard(boss: Npc, type: HitType, hit: org.rsmod.game.hit.HitBuilder) {
        if (type == HitType.Typeless) return
        val fight = fights[boss] ?: return
        when (fight.phase) {
            Phase.Zombie -> hit.damage = 0
            Phase.Acid -> hit.damage /= 2
            Phase.None -> Unit
        }
    }

    /* Specials */

    private fun StandardNpcAccess.step(run: SpecialRun) {
        val fight = fights[npc] ?: return
        val done =
            if (!run.started) {
                run.started = true
                if (run.acid) beginAcid(fight, run.target) else beginZombie(fight, run.target)
                false
            } else {
                run.ticks++
                if (run.acid) tickAcid(fight, run) else tickZombie(fight, run)
            }
        if (done) {
            clearSpecial(fight)
        } else {
            npc.queue(queues.generic_queue1, 1, run)
        }
    }

    private fun StandardNpcAccess.beginZombie(fight: Fight, target: Player) {
        anim(VorkathSeqs.spawn)
        target.mes("Vorkath's icy breath freezes you in place!") // Authored (not Wiki): the Wiki has no message.
        if (target.freeze(ZOMBIE_FREEZE_TICKS, source = npc, immunityTicks = 0, range = ARENA_REACH)) fight.frozen = target
        val at = spawnTile(npc, target)
        worldRepo.projAnim(npc, at, VorkathSpots.spawn_travel, projanims.magic_spell)
        val spawn = Npc(npcTypes[VorkathNpcs.spawn], at)
        npcRepo.add(spawn, ZOMBIE_LIFE)
        spawn.opPlayer2(target, aiInteractions)
        fight.spawn = spawn
    }

    /** True when the zombie phase is over (spawn dead or exploded, target gone, or the walk limit). */
    private fun StandardNpcAccess.tickZombie(fight: Fight, run: SpecialRun): Boolean {
        val target = run.target
        val spawn = fight.spawn ?: return true
        if (run.ticks > ZOMBIE_LIFE) return true
        if (!here(npc, target) || !alive(spawn) || !alive(npc)) return true
        if (spawn.coords.chebyshevDistance(target.coords) <= 1) {
            // Wiki: 60 at full health, "based on its current Hitpoints"; none if Vorkath died first.
            val damage = EXPLOSION_MAX * spawn.hitpoints / spawn.baseHitpointsLvl.coerceAtLeast(1)
            if (damage > 0) target.queueHit(spawn, 0, HitType.Typeless, damage)
            return true
        }
        return false
    }

    private fun StandardNpcAccess.beginAcid(fight: Fight, target: Player) {
        anim(VorkathSeqs.acid)
        val pools = poolTiles(npc, target)
        fight.acid += pools
        val loc = locTypes[VorkathLocs.acid]
        for (tile in pools) {
            worldRepo.projAnim(npc, tile, VorkathSpots.acid_travel, projanims.magic_spell)
            // The loc lists no shapes, so only a centrepiece is drawn.
            fight.pools += locRepo.add(tile, loc, RAPID_TICKS + ACID_EXTRA, LocAngle.West, LocShape.CentrepieceStraight)
        }
    }

    /** True when the acid phase is over. */
    private fun StandardNpcAccess.tickAcid(fight: Fight, run: SpecialRun): Boolean {
        val target = run.target
        if (!alive(npc) || !here(npc, target)) return true
        // Last tick's fireball lands on the tile aimed at then: a player who moved is missed.
        run.aimed?.let { if (target.coords == it) target.queueHit(npc, 0, HitType.Typeless, rng.of(RAPID_MIN, RAPID_MAX)) }
        run.aimed = null
        if (run.ticks > RAPID_TICKS) return true
        if (target.coords in fight.acid) {
            val hurt = rng.of(0, ACID_MAX)
            target.queueHit(npc, 0, HitType.Typeless, hurt)
            npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + hurt)
        }
        run.aimed = target.coords
        anim(VorkathSeqs.ranged)
        worldRepo.projAnim(npc, target.coords, VorkathSpots.rapid_travel, projanims.magic_spell)
        return false
    }

    /**
     * A tile 10 tiles from the target (Wiki: "always lands ten tiles away") that the spawn can walk
     * from, nearer if there is none. The crater's rim and Vorkath himself are in the way of some.
     */
    private fun spawnTile(boss: Npc, target: Player): CoordGrid {
        for (distance in ZOMBIE_DISTANCE downTo 1) {
            val ring = ArrayList<CoordGrid>()
            for (dx in -distance..distance) for (dz in -distance..distance) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != distance) continue
                val c = target.coords.translate(dx, dz)
                if (c.chebyshevDistance(boss.coords) <= ARENA_REACH && walksTo(c, target.coords)) ring += c
            }
            if (ring.isNotEmpty()) return ring[rng.of(ring.size)]
        }
        return boss.coords
    }

    /**
     * Whether an npc on [from] gets next to [to]: npcs only step straight at their target and stop at
     * whatever is in the way, they do not route around it.
     */
    private fun walksTo(from: CoordGrid, to: CoordGrid): Boolean {
        if (!free(from) || collision[from.x, from.z, from.level] and CollisionFlag.BLOCK_NPCS != 0) return false
        var at = from
        repeat(ZOMBIE_DISTANCE * 2) {
            if (at.chebyshevDistance(to) <= 1) return true
            at = steps.validated(at, to, extraFlag = CollisionFlag.BLOCK_NPCS)
            if (at == CoordGrid.NULL) return false
        }
        return false
    }

    /** Authored: the pools' count and area; one lies on the player's tile (Wiki). */
    private fun poolTiles(boss: Npc, target: Player): Set<CoordGrid> {
        val centre = boss.coords.translate(boss.visType.size / 2, boss.visType.size / 2)
        val pools = HashSet<CoordGrid>()
        pools += target.coords
        var tries = 0
        while (pools.size < ACID_POOLS && tries++ < ACID_POOLS * 4) {
            val c = centre.translate(rng.of(-ACID_RADIUS, ACID_RADIUS), rng.of(-ACID_RADIUS, ACID_RADIUS))
            if (free(c)) pools += c
        }
        return pools
    }

    private fun free(c: CoordGrid): Boolean = collision[c.x, c.z, c.level] and BLOCKING == 0

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun here(boss: Npc, p: Player): Boolean =
        p.isSlotAssigned && p.coords.level == boss.coords.level && p.coords.chebyshevDistance(boss.coords) <= ARENA_REACH

    private companion object {
        const val KEY = "vorkath"
        const val SLEEPING = "vorkath_sleeping"
        const val AWAKE = "vorkath"
        const val SPAWN = "vorkath_spawn"
        const val ZOMBIE = 0
        const val ACID = 1

        /** Wiki infobox: attack speed 5; max hits 30 magic, 32 ranged. */
        const val ATTACK_SPEED = 5
        const val RANGED_MAX = 32
        const val MAGIC_MAX = 30
        const val ATTACKS_PER_SPECIAL = VorkathFight.ATTACKS_PER_SPECIAL

        /** Wiki: the bomb deals 80-120 on its tile and half one tile away. */
        const val BOMB_MIN = 80
        const val BOMB_MAX = 120
        /** Authored (the Wiki gives no rate or fuse): 1 in 10 standard attacks, landing 3 ticks later. */
        const val BOMB_PERCENT = 10
        const val BOMB_TICKS = 3

        /** Wiki: the spawn explodes for up to 60, lands ten tiles away and has 38 hp (its npc type). */
        const val EXPLOSION_MAX = 60
        const val ZOMBIE_DISTANCE = 10
        /** Authored: how long the freeze and the spawn's walk may last before they give up. */
        const val ZOMBIE_FREEZE_TICKS = 100
        const val ZOMBIE_LIFE = 80

        /** Wiki: rapid fire 25-41, an acid tile up to 10. Authored: 25 fireballs, 40 pools within 8 tiles. */
        const val RAPID_MIN = 25
        const val RAPID_MAX = 41
        const val ACID_MAX = 10
        const val RAPID_TICKS = 25
        const val ACID_EXTRA = 4
        const val ACID_POOLS = 40
        const val ACID_RADIUS = 8

        /** The crater's reach from Vorkath (the spec arena is the whole map square). */
        const val ARENA_REACH = 24
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

object VorkathSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<VorkathSpawns>("spawns.toml")
    }
}

internal object VorkathNpcs : NpcReferences() {
    val sleeping = find("vorkath_sleeping")
    val vorkath = find("vorkath")
    val spawn = find("vorkath_spawn")
}

/**
 * An npc drops its target beyond its max range from its own spawn tile, 7 by default: less than the
 * ten tiles the zombified spawn lands away from the player. This covers the crater.
 */
internal object VorkathNpcEditor : NpcEditor() {
    init {
        edit(VorkathNpcs.spawn) { maxRange = 24 }
    }
}

internal object VorkathLocs : LocReferences() {
    val acid = find("vorkath_acid")
}

internal object VorkathSeqs : SeqReferences() {
    val ranged = find("ds2_vorkath_ranged")
    /** Authored: the cache names no magic cast anim; the second ranged one stands in. */
    val magic = find("ds2_vorkath_ranged_up")
    val acid = find("ds2_vorkath_acid")
    val spawn = find("ds2_vorkath_spawn")
}

internal object VorkathSpots : SpotanimReferences() {
    val ranged_travel = find("vorkath_ranged_travel")
    val ranged_impact = find("vorkath_ranged_impact")
    val magic_travel = find("vorkath_magic_travel")
    val magic_impact = find("vorkath_magic_impact")
    val bomb_travel = find("vorkath_area_travel")
    val rapid_travel = find("vorkath_area_small_travel")
    val acid_travel = find("vorkath_acid_travel")
    val spawn_travel = find("vorkath_spawn_travel")
}
