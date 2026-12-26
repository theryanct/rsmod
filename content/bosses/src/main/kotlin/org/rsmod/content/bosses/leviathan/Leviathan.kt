package org.rsmod.content.bosses.leviathan

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.combat.formulas.MaxHitFormulae
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.hit.modifier.PlayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.PartialPrayerHitModifier
import org.rsmod.content.bosses.toolkit.SpecialStandardHitModifier
import org.rsmod.content.bosses.toolkit.SpecialThroughPrayerHitModifier
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.get
import org.rsmod.game.proj.ProjAnim
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.proj.ProjAnimTypeList
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Leviathan's fight (specs/leviathan.toml runs its stats, arena and drops). Wiki "The Leviathan" and its
 * Strategies page:
 * - Volleys of orbs, magic (blue) 32, ranged (green) 24 and melee (orange) 50, "protection prayers will fully block
 *   these attacks". Each volley is one stage of seven ([SPEEDS], [ALL_STYLES]): 3-tick shots of magic and ranged, then
 *   2-tick, 2-tick with all three, 1-tick magic and ranged, 1-tick all three, then all three "with faster projectile
 *   time (2 ticks to react)" and "even faster (1 tick to react)" ([FAST_FLIGHTS]). It "will progress down this list ...
 *   whether you stun or not".
 * - The bite, up to 50, "only ... if the player is directly next to the pool (including diagonal tiles)"
 *   ([nextToPool]); "it interrupts the volley sequence" (it isn't one of the volley's shots).
 * - At each volley's end a roar, "up to 7 chip damage", and debris "around the arena, with one falling down on the
 *   player's location as a permanent spawn for the remainder of the fight"; moving off the tile avoids it. A boulder
 *   on a player who stays shoves them to a free tile round it first (the Smoke Blast's "random valid tile surrounding
 *   it in a 3x3"), so no one is ever left on a boulder's tile; one with no free tile round it isn't placed.
 * - A shadow spell stuns it for 15 ticks; while stunned its damage is "capped at 10", but on "the gaping wound on its
 *   backside" (the side away from the one it faced, the caster's) ranged "deals at least a minimum of ~65% of your
 *   maximum hit" and magic "will deal double damage". Then "it will immediately retaliate with one of two special
 *   attacks", the first at random, then in turn. "Damage dealt to the Leviathan is reduced by 33% for the duration of
 *   each special attack."
 * - "Stun and attack the gaping wound", or "stun and have done 25% of The Leviathan's health in damage": the volleys
 *   go back to the 2nd stage, the 3rd the next time, and so on.
 * - Lightning Barrage: "spew lightning a total of 35 times in a conal direction in front of it", "~15-20 damage", with
 *   lightning orbs on "all tiles except the ones adjacent to the pool". Smoke Blast: "debris on their location, once a
 *   tick for a total of ten ticks (ten boulders)" that stay, "up to 25 damage" on a player under one, then "an
 *   explosion within ~5 ticks", "up to 59" (the infobox: 60) unless "safely behind a boulder".
 * - At 180 hitpoints its enrage: a roar with one set of debris, the abyssal pathfinder in the north-west corner (the
 *   next clockwise if debris blocks it, the north-west if all do) walking clockwise; 2-tick shots of magic and ranged
 *   (and the bite); debris "continually ... including the permanent blocker debris". In the pathfinder's 5x5 the
 *   player's ranged hits for "a minimum of 20% of their maximum", magic doubles, and prayer blocks its orbs fully;
 *   outside it the orbs "slightly pierce prayer". "Once the Leviathan is slain, all debris on the field will be
 *   removed."
 * - Melee: none reaches it (the pool's walls hold every tile beside it); a melee hit that does (a halberd's reach)
 *   does nothing.
 * Every boulder and the pathfinder go when the fight ends: its death, and its reset when the last player leaves its
 * arena however they go (the handholds, a teleport, their death or logout; specs/leviathan.toml `reset`). A second
 * player who climbs in joins the fight under way. Estimates are the spec's `[estimates]`, each with its reason.
 * Not built: the tails round the arena; its "Your melee attacks can't reach the lure!" (the combat api has no hook
 * before the player's melee walks: the walls give the game's own "I can't reach that!"); the Lightning Barrage's skip;
 * the first roar's boulders as a hint of the first special (the first is random here); Awakened.
 */
public class LeviathanScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val locRepo: LocRepository,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val worldQueues: WorldQueueList,
    private val accuracy: AccuracyFormulae,
    private val maxHits: MaxHitFormulae,
    private val projAnimTypes: ProjAnimTypeList,
) : PluginScript() {
    /** A side of the pool, clockwise from the north. */
    public enum class Side {
        North,
        East,
        South,
        West;

        public val opposite: Side
            get() = entries[(ordinal + 2) % 4]

        public val next: Side
            get() = entries[(ordinal + 1) % 4]
    }

    /** A running special: Lightning Barrage or Smoke Blast. */
    public class Special(public val lightning: Boolean, public val target: Player, public val startAt: Int) {
        /** Its bursts so far (Lightning Barrage). */
        public var bursts: Int = 0
        /** The side its cone faces now (Lightning Barrage). */
        public var cone: Side = Side.North
        /** Boulders spat so far (Smoke Blast). */
        public var spits: Int = 0
        /** The explosion's tick, once the tenth boulder is out (Smoke Blast; -1 before). */
        public var blastAt: Int = -1
    }

    /** One Leviathan's fight, from its spawn to its death or reset. */
    public class Fight(public val npc: Npc) {
        /** The volley's stage, 0 to 6 ([SPEEDS]). */
        public var stage: Int = 0
        public var shotsLeft: Int = 0
        public var nextShotAt: Int = 0
        /** Orbs shot so far, and the last one's style (at most one a tick). */
        public var orbs: Int = 0
        public var lastOrb: HitType? = null
        /** Stuns that set the volleys back: the next one sets them back to stage [resets] + 1. */
        public var resets: Int = 0
        /** Damage dealt to it since its volleys were last set back (or its spawn). */
        public var dealtSinceReset: Int = 0
        /** The tick its stun ends (-1: not stunned). */
        public var stunnedUntil: Int = -1
        /** The side of its wound while stunned. */
        public var back: Side? = null
        /** This stun has set the volleys back already. */
        internal var stunReset: Boolean = false
        public var special: Special? = null
        /** Its next special is the Lightning Barrage (else the Smoke Blast); rolled at its spawn. */
        public var lightningNext: Boolean = true
        public var enraged: Boolean = false
        public var pathfinder: Npc? = null
        /** The pathfinder's place on [LOOP] (its south-west tile). */
        public var pathStep: Int = 0
        internal var askedStepAt: Int = -1
        public var nextDebrisAt: Int = 0
        /** The permanent boulders by tile, each a loc with its collision. */
        public val boulders: MutableMap<CoordGrid, LocInfo> = LinkedHashMap()
        public var over: Boolean = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        NpcWanderRules.holdInPlace(LeviathanNpcs.boss.id)
        NpcWanderRules.holdInPlace(LeviathanNpcs.pathfinder.id)
        // Its volleys are its turns ([step]): a hit on it starts nothing of the engine's own.
        onNpcQueue(LeviathanNpcs.boss, queues.com_retaliate_player) {}
        onEvent<BossHitOnHimEvent> { if (name == HIT_HOOK) playerHit(this) }
        BossArenas.onSpawn(KEY) { npc -> start(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight) }
        onEvent<NpcKilledEvent> { fights[npc]?.let { end(it) } }
        onEvent<GameLifecycle.StartCycle> { if (fights.isNotEmpty()) tick() }
        live = this@LeviathanScript
    }

    /* The fight */

    private fun start(npc: Npc) {
        fights.remove(npc)?.let { end(it) }
        val fight = Fight(npc)
        fight.lightningNext = random.of(2) == 0
        fight.shotsLeft = shots(0)
        fight.nextShotAt = clock() + estimate("first_shot_ticks")
        fights[npc] = fight
        npc.anim(LeviathanSeqs.spawn)
    }

    /** Its fight is over: every boulder (and its collision), the pathfinder and a running special go. */
    public fun end(fight: Fight) {
        fight.over = true
        fights.remove(fight.npc)
        fight.special = null
        clearBoulders(fight)
        fight.pathfinder?.let { if (it.isSlotAssigned) runCatching { npcRepo.del(it, Int.MAX_VALUE) } }
        fight.pathfinder = null
        if (fight.npc.isSlotAssigned) BossAttackLimits.limit(fight.npc, null)
    }

    private fun tick() {
        val now = clock()
        for (fight in fights.values.toList()) if (!fight.over) step(fight, now)
    }

    private fun step(fight: Fight, now: Int) {
        val npc = fight.npc
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        // None of its spec's attacks is the engine's to pick (the spawn clears a limit: set each tick), and its own
        // plain melee waits: its turns are all here.
        BossAttackLimits.limit(npc, emptySet())
        npc.actionDelay = maxOf(npc.actionDelay, now + HOLD_TICKS)
        val inside = inside()
        if (inside.isEmpty()) return
        val special = fight.special
        if (special != null) {
            specialTick(fight, special, inside, now)
            return
        }
        if (!fight.enraged && npc.hitpoints <= ENRAGE_AT) enrage(fight, inside, now)
        if (fight.stunnedUntil >= 0) {
            if (now < fight.stunnedUntil) return
            unstun(fight, now)
        }
        if (fight.enraged) {
            walkPathfinder(fight, now)
            if (now >= fight.nextDebrisAt) {
                fight.nextDebrisAt = now + estimate("enrage_debris_every")
                debris(fight, inside, estimate("enrage_debris"))
            }
        }
        if (now >= fight.nextShotAt) shoot(fight, inside, now)
    }

    /** Living players in its arena. */
    public fun inside(): List<Player> = players.filter { it.isSlotAssigned && it.hitpoints > 0 && spec.contains(it.coords) }

    /* Volleys */

    private fun shoot(fight: Fight, inside: List<Player>, now: Int) {
        val npc = fight.npc
        val target = inside[random.of(inside.size)]
        npc.facePlayer(target)
        fight.nextShotAt = now + speed(fight)
        if (nextToPool(target.coords)) {
            bite(fight, target)
            return
        }
        val styles = if (!fight.enraged && ALL_STYLES[fight.stage]) THREE_STYLES else TWO_STYLES
        orb(fight, target, styles[random.of(styles.size)])
        if (fight.enraged) return
        fight.shotsLeft--
        if (fight.shotsLeft <= 0) roar(fight, inside, now)
    }

    /** Its next shot's wait: the stage's, or 2 ticks in its enrage. */
    public fun speed(fight: Fight): Int = if (fight.enraged) ENRAGE_SPEED else SPEEDS[fight.stage]

    /** An orb's flight, in ticks: the last two stages are faster; the rest are the estimate's. */
    public fun flight(fight: Fight): Int =
        if (fight.enraged) estimate("flight_ticks") else FAST_FLIGHTS[fight.stage] ?: estimate("flight_ticks")

    private fun orb(fight: Fight, target: Player, style: HitType) {
        val npc = fight.npc
        val flight = flight(fight)
        fight.orbs++
        fight.lastOrb = style
        npc.anim(LeviathanSeqs.projectile)
        val spot =
            when (style) {
                HitType.Magic -> LeviathanSpots.magic
                HitType.Ranged -> LeviathanSpots.ranged
                else -> LeviathanSpots.melee
            }
        val proj = ProjAnim.fromCoordToCoord(centre(npc), target.coords, spot.id, projAnimTypes[projanims.magic_spell])
        world.projAnim(proj.copy(endTime = flight * CYCLES_PER_TICK))
        val landed =
            when (style) {
                HitType.Magic -> accuracy.rollMagicAccuracy(npc, target, random)
                HitType.Ranged -> accuracy.rollRangedAccuracy(npc, target, random)
                else -> accuracy.rollMeleeAccuracy(npc, target, MeleeAttackType.Crush, random)
            }
        val damage = if (landed) random.of(0, maxHit(style)) else 0
        // The prayer counts as it lands (the hit is queued the tick before it shows).
        val land: () -> Unit = {
            if (!fight.over && target.isSlotAssigned && target.hitpoints > 0 && spec.contains(target.coords)) {
                target.queueHit(npc, 1, style, damage, modifier = through(fight, target))
            }
        }
        if (flight <= 1) land() else worldQueues.add(flight - 1) { land() }
    }

    /** The bite: no warning, on a player beside the pool. */
    private fun bite(fight: Fight, target: Player) {
        val npc = fight.npc
        npc.anim(LeviathanSeqs.bite)
        val landed = accuracy.rollMeleeAccuracy(npc, target, MeleeAttackType.Crush, random)
        val damage = if (landed) random.of(0, BITE_MAX) else 0
        target.queueHit(npc, 1, HitType.Melee, damage, modifier = through(fight, target))
    }

    /** Its attacks against [target]: blocked fully by the right prayer, but in its enrage outside the pathfinder's aura. */
    private fun through(fight: Fight, target: Player): PlayerHitModifier =
        if (fight.enraged && !inAura(fight, target.coords)) PartialPrayerHitModifier(100 - estimate("pierce_percent"))
        else SpecialStandardHitModifier

    public fun maxHit(style: HitType): Int =
        when (style) {
            HitType.Magic -> MAGIC_MAX
            HitType.Ranged -> RANGED_MAX
            else -> MELEE_MAX
        }

    /** The volley's end: the roar, its debris, and the next stage. */
    public fun roar(fight: Fight, inside: List<Player>, now: Int) {
        fight.npc.anim(LeviathanSeqs.roar)
        for (player in inside) player.queueHit(fight.npc, 1, HitType.Typeless, random.of(0, ROAR_MAX), modifier = SpecialThroughPrayerHitModifier)
        debris(fight, inside, estimate("roar_debris"))
        fight.stage = minOf(fight.stage + 1, SPEEDS.lastIndex)
        fight.shotsLeft = shots(fight.stage)
        fight.nextShotAt = now + estimate("recover_ticks")
    }

    /** The shots of a volley of stage [stage]. */
    public fun shots(stage: Int): Int = estimate("volley_shots_${stage + 1}")

    /* Debris and boulders */

    /** One set of debris: a permanent boulder on each player's tile, and [loose] more that don't stay. */
    private fun debris(fight: Fight, inside: List<Player>, loose: Int) {
        for (player in inside) fall(fight, player.coords, permanent = true)
        repeat(loose) { freeTile(fight)?.let { fall(fight, it, permanent = false) } }
    }

    /** Debris on [tile]: its shadow now, the rock after a few ticks (up to 25 on a player on it). */
    public fun fall(fight: Fight, tile: CoordGrid, permanent: Boolean) {
        world.spotanimMap(LeviathanSpots.shadow, tile)
        worldQueues.add(estimate("debris_land_ticks")) { land(fight, tile, permanent) }
    }

    private fun land(fight: Fight, tile: CoordGrid, permanent: Boolean) {
        if (fight.over) return
        world.spotanimMap(LeviathanSpots.debris_impact, tile)
        for (player in inside()) {
            if (player.coords != tile) continue
            player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, ROCK_MAX), modifier = SpecialThroughPrayerHitModifier)
            if (permanent) shove(fight, player, tile)
        }
        if (permanent) place(fight, tile)
    }

    /** [player] off [tile] to a free tile round it (none free: they stay, and no boulder is placed). */
    private fun shove(fight: Fight, player: Player, tile: CoordGrid) {
        val free = AROUND.map { (dx, dz) -> tile.translate(dx, dz) }.filter { open(fight, it) }
        if (free.isEmpty()) return
        player.clearInteraction()
        PathingEntityCommon.telejump(player, collision, free[random.of(free.size)])
    }

    /**
     * A permanent boulder on [tile], with its collision: never on the landing by the handholds (the only way out), on
     * the pathfinder, on another boulder, or under a player.
     */
    public fun place(fight: Fight, tile: CoordGrid): Boolean {
        if (!open(fight, tile) || inside().any { it.coords == tile } || underPathfinder(fight, tile)) return false
        val loc = locRepo.add(tile, LeviathanLocs.rubble, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
        fight.boulders[tile] = loc
        return true
    }

    private fun clearBoulders(fight: Fight) {
        for (loc in fight.boulders.values) runCatching { locRepo.del(loc, Int.MAX_VALUE) }
        fight.boulders.clear()
    }

    /** A walkable arena tile without a boulder, off the pool and off the landing by the handholds. */
    private fun open(fight: Fight, tile: CoordGrid): Boolean =
        spec.contains(tile) && tile != ENTRY_LAND && tile !in fight.boulders && !inPool(tile) && collision[tile] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0

    private fun freeTile(fight: Fight, offPool: Boolean = false): CoordGrid? {
        repeat(TILE_TRIES) {
            val tile = CoordGrid(random.of(ARENA_SW.x, ARENA_NE.x), random.of(ARENA_SW.z, ARENA_NE.z), LEVEL)
            if (open(fight, tile) && (!offPool || !nextToPool(tile))) return tile
        }
        return null
    }

    /** A boulder lies between [at] and the pool (the Smoke Blast's cover). */
    public fun behindBoulder(fight: Fight, at: CoordGrid): Boolean {
        var x = at.x
        var z = at.z
        repeat(TILE_TRIES) {
            if (inPool(CoordGrid(x, z, LEVEL))) return false
            if (CoordGrid(x, z, LEVEL) in fight.boulders) return true
            x += Integer.signum(POOL_CENTRE.x - x)
            z += Integer.signum(POOL_CENTRE.z - z)
        }
        return false
    }

    /* Its stun, its wound and its specials */

    /** Its `hit_hook` (specs/leviathan.toml, with `hit_hook_raises`: its wound and the aura raise hits). */
    private fun playerHit(hit: BossHitOnHimEvent) {
        hit.answer()
        val fight = fights[hit.npc] ?: return
        if (fight.over) return
        val attacker = hit.player ?: return
        if (hit.type == HitType.Melee) {
            hit.damage = 0
            return
        }
        val now = clock()
        when {
            fight.stunnedUntil >= 0 && now < fight.stunnedUntil ->
                // Only an attack on its back ends the stun: poison, venom and recoil (typeless) are capped as any other hit.
                // "After the wound on its back is successfully hit": ranged "will always land", magic rolls as normal, and a
                // splash (a magic hit of 0: the hit carries no accuracy roll, so a successful roll of 0 reads as one)
                // leaves the stun running.
                if (fight.back != null && side(attacker.coords) == fight.back && woundHit(hit)) wound(fight, attacker, hit)
                else hit.damage = minOf(hit.damage, STUN_CAP)
            fight.special != null -> hit.damage = hit.damage * (100 - SPECIAL_REDUCTION) / 100
            fight.enraged -> if (fight.pathfinder != null && inAura(fight, attacker.coords)) boost(fight, attacker, hit, AURA_RANGED_MIN)
            SHADOW_SPELLS.any { hit.isSecondaryObj(it) } -> {
                stun(fight, attacker, now)
                hit.damage = minOf(hit.damage, STUN_CAP)
            }
        }
        fight.dealtSinceReset += hit.damage
    }

    /** A hit that strikes the wound: any ranged one, a magic one that didn't splash. */
    private fun woundHit(hit: BossHitOnHimEvent): Boolean =
        hit.type == HitType.Ranged || (hit.type == HitType.Magic && hit.damage > 0)

    /** A shadow spell from [attacker]: stunned for 15 ticks, facing them; its wound is on the far side. */
    public fun stun(fight: Fight, attacker: Player, now: Int) {
        fight.stunnedUntil = now + STUN_TICKS
        fight.back = side(attacker.coords).opposite
        fight.stunReset = false
        fight.npc.anim(LeviathanSeqs.stun)
        if (fight.dealtSinceReset * 100 >= fight.npc.baseHitpointsLvl * RESET_DAMAGE_PERCENT) setBack(fight)
    }

    /** The stun is over without a hit on its wound: the volley goes on. */
    private fun unstun(fight: Fight, now: Int) {
        fight.stunnedUntil = -1
        fight.back = null
        fight.nextShotAt = maxOf(fight.nextShotAt, now + 1)
    }

    /** A hit on its wound: the bonus, the stun's end, the volleys set back, and its special at once. */
    private fun wound(fight: Fight, attacker: Player, hit: BossHitOnHimEvent) {
        boost(fight, attacker, hit, WOUND_RANGED_MIN)
        fight.stunnedUntil = -1
        fight.back = null
        setBack(fight)
        val special = Special(fight.lightningNext, attacker, clock() + estimate("special_start_ticks"))
        fight.lightningNext = !fight.lightningNext
        fight.special = special
        worldQueues.add(1) { if (fight.special === special) startSpecial(fight, special) }
    }

    /** Ranged: at least [rangedMin]% of the attacker's max hit, landing; magic: double. */
    private fun boost(fight: Fight, attacker: Player, hit: BossHitOnHimEvent, rangedMin: Int) {
        when (hit.type) {
            HitType.Ranged -> {
                val max = maxHits.getRangedMaxHit(attacker, fight.npc, null, null, 1.0, 0)
                hit.damage = maxOf(hit.damage, (max * rangedMin + 99) / 100)
            }
            HitType.Magic -> hit.damage *= 2
            else -> Unit
        }
    }

    /** The volleys back to stage [Fight.resets] + 1 (the 2nd, then the 3rd, ...), once a stun. */
    private fun setBack(fight: Fight) {
        if (fight.stunReset) return
        fight.stunReset = true
        fight.resets++
        fight.stage = minOf(fight.resets, SPEEDS.lastIndex)
        fight.shotsLeft = shots(fight.stage)
        fight.dealtSinceReset = 0
    }

    private fun startSpecial(fight: Fight, special: Special) {
        val npc = fight.npc
        val message = if (special.lightning) LIGHTNING_MESSAGE else SMOKE_MESSAGE
        for (player in inside()) player.mes(message)
        if (special.lightning) {
            special.cone = side(special.target.coords)
            npc.anim(LeviathanSeqs.lightning_start)
        } else {
            npc.facePlayer(special.target)
            npc.anim(LeviathanSeqs.spit_start)
        }
    }

    private fun specialTick(fight: Fight, special: Special, inside: List<Player>, now: Int) {
        if (now < special.startAt) return
        if (special.lightning) lightningTick(fight, special, inside, now) else smokeTick(fight, special, inside, now)
    }

    /**
     * The barrage: [LIGHTNING_BURSTS] bursts, one every [LIGHTNING_EVERY] ticks, its cone (one side of the pool)
     * sweeping clockwise a side a burst (Estimate: the Wiki's "conal direction in front of it", with its 360 seqs);
     * orbs on tiles off the pool's edge.
     */
    private fun lightningTick(fight: Fight, special: Special, inside: List<Player>, now: Int) {
        val npc = fight.npc
        if (special.bursts >= LIGHTNING_BURSTS) {
            npc.anim(LeviathanSeqs.lightning_end)
            specialDone(fight, now)
            return
        }
        if (now == special.startAt) npc.anim(LeviathanSeqs.lightning_loop)
        val since = now - special.startAt
        if (since % LIGHTNING_EVERY == 0) {
            for (player in inside) {
                if (side(player.coords) != special.cone) continue
                world.spotanimMap(LeviathanSpots.lightning, player.coords)
                player.queueHit(npc, 1, HitType.Typeless, lightningDamage(), modifier = SpecialThroughPrayerHitModifier)
            }
            special.cone = special.cone.next
            special.bursts++
        }
        if (since % estimate("lightning_orb_every") == 0) {
            repeat(estimate("lightning_orbs")) {
                val tile = freeTile(fight, offPool = true) ?: return@repeat
                world.spotanimMap(LeviathanSpots.lightning_orb, tile)
                worldQueues.add(estimate("lightning_orb_land_ticks")) {
                    if (fight.over) return@add
                    for (player in inside()) {
                        if (player.coords == tile) player.queueHit(npc, 1, HitType.Typeless, lightningDamage(), modifier = SpecialThroughPrayerHitModifier)
                    }
                }
            }
        }
    }

    private fun lightningDamage(): Int = random.of(LIGHTNING_MIN, LIGHTNING_MAX)

    /** Ten boulders at the player, one a tick; then the explosion, which a boulder between them and it stops. */
    private fun smokeTick(fight: Fight, special: Special, inside: List<Player>, now: Int) {
        val npc = fight.npc
        if (special.spits < SMOKE_SPITS) {
            if (special.spits == 0) npc.anim(LeviathanSeqs.spit_loop)
            val target = special.target.takeIf { it in inside } ?: inside.first()
            npc.facePlayer(target)
            fall(fight, target.coords, permanent = true)
            special.spits++
            if (special.spits == SMOKE_SPITS) special.blastAt = now + SMOKE_BLAST_TICKS
            return
        }
        if (now < special.blastAt) return
        npc.anim(LeviathanSeqs.explosion)
        world.spotanimMap(LeviathanSpots.explosion, centre(npc))
        for (player in inside) {
            if (behindBoulder(fight, player.coords)) continue
            player.queueHit(npc, 1, HitType.Typeless, random.of(0, SMOKE_MAX), modifier = SpecialThroughPrayerHitModifier)
        }
        specialDone(fight, now)
    }

    private fun specialDone(fight: Fight, now: Int) {
        fight.special = null
        fight.nextShotAt = now + estimate("recover_ticks")
    }

    /* The enrage */

    private fun enrage(fight: Fight, inside: List<Player>, now: Int) {
        fight.enraged = true
        fight.stunnedUntil = -1
        fight.back = null
        fight.npc.anim(LeviathanSeqs.roar)
        debris(fight, inside, estimate("roar_debris"))
        spawnPathfinder(fight)
        fight.nextDebrisAt = now + estimate("enrage_debris_every")
        fight.nextShotAt = now + ENRAGE_SPEED
    }

    /** The first corner clockwise from the north-west whose 3x3 has no boulder; the north-west if each has one. */
    public fun pathfinderCorner(fight: Fight): CoordGrid = CORNERS.firstOrNull { c -> footprint(c).none { it in fight.boulders } } ?: CORNERS.first()

    private fun spawnPathfinder(fight: Fight) {
        val corner = pathfinderCorner(fight)
        val npc = Npc(npcTypes[LeviathanNpcs.pathfinder], corner)
        npcRepo.add(npc, Int.MAX_VALUE)
        npc.spotanim(LeviathanSpots.pathfinder_spawn)
        fight.pathfinder = npc
        fight.pathStep = LOOP.indexOf(corner)
    }

    /**
     * A tile a tick along [LOOP], clockwise. It walks; a step its walk doesn't make (a boulder on its way) it makes
     * anyway: it passes the debris rather than stop for good (Estimate: the Wiki says only that it walks clockwise).
     */
    private fun walkPathfinder(fight: Fight, now: Int) {
        val npc = fight.pathfinder?.takeIf { it.isSlotAssigned } ?: return
        val next = LOOP[(fight.pathStep + 1) % LOOP.size]
        if (npc.coords == next) {
            fight.pathStep = (fight.pathStep + 1) % LOOP.size
            fight.askedStepAt = -1
        } else if (fight.askedStepAt >= 0 && now - fight.askedStepAt >= STEP_WAIT_TICKS) {
            PathingEntityCommon.telejump(npc, collision, next)
            fight.pathStep = (fight.pathStep + 1) % LOOP.size
            fight.askedStepAt = -1
            return
        }
        if (fight.askedStepAt < 0) {
            npc.walk(LOOP[(fight.pathStep + 1) % LOOP.size])
            fight.askedStepAt = now
        }
    }

    /** [at] is in the pathfinder's 5x5 aura (its 3x3 and a tile round it). */
    public fun inAura(fight: Fight, at: CoordGrid): Boolean {
        val sw = fight.pathfinder?.takeIf { it.isSlotAssigned }?.coords ?: return false
        return at.level == sw.level && at.x in sw.x - AURA_BORDER..sw.x + PATHFINDER_SIZE - 1 + AURA_BORDER &&
            at.z in sw.z - AURA_BORDER..sw.z + PATHFINDER_SIZE - 1 + AURA_BORDER
    }

    private fun underPathfinder(fight: Fight, tile: CoordGrid): Boolean {
        val sw = fight.pathfinder?.takeIf { it.isSlotAssigned }?.coords ?: return false
        return tile in footprint(sw)
    }

    private fun clock(): Int = mapClock.cycle

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    public fun fights(): List<Fight> = fights.values.toList()

    public companion object {
        public const val KEY: String = "leviathan"
        /** Its hit_hook (specs/leviathan.toml). */
        public const val HIT_HOOK: String = "leviathan_hits"
        public const val LEVEL: Int = 0

        /** Wiki max hits: the orbs, the bite, the roar's chip, debris, the Smoke Blast (the infobox's 60). */
        public const val MAGIC_MAX: Int = 32
        public const val RANGED_MAX: Int = 24
        public const val MELEE_MAX: Int = 50
        public const val BITE_MAX: Int = 50
        public const val ROAR_MAX: Int = 7
        public const val ROCK_MAX: Int = 25
        public const val SMOKE_MAX: Int = 60
        public const val SMOKE_SPITS: Int = 10
        /** Wiki: "an explosion within ~5 ticks" of the tenth boulder. */
        public const val SMOKE_BLAST_TICKS: Int = 5
        /** Wiki: "lightning a total of 35 times ... every ~2-3 ticks", "~15-20 damage". */
        public const val LIGHTNING_BURSTS: Int = 35
        public const val LIGHTNING_EVERY: Int = 2
        public const val LIGHTNING_MIN: Int = 15
        public const val LIGHTNING_MAX: Int = 20

        /** Wiki: the stun, its cap, the wound's ranged minimum, the specials' reduction, the set-back's 25%. */
        public const val STUN_TICKS: Int = 15
        public const val STUN_CAP: Int = 10
        public const val WOUND_RANGED_MIN: Int = 65
        public const val SPECIAL_REDUCTION: Int = 33
        public const val RESET_DAMAGE_PERCENT: Int = 25

        /** Wiki: its enrage at 180 hitpoints, its 2-tick shots then, the aura's ranged minimum. */
        public const val ENRAGE_AT: Int = 180
        public const val ENRAGE_SPEED: Int = 2
        public const val AURA_RANGED_MIN: Int = 20

        /** Wiki: each stage's shot speed, and whether it throws all three styles (else magic and ranged). */
        public val SPEEDS: List<Int> = listOf(3, 2, 2, 1, 1, 1, 1)
        public val ALL_STYLES: List<Boolean> = listOf(false, false, true, false, true, true, true)
        /** Wiki: the 6th stage's "2 ticks to react" and the 7th's "1 tick"; the rest fly the estimate's. */
        public val FAST_FLIGHTS: List<Int?> = listOf(null, null, null, null, null, 2, 1)

        private val THREE_STYLES = listOf(HitType.Magic, HitType.Ranged, HitType.Melee)
        private val TWO_STYLES = listOf(HitType.Magic, HitType.Ranged)
        private val SHADOW_SPELLS = listOf(objs.spell_shadow_rush, objs.spell_shadow_burst, objs.spell_shadow_blitz, objs.spell_shadow_barrage)

        public const val LIGHTNING_MESSAGE: String = "The Leviathan charges up a lightning attack..."
        public const val SMOKE_MESSAGE: String = "The Leviathan begins to spit out debris..."

        /** The arena box (the spec's) and the landing by the handholds (the spec's entry `land`). */
        public val ARENA_SW: CoordGrid = CoordGrid(2070, 6362, LEVEL)
        public val ARENA_NE: CoordGrid = CoordGrid(2092, 6383, LEVEL)
        public val ENTRY_LAND: CoordGrid = CoordGrid(2071, 6368, LEVEL)

        /** The pool's walls on the real map (LeviathanRouteTest): 2077-2085 x 6369-6375, and 2078-2084 on 6368 and 6376. */
        public fun inPool(c: CoordGrid): Boolean =
            c.level == LEVEL && ((c.x in 2077..2085 && c.z in 6369..6375) || (c.x in 2078..2084 && (c.z == 6368 || c.z == 6376)))

        /** A tile beside the pool, diagonals too: the bite's. */
        public fun nextToPool(c: CoordGrid): Boolean = !inPool(c) && AROUND.any { (dx, dz) -> inPool(c.translate(dx, dz)) }

        public val POOL_CENTRE: CoordGrid = CoordGrid(2081, 6372, LEVEL)

        /** The side of the pool [c] is on (by the larger of its two distances from the middle; a tie is north or south). */
        public fun side(c: CoordGrid): Side {
            val dx = c.x - POOL_CENTRE.x
            val dz = c.z - POOL_CENTRE.z
            return if (kotlin.math.abs(dx) > kotlin.math.abs(dz)) (if (dx > 0) Side.East else Side.West)
            else if (dz > 0) Side.North else Side.South
        }

        public const val PATHFINDER_SIZE: Int = 3
        private const val AURA_BORDER = 1

        /** The pathfinder's corners (its south-west tile), clockwise from the north-west (LeviathanRouteTest). */
        public val CORNERS: List<CoordGrid> =
            listOf(CoordGrid(2074, 6377, LEVEL), CoordGrid(2086, 6377, LEVEL), CoordGrid(2086, 6366, LEVEL), CoordGrid(2074, 6366, LEVEL))

        /**
         * Its clockwise loop, a tile a step: east along the north, south down the east, west along the south (on 6365:
         * the pool's 6368 row is in the way of 6366), north up the west. Every 3x3 on it is walkable (LeviathanRouteTest).
         */
        public val LOOP: List<CoordGrid> = loop(listOf(CORNERS[0], CORNERS[1], CORNERS[2], CoordGrid(2086, 6365, LEVEL), CoordGrid(2074, 6365, LEVEL), CORNERS[3]))

        private fun loop(points: List<CoordGrid>): List<CoordGrid> {
            val out = ArrayList<CoordGrid>()
            for (i in points.indices) {
                val from = points[i]
                val to = points[(i + 1) % points.size]
                var x = from.x
                var z = from.z
                while (x != to.x || z != to.z) {
                    out += CoordGrid(x, z, LEVEL)
                    x += Integer.signum(to.x - x)
                    z += Integer.signum(to.z - z)
                }
            }
            return out
        }

        public fun footprint(sw: CoordGrid): List<CoordGrid> =
            (0 until PATHFINDER_SIZE).flatMap { dx -> (0 until PATHFINDER_SIZE).map { dz -> sw.translate(dx, dz) } }

        private val AROUND = listOf(-1 to -1, -1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to -1, 1 to 0, 1 to 1)

        /** Its 7x7's middle tile, where its orbs start. */
        public fun centre(npc: Npc): CoordGrid = npc.coords.translate(3, 3)

        private const val CYCLES_PER_TICK = 30
        private const val HOLD_TICKS = 2
        private const val TILE_TRIES = 40
        /** A pathfinder step its walk hasn't made in this many ticks is made by a jump. */
        private const val STEP_WAIT_TICKS = 2

        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.load(KEY).estimates }

        public fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()

        /** The running script (tests). */
        public var live: LeviathanScript? = null
            internal set
    }
}

internal object LeviathanNpcs : NpcReferences() {
    val boss = find("leviathan")
    val pathfinder = find("leviathan_buff_npc")
}

internal object LeviathanLocs : LocReferences() {
    val rubble = find("leviathan_rubble")
}

internal object LeviathanSeqs : SeqReferences() {
    val spawn = find("npc_leviathan_01_spawn")
    val projectile = find("npc_leviathan_01_projectile_single_01")
    val bite = find("npc_leviathan_01_melee_01")
    val roar = find("npc_leviathan_01_stun_01")
    val stun = find("npc_leviathan_01_stun_idle")
    val lightning_start = find("npc_leviathan_01_360_start")
    val lightning_loop = find("npc_leviathan_01_360_loop")
    val lightning_end = find("npc_leviathan_01_360_end")
    val spit_start = find("npc_leviathan_01_spit_start")
    val spit_loop = find("npc_leviathan_01_spit_loop")
    val explosion = find("npc_leviathan_01_explosion_start")
}

internal object LeviathanSpots : SpotanimReferences() {
    val magic: SpotanimType = find("vfx_leviathan_01_projectile_magic_01")
    val ranged: SpotanimType = find("vfx_leviathan_01_projectile_ranged_01")
    val melee: SpotanimType = find("vfx_leviathan_01_projectile_melee_01")
    val shadow = find("gargboss_debris_shadow_90")
    val debris_impact = find("projanim_brain_01_impact_01")
    val lightning = find("vfx_leviathan_360_lightning")
    val lightning_orb = find("dt2_leviathan_bomb01")
    val explosion = find("spotanim_leviathan_explode_02")
    val pathfinder_spawn = find("leviathan_buff_spawn")
}
