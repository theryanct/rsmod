package org.rsmod.content.bosses.hydra

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.NpcRespawnedEvent
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.spam
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.util.Bounds
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Alchemical Hydra's own parts (specs/alchemical_hydra.toml runs his stats, phases, attacks, arena and drops).
 * Wiki "Alchemical Hydra" and "Alchemical Hydra/Strategies":
 * - `hydra_phase` (each [[phases]] start): a head falls off. He shows the transition npc, then the next form, and
 *   doesn't attack meanwhile; his attack count starts again, he is shielded again (not enraged).
 * - His attacks, by [BossAttackLimits] (one attack named at a time): three basic attacks of a style, then the other;
 *   the phase's special on its 4th attack and after every nine more ("on the fourth attack and every ninth attack
 *   afterwards", enraged; the Wiki gives no other count for phases 1-3, so the same). Enraged: the style every attack,
 *   starting with the opposite of his last. "The Hydra will begin the fight with either combat style": a random one.
 * - The vents (phases 1-3): until the vent of the colour that beats his sprays him, he takes [SHIELD_KEEPS] of
 *   [SHIELD_OF] of the damage ("reduces incoming damage by 75%"); any other vent empowers him (the *_empowered attacks,
 *   the infobox's empowered max hits) until the right one sprays him. The Wiki gives no vent timing: the fork's
 *   (recorded) every [VENT_EVERY] ticks of the map clock, judged [VENT_JUDGED] ticks into it, off at [VENT_OFF].
 * - His walk: "lured over" the vents (Strategies: stand beside the vat behind the vent and he comes onto it). He
 *   walks toward his target until within [APPROACH] tiles of his 6x6, and attacks from there (NpcApRanges; his type's
 *   reach 10 stays, for his leash). The Wiki gives no number: the fork's CLOSE_IN (recorded).
 * - His death: only the enraged form dies; any other at 0 waits at 1 hitpoint for its change.
 * The specials (`hydra_poison`, `hydra_lightning`, `hydra_fire`) are [HydraSpecials].
 */
public class AlchemicalHydraScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcTypes: NpcTypeList,
    private val worldQueues: WorldQueueList,
    private val world: WorldRepository,
    private val locRepo: LocRepository,
    private val npcDeath: NpcDeath,
    private val specials: HydraSpecials,
    private val lines: RayCastValidator,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val routes = RouteFinding(collision)


    /** One fight: his phase, his style and counts, his shield. */
    public class Fight {
        public var phase: Int = 0
        public var style: HitType = HitType.Ranged
        /** Basic attacks of [style] since the last switch. */
        public var inStyle: Int = 0
        /** Attacks of this phase, the special included. */
        public var attacks: Int = 0
        public var shielded: Boolean = true
        public var empowered: Boolean = false
        public var changing: Boolean = false
        /** The map clock of the last counted attack (two heads publish two hits of one attack). */
        internal var countedAt: Int = -1
        /** Ticks he has stood with a target he can't hit from there. */
        internal var blind: Int = 0
        /** Where he walks, out of his fight, to hit his target again; null when he isn't. */
        internal var reposition: Reposition? = null
    }

    /** A walk to [to], from where he can hit [target]. */
    internal class Reposition(val to: CoordGrid, val target: Player) {
        var still: Int = 0
        var last: CoordGrid? = null
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    override fun ScriptContext.startup() {
        onEvent<NpcStateEvents.Create> { if (isHydra(npc)) end(npc) }
        onEvent<NpcRespawnedEvent> { if (isHydra(npc)) end(npc) }
        BossArenas.onReset(KEY) { fights.keys.toList().forEach { reset(it) } }
        for (type in HydraNpcs.all) onAiTimer(type) { tick(npc) }
        for (type in HydraNpcs.shielded) onModifyNpcHit(type) { playerHit(npc, hit) }
        onEvent<NpcAttackHitEvent> { if (isHydra(npc)) attacked(npc, type) }
        onEvent<BossHookEvent> {
            if (!isHydra(npc)) return@onEvent
            when (name) {
                PHASE_HOOK -> phase(npc)
                in SPECIAL_HOOKS -> special(npc, target, name)
                else -> return@onEvent
            }
            answer()
        }
        onNpcQueue(HydraNpcs.enraged, queues.death) { die() }
        for (type in HydraNpcs.notDying) onNpcQueue(type, queues.death) { holdOn() }
        onEvent<NpcKilledEvent> { if (isHydra(npc)) end(npc) }
        live = this@AlchemicalHydraScript
    }

    private fun isHydra(npc: Npc): Boolean = npc.type.internalName == MAIN

    private fun fight(npc: Npc): Fight =
        fights.getOrPut(npc) {
            npc.aiTimer(1)
            NpcApRanges[npc] = APPROACH
            Fight().also { it.style = if (random.of(2) == 0) HitType.Ranged else HitType.Magic }
        }

    /* Phases */

    /** The phase his hitpoints put him in (as the engine's: the last threshold they are below). */
    private fun phaseByHp(npc: Npc): Int {
        val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
        return THRESHOLDS.indexOfLast { it != null && percent < it }.coerceAtLeast(0)
    }

    private fun phase(npc: Npc) {
        val known = fights[npc]
        val fight = fight(npc)
        val now = phaseByHp(npc)
        if (known == null || now <= fight.phase) {
            // His first phase (a fresh fight), or healed back: nothing falls off.
            fight.phase = maxOf(fight.phase, now)
            nameNext(npc, fight)
            return
        }
        change(npc, fight, now)
    }

    /** A head falls off: the transition npc for [TRANSITION_TICKS], then the form of phase [to]. */
    private fun change(npc: Npc, fight: Fight, to: Int) {
        val from = fight.phase
        fight.phase = to
        fight.attacks = 0
        fight.inStyle = 0
        fight.shielded = to < ENRAGED
        fight.empowered = false
        fight.changing = true
        if (to == ENRAGED) fight.style = other(fight.style)
        specials.phaseChanged(npc)
        val ticks = TRANSITION_TICKS[from]
        npc.transmog(npcTypes[HydraNpcs.transitions[from]], Int.MAX_VALUE)
        npc.anim(HydraSeqs.headFalls[from])
        npc.abortRoute()
        npc.actionDelay = npc.currentMapClock + ticks + if (to == ENRAGED) FIRST_ENRAGED_ATTACK else FIRST_ATTACK
        nameNext(npc, fight)
        worldQueues.add(ticks) {
            if (fights[npc] !== fight || !npc.isSlotAssigned) return@add
            // A hit that took him to 0 during the change: he never dies before the enraged form (holdOn), so he waits at 1
            // and the change goes on. Giving up here left him as the transition npc, which never dies, for good.
            if (npc.hitpoints <= 0) npc.hitpoints = 1
            npc.transmog(npcTypes[HydraNpcs.forms[to]], Int.MAX_VALUE)
            npc.anim(HydraSeqs.rises[to - 1])
            fight.changing = false
            if (to == ENRAGED) inside().forEach { it.spam(ENRAGED_MESSAGE) }
            // Without a target (dropped at 0 hitpoints) he picks up the nearest player in his chamber again.
            if (npc.interaction == null) {
                inside().minByOrNull { npc.coords.chebyshevDistance(it.coords) }?.let { npc.opPlayer2(it, aiInteractions) }
            }
        }
    }

    /* His attacks */

    /** A basic attack of his (each head's hit is one event: one attack a tick). */
    private fun attacked(npc: Npc, type: HitType) {
        if (type != HitType.Ranged && type != HitType.Magic) return
        val fight = fights[npc] ?: return
        if (fight.countedAt == npc.currentMapClock) return
        fight.countedAt = npc.currentMapClock
        HydraAttackSeqs.of(npc)?.let { npc.anim(if (type == HitType.Magic) it.magic else it.ranged) }
        fight.attacks++
        fight.inStyle++
        val switchAfter = if (fight.phase == ENRAGED) 1 else STYLE_ATTACKS
        if (fight.inStyle >= switchAfter) {
            fight.style = other(fight.style)
            fight.inStyle = 0
            if (fight.phase < ENRAGED) npc.anim(HydraSeqs.sway[fight.phase], delay = SWAY_DELAY)
        }
        nameNext(npc, fight)
    }

    private fun special(npc: Npc, target: Player, name: String) {
        val fight = fights[npc] ?: return
        fight.countedAt = npc.currentMapClock
        HydraAttackSeqs.of(npc)?.let { npc.anim(it.special) }
        fight.attacks++
        nameNext(npc, fight)
        specials.run(npc, target, name, fight.phase)
    }

    /** The attack he makes next: the phase's special when due, else his style's (empowered or not). */
    private fun nameNext(npc: Npc, fight: Fight) {
        BossAttackLimits.limit(npc, setOf(next(fight)))
    }

    private fun other(style: HitType): HitType = if (style == HitType.Ranged) HitType.Magic else HitType.Ranged

    /* The vents and his shield */

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (npc.hitpoints <= 0 || !npc.isSlotAssigned) return
        // The Wiki (Alchemical_Hydra.wiki: "When the Alchemical Hydra reaches or falls below 75%, 50%, and 25% ... it will
        // lose one of its heads"): at the threshold, shielded or not, with or without a target. The boss engine's phase
        // hook runs only when he attacks, so a hydra that lost his target at 0 (held at 1) never changed (51758130369).
        if (!fight.changing && phaseByHp(npc) > fight.phase) phase(npc)
        when (Math.floorMod(npc.currentMapClock, VENT_EVERY)) {
            0 -> animateVents(HydraSeqs.geyser)
            VENT_OFF -> animateVents(HydraSeqs.geyserOff)
            VENT_JUDGED -> if (!fight.changing && fight.phase < ENRAGED) judgeVents(npc, fight)
        }
        specials.tick(npc)
        reach(npc, fight)
    }

    /* His reach (12-25, probe 51752126889) */

    /**
     * He can't hit his target from where he stands (no line from them to his 6x6, or too far): he keeps moving until he
     * can, whatever the distance. The engine's chase stops at [APPROACH] tiles with or without a line, and steps
     * straight at the target, so a player on 1361,10279 (his 6x6 at 1362,10272) had a boss that never attacked again,
     * for good. He walks out of his fight (no mode, as for his fire special) to the nearest spot he can hit from, then
     * picks the target up again; stopped on the way for [STUCK_TICKS], he picks them up where he is.
     */
    private fun reach(npc: Npc, fight: Fight) {
        if (fight.changing || specials.firing(npc)) {
            fight.blind = 0
            fight.reposition = null
            return
        }
        fight.reposition?.let { trip ->
            if (npc.coords == trip.last) trip.still++ else trip.still = 0
            trip.last = npc.coords
            val target = trip.target
            val on = target.isSlotAssigned && inChamber(target.coords)
            if (on && npc.coords != trip.to && !canHit(npc.coords, target.coords) && trip.still < STUCK_TICKS) {
                npc.noneMode()
                npc.walk(trip.to)   // each tick, at his full pace (Scurrius' walk)
                return
            }
            fight.reposition = null
            fight.blind = 0
            if (on) npc.opPlayer2(target, aiInteractions)
            return
        }
        val target = (npc.interaction as? InteractionPlayer)?.target
        if (target == null || !inChamber(target.coords) || npc.hasMovedPreviousCycle || canHit(npc.coords, target.coords)) {
            fight.blind = 0
            return
        }
        if (++fight.blind < BLIND_TICKS) return
        val to = spotFor(npc.coords, target.coords) ?: return
        fight.reposition = Reposition(to, target)
        npc.noneMode()
        npc.walk(to)
    }

    /** His attack reaches [target] from [sw]: within [APPROACH] of his 6x6 and a line from them to it (the engine's). */
    public fun canHit(sw: CoordGrid, target: CoordGrid): Boolean =
        sw.level == target.level &&
            Bounds(sw, SIZE, SIZE).isWithinDistance(Bounds(target, 1, 1), APPROACH) &&
            !under(sw, target) &&
            lines.hasLineOfSight(target, sw, destWidth = SIZE, destLength = SIZE, extraFlag = CollisionFlag.BLOCK_PLAYERS)

    /** The nearest south-west tile, his 6x6 all in the chamber and on open floor, from which he can hit [target]. */
    public fun spotFor(from: CoordGrid, target: CoordGrid): CoordGrid? {
        val spots = ArrayList<CoordGrid>()
        for (x in MIN_X..MAX_X - SIZE + 1) {
            for (z in MIN_Z..MAX_Z - SIZE + 1) {
                val sw = CoordGrid(x, z, from.level)
                if (open(sw) && canHit(sw, target)) spots += sw
            }
        }
        spots.sortBy { maxOf(kotlin.math.abs(it.x - from.x), kotlin.math.abs(it.z - from.z)) }
        // Nearest first; only one he can walk to (a 6x6 route on the map, walls and locs counted).
        return spots.firstOrNull { it == from || walkable(from, it) }
    }

    /** His 6x6 can walk from [from] to [to] (the route finder, no move-near). */
    public fun walkable(from: CoordGrid, to: CoordGrid): Boolean =
        routes.findRoute(from.level, from.x, from.z, to.x, to.z, srcSize = SIZE, moveNear = false).success

    /** Tests: the tiles of his 6x6 at [sw] with a loc's collision flag. */
    public fun locTilesUnder(sw: CoordGrid): List<CoordGrid> =
        (0 until SIZE).flatMap { dx -> (0 until SIZE).map { dz -> sw.translate(dx, dz) } }
            .filter { collision[it.x, it.z, it.level] and CollisionFlag.LOC != 0 }

    /** Tests: every tile with a collision flag in the box from [target] to his 6x6 at [sw], for a failure's message. */
    public fun flagsBetween(sw: CoordGrid, target: CoordGrid): String {
        val xs = minOf(sw.x, target.x)..maxOf(sw.x + SIZE - 1, target.x)
        val zs = minOf(sw.z, target.z)..maxOf(sw.z + SIZE - 1, target.z)
        val set = xs.flatMap { x -> zs.map { z -> Triple(x, z, collision[x, z, sw.level]) } }.filter { it.third != 0 }
        return "canHit=${canHit(sw, target)} flags: " + set.joinToString(" ") { "${it.first},${it.second}=0x${Integer.toHexString(it.third)}" }
    }

    /** Tests (the real map): the chamber's tiles a player can stand on, and those from which no spot of his he can walk
     *  to from [from] (his spawn) can hit them. */
    public fun sweep(from: CoordGrid, door: CoordGrid): Sweep {
        val open = (MIN_X..MAX_X).flatMap { x -> (MIN_Z..MAX_Z).map { z -> CoordGrid(x, z, from.level) } }
            .filter { collision[it.x, it.z, it.level] and FLOOR_TAKEN == 0 }
        // Only what a player walks to from his door (the route finder, walls counted): the box's rim lies outside them.
        val (reached, outside) = open.partition { it == door || routes.findRoute(door.level, door.x, door.z, it.x, it.z, moveNear = false).success }
        return Sweep(reached.size, outside, reached.filter { spotFor(from, it) == null }, reached.count { !canHit(from, it) })
    }

    /** [reached]: tiles a player walks to from his door; [outside]: open tiles of the box no player reaches; [dead]:
     *  reached tiles with no spot he can walk to and hit from; [notFromSpawn]: reached tiles he can't hit from his spawn. */
    public class Sweep(public val reached: Int, public val outside: List<CoordGrid>, public val dead: List<CoordGrid>, public val notFromSpawn: Int)

    private fun open(sw: CoordGrid): Boolean =
        (0 until SIZE).all { dx ->
            (0 until SIZE).all { dz -> collision[sw.x + dx, sw.z + dz, sw.level] and FLOOR_TAKEN == 0 }
        }

    private fun animateVents(seq: org.rsmod.game.type.seq.SeqType) {
        for ((type, at) in VENTS) {
            val loc = locRepo.findExact(at, type) ?: continue
            world.locAnim(loc, seq)
        }
    }

    /** A vent under his 6x6: the right one takes his shield (once a phase); any other empowers him. */
    private fun judgeVents(npc: Npc, fight: Fight) {
        for ((index, vent) in VENTS.withIndex()) {
            if (!under(npc.coords, vent.second)) continue
            if (index == fight.phase) {
                if (!fight.shielded) continue
                fight.shielded = false
                fight.empowered = false
                npc.say(ROAR)
                inside().forEach { it.spam(WEAKENED) }
            } else {
                fight.empowered = true
                inside().forEach { it.spam(EMPOWERED) }
            }
            nameNext(npc, fight)
        }
    }

    private fun playerHit(npc: Npc, hit: HitBuilder) {
        val fight = fights[npc] ?: return
        if (!hit.isFromPlayer || !fight.shielded || fight.phase >= ENRAGED) return
        hit.damage = shieldedDamage(hit.damage)
    }

    private fun inside(): List<Player> = players.filter { inChamber(it.coords) }

    /* His death */

    private suspend fun StandardNpcAccess.die() {
        anim(HydraSeqs.lastHead)
        delay(DEATH_START_TICKS)
        npc.transmog(npcTypes[HydraNpcs.dead], Int.MAX_VALUE)
        anim(HydraSeqs.death)
        delay(DEATH_TICKS)
        // NpcDeath plays his type's death_anim (hydraboss has none of his own rig): his own death has played.
        animProtect(true)
        npcDeath.deathWithDrops(this, HydraDropsScript.dropTile(npc.coords))
        animProtect(false)
        npc.resetTransmog()
        fights.remove(npc)
        specials.end(npc)
    }

    /** Forms 1-3 never die: at 0 he waits at 1 for his change (a hit that big skips the phases between). */
    private fun StandardNpcAccess.holdOn() {
        if (npc.hitpoints <= 0) npc.hitpoints = 1
    }

    private fun reset(npc: Npc) {
        end(npc)
        if (npc.transmog != null) npc.resetTransmog()
    }

    private fun end(npc: Npc) {
        fights.remove(npc)
        NpcApRanges.clear(npc)
        specials.end(npc)
        BossAttackLimits.limit(npc, null)
    }

    /** Tests: his fight. */
    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /** Tests: his fight begun (as his first phase's start does). */
    public fun startFight(npc: Npc): Fight = fight(npc)

    /** Tests: his specials. */
    public fun specials(): HydraSpecials = specials

    /** Tests: one vent judgement now (the map clock's [VENT_JUDGED] tick does it in a fight). */
    public fun judgeVentsNow(npc: Npc) {
        val fight = fights[npc] ?: return
        judgeVents(npc, fight)
    }

    public companion object {
        /** Tests: the script the game booted. */
        @Volatile public var live: AlchemicalHydraScript? = null
        public const val KEY: String = "alchemical_hydra"
        public const val MAIN: String = "hydraboss"
        public const val PHASE_HOOK: String = "hydra_phase"
        public val SPECIAL_HOOKS: Set<String> = setOf("hydra_poison", "hydra_lightning", "hydra_fire")
        public const val ENRAGED: Int = 3

        /** The [[phases]] thresholds (his first phase has none). */
        private val THRESHOLDS: List<Int?> by lazy {
            BossSpecLoader.loadAll().first { it.key == KEY }.phases.map { (it["below_hp_percent"] as? Number)?.toInt() }
        }

        private val PREFIX = listOf("serpentine", "electric", "flame", "enraged")
        private val SPECIAL = listOf("serpentine_poison", "electric_lightning", "flame_fire", "enraged_poison")

        /** "three auto-attacks before performing a special attack" ... "every ninth attack afterwards". */
        public const val SPECIAL_FIRST: Int = 3
        public const val SPECIAL_EVERY: Int = 10
        public const val STYLE_ATTACKS: Int = 3

        /** The attack after [fight]'s count so far (pure: tests). */
        public fun next(fight: Fight): String {
            val n = fight.attacks
            if (n == SPECIAL_FIRST || (n > SPECIAL_FIRST && (n - SPECIAL_FIRST) % SPECIAL_EVERY == 0)) return SPECIAL[fight.phase]
            val style = if (fight.style == HitType.Ranged) "ranged" else "magic"
            val empowered = if (fight.empowered && fight.phase < ENRAGED) "_empowered" else ""
            return "${PREFIX[fight.phase]}_$style$empowered"
        }

        /** "reduces incoming damage by 75%". */
        public const val SHIELD_KEEPS: Int = 1
        public const val SHIELD_OF: Int = 4

        public fun shieldedDamage(damage: Int): Int = damage * SHIELD_KEEPS / SHIELD_OF

        /** The fork's (recorded): a head falls off over 2, 1 and 2 ticks; his first attack 6 (enraged 4) ticks later. */
        private val TRANSITION_TICKS = listOf(2, 1, 2)
        private const val FIRST_ATTACK = 6
        private const val FIRST_ENRAGED_ATTACK = 4
        /** The fork's: the heads sway 3 ticks after the third attack of a style. */
        private const val SWAY_DELAY = 3
        /** The fork's: his last head falls (3 ticks), then the dead hydra's death (7). */
        private const val DEATH_START_TICKS = 3
        private const val DEATH_TICKS = 7

        /** The fork's CLOSE_IN (recorded): he walks until his 6x6 is this close to his target. */
        public const val APPROACH: Int = 4
        /** Standing this long unable to hit his target, he walks to a spot he can (no Wiki or fork number: soon). */
        public const val BLIND_TICKS: Int = 2
        /** Stopped this long on that walk (a player in the way), he picks the target up where he is. */
        public const val STUCK_TICKS: Int = 3
        /** A tile his 6x6 can't cover: a wall's floor, a loc, a blocked floor (players and npcs may step aside). */
        private const val FLOOR_TAKEN: Int = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.GROUND_DECOR

        public const val VENT_EVERY: Int = 8
        public const val VENT_JUDGED: Int = 2
        public const val VENT_OFF: Int = 5

        /** The chamber (the spec's arena). */
        private const val MIN_X = 1356
        private const val MAX_X = 1379
        private const val MIN_Z = 10251
        private const val MAX_Z = 10279

        public fun inChamber(c: CoordGrid): Boolean = c.level == 0 && c.x in MIN_X..MAX_X && c.z in MIN_Z..MAX_Z

        /** The vent that beats each phase's form, by phase (Strategies' table): red SE, green NE, blue NW. */
        public val VENT_TILES: List<CoordGrid> =
            listOf(CoordGrid(1371, 10263, 0), CoordGrid(1371, 10272, 0), CoordGrid(1362, 10272, 0))

        private val VENTS: List<Pair<LocType, CoordGrid>> by lazy { HydraLocs.vents.zip(VENT_TILES) }

        private const val SIZE = 6

        /** Whether [tile] is under his 6x6 at [sw]. */
        public fun under(sw: CoordGrid, tile: CoordGrid): Boolean =
            tile.level == sw.level && tile.x in sw.x until sw.x + SIZE && tile.z in sw.z until sw.z + SIZE

        public const val ROAR: String = "Roaaaaaaaaaaar!"
        public const val WEAKENED: String = "The chemicals neutralise the Alchemical Hydra's defences!"
        public const val EMPOWERED: String = "The chemicals are absorbed by the Alchemical Hydra, empowering it further!"
        public const val ENRAGED_MESSAGE: String = "The Alchemical Hydra becomes enraged!"
    }
}

internal object HydraNpcs : NpcReferences() {
    val serpentine = find("hydraboss")
    val electric = find("hydraboss_4")
    val flame = find("hydraboss_3")
    val enraged = find("hydraboss_2")
    val p1 = find("hydraboss_p1_transition")
    val p2 = find("hydraboss_p2_transition")
    val p3 = find("hydraboss_p3_transition")
    val dead = find("hydraboss_finaldeath")
    val forms = listOf(serpentine, electric, flame, enraged)
    val transitions = listOf(p1, p2, p3)
    val shielded = listOf(serpentine, electric, flame)
    val notDying = listOf(serpentine, electric, flame, p1, p2, p3)
    val all = forms + transitions + dead
}

/**
 * His later forms and the transitions between them get his first form's reach (npc_hybrid.tsv: hydraboss 10). The
 * cache gives them none, so the default 1 made each a melee npc with a reach of 7 + 1 from his spawn: a player 9
 * tiles off (inside his chamber) made him flee when hit, not attack, and he never attacked again (CI 51250724987).
 * Here, not in npc_hybrid.tsv: that file is read by api combat-scripts, so a row there picks 51 test classes; this
 * one picks the bosses' own.
 */
internal object HydraFormsEditor : NpcEditor() {
    /** npc_hybrid.tsv's hydraboss row; AlchemicalHydraFightTest checks that every form has the same. */
    private const val REACH = 10

    init {
        for (form in HydraNpcs.forms.drop(1) + HydraNpcs.transitions) {
            edit(form) { attackRange = REACH }
        }
    }
}

internal object HydraSeqs : SeqReferences() {
    /** On the transition npc: the head falls (out of phases 1-3). */
    val headFalls = listOf(find("hydra_stage_1_death"), find("hydra_stage_2_death"), find("hydra_stage_3_death"))
    /** The next form rises (into phases 2-4). */
    val rises = listOf(find("hydra_stage_2_spawn"), find("hydra_stage_3_spawn"), find("hydra_stage_4_spawn"))
    val sway = listOf(find("hydra_stage_1_switch_attack"), find("hydra_stage_2_switch_attack"), find("hydra_stage_3_switch_attack"))
    val lastHead = find("hydra_stage_4_death")
    val death = find("hydra_death")
    val geyser = find("hydra_geyser")
    val geyserOff = find("hydra_geyser_off")
}

/**
 * His attack anims, one row a form (his visible type), each on that form's own rig (AlchemicalHydraAnimRigsTest): every
 * [[attacks]] entry of his spec runs a special (his heads' hits, or a hook), and a special plays no npc default, so this
 * script plays them as each attack lands (ranged or magic) or each special starts. The enraged form has no special seq:
 * his enraged poison is spat as his ranged (the spec's choice before this table).
 */
public object HydraAttackSeqs : SeqReferences() {
    public class Form(public val ranged: SeqType, public val magic: SeqType, public val special: SeqType)

    private val stage1 = Form(find("hydra_stage_1_attack_ranged"), find("hydra_stage_1_attack_magic"), find("hydra_stage_1_attack_special"))
    private val stage2 = Form(find("hydra_stage_2_attack_ranged"), find("hydra_stage_2_attack_magic"), find("hydra_stage_2_attack_special"))
    private val stage3 = Form(find("hydra_stage_3_attack_ranged"), find("hydra_stage_3_attack_magic"), find("hydra_stage_3_attack_special"))
    private val stage4Ranged = find("hydra_stage_4_attack_ranged")
    private val stage4 = Form(stage4Ranged, find("hydra_stage_4_attack_magic"), stage4Ranged)

    /** By visible type: serpentine, electric, flame, enraged. */
    public val byForm: Map<String, Form> =
        mapOf("hydraboss" to stage1, "hydraboss_4" to stage2, "hydraboss_3" to stage3, "hydraboss_2" to stage4)

    /** The head sways after a style's third attack (phases 1-3), by the form that plays it. */
    public val swayByForm: Map<String, SeqType>
        get() = mapOf("hydraboss" to HydraSeqs.sway[0], "hydraboss_4" to HydraSeqs.sway[1], "hydraboss_3" to HydraSeqs.sway[2])

    public fun of(npc: Npc): Form? = byForm[npc.visType.internalName]
}

internal object HydraLocs : LocReferences() {
    val vents =
        listOf(
            find("karuulm_hydra_room_floor_vent_geyser_red"),
            find("karuulm_hydra_room_floor_vent_geyser_green"),
            find("karuulm_hydra_room_floor_vent_geyser_blue"),
        )
}
