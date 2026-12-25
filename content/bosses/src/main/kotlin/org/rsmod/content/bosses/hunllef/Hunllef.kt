package org.rsmod.content.bosses.hunllef

import jakarta.inject.Inject
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossPrayerSwitch
import org.rsmod.content.bosses.toolkit.BossStyleForms
import org.rsmod.content.bosses.toolkit.SpecialThroughPrayerHitModifier
import org.rsmod.content.bosses.toolkit.prayed
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Crystalline Hunllef's own parts (specs/crystalline_hunllef.toml runs his stats and picks his attacks; the Gauntlet's
 * lobby, kit and chest are [HunllefGauntletScript]). Wiki "Crystalline Hunllef":
 * - His attacks are his hooks: `hunllef_ranged` (the crystal) and `hunllef_magic` (the orb), one per style; he
 *   "will alternate between the two attack styles every 4 attacks", ranged first ([STYLE_EVERY]).
 * - Each flies as a projectile; the game's own npc accuracy roll decides a hit, then the damage is 0 to his max for the
 *   crystal armour the player wears: through the right protection prayer the Wiki's 12/10/8/6 (tier sum 0/3/6/9),
 *   without it the Estimate table. The prayer is judged as it lands; no other prayer reduction applies.
 * - Stomp: "If a player is underneath the Hunllef when it tries to attack", that attack is a stomp instead, which
 *   "does not count towards one of the Hunllef's four standard attacks".
 * - In his magic style "a chance" to disable prayers (Estimate one in four, then 20 ticks without): the orb still hits.
 * - Tornadoes: every 8-11 of his attacks (Estimate) the attack is a summon of 1, 2 or 3 (by his hitpoints, Estimate)
 *   that chase the player and hit those they reach, and "always last for 20 ticks". A summon is one of the four, never
 *   the fourth (Wiki "Corrupted Hunllef", the same cycle). A tornado on the player's tile hits every second tick: it
 *   rests the tick after a hit (Estimate; the Wiki gives no rate).
 * - The floor lights blue, then orange: on orange the player takes damage each tick (patterns and timings Estimate).
 * - His prayer: "Every sixth off-prayer attack ... including attacks which deal zero damage" ([PRAYER], countsZeros);
 *   his id shows it ([FORMS]). A hit into his prayer does nothing.
 * What runs every tick (the stomp, the floor, each tornado) is stepped once a tick from the cycle's start, for every
 * fight, so it runs whether or not he is processed; only one-off waits (a landing, the first floor) go on the world
 * queue. Nothing re-queues itself there: the world queue runs what is added to it while it runs, so two loops that
 * each add their next turn would never let the tick end.
 * Assumed: "never the last attack before switching" is stated only on the Corrupted Hunllef's page; the Crystalline one
 * is taken to share it. Not built: "it will perform an animation before switching attack styles" (Corrupted page).
 */
public class HunllefScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val worldQueues: WorldQueueList,
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
    private val accuracy: AccuracyFormulae,
) : PluginScript() {
    private class Fight(val npc: Npc) {
        var style: HitType = HitType.Ranged
        var inStyle = 0
        var sinceTornado = 0
        var tornadoAfter = 0
        var prayerOffUntil = -1
        var floor: Floor? = null
        val tornadoes = ArrayList<Tornado>()
        var over = false
        var floorOn = true
    }

    private class Floor(var pattern: Set<CoordGrid>, var warn: Int, var cycle: Int) {
        var step = 0
        var painted: Set<CoordGrid> = emptySet()
    }

    /** A tornado chasing [target]: the ticks it has lived, and whether it rests this tick (it just hit). */
    private class Tornado(val npc: Npc, val target: Player) {
        var ticks = 0
        var paused = false
    }

    private val fights = java.util.IdentityHashMap<Npc, Fight>()

    private lateinit var prayer: BossPrayerSwitch

    override fun ScriptContext.startup() {
        prayer =
            BossPrayerSwitch(STYLES, switchAfterDamage = 0, pauseTicks = 0, minHits = OFF_PRAYER_SWITCH, show = { npc, style ->
                FORMS.show(npc, style, npcTypes)
            }, countsZeros = true)
        BossArenas.onSpawn(KEY) { npc -> spawned(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight.npc) }
        for (type in HunllefNpcs.forms) onModifyNpcHit(type) { playerHit(npc, hit) }
        // The killing blow, as it lands (the modifier runs when the hit is queued, before it lands): the Gauntlet owes
        // its chest from here, before his death queue runs. AnyImpact, not onNpcHit: the boss toolkit binds that one
        // for every boss, and an id takes one binding.
        onEvent<NpcHitEvents.AnyImpact> {
            if (isHunllef(npc) && npc.hitpoints <= 0 && hit.isFromPlayer) {
                hit.resolvePlayerSource(players)?.let { killingBlow?.invoke(npc, it) }
            }
        }
        onEvent<BossHookEvent> {
            if (!isHunllef(npc)) return@onEvent
            when (name) {
                RANGED_HOOK -> attack(npc, target, HitType.Ranged)
                MAGIC_HOOK -> attack(npc, target, HitType.Magic)
                else -> return@onEvent
            }
            answer()
        }
        onEvent<NpcKilledEvent> { if (isHunllef(npc)) end(npc) }
        onEvent<GameLifecycle.StartCycle> { if (fights.isNotEmpty()) cycle() }
        // Tornadoes move only by their chase (one tile a tick toward the player), never the default wander.
        NpcWanderRules.holdInPlace(npcTypes.values.first { it.internalName == TORNADO }.id)
        live = this@HunllefScript
    }

    private fun isHunllef(npc: Npc): Boolean = npc.type.internalName in FORMS.names

    /** He prays melee (his first id), attacks ranged first, and his floor starts. */
    private fun spawned(npc: Npc) {
        end(npc)
        val fight = Fight(npc)
        fight.tornadoAfter = rollTornadoAfter()
        fights[npc] = fight
        prayer.start(npc, HitType.Melee)
        // The spec engine clears every boss's attack limit on the same spawn, in whichever order the scripts started:
        // his style's limit goes on the next tick, before his first attack.
        worldQueues.add(1) { if (!fight.over) BossAttackLimits.limit(npc, ATTACKS_OF.getValue(fight.style)) }
        worldQueues.add(estimate("floor_first_ticks")) { if (!fight.over) floorTurn(fight) }
    }

    /** Once a tick, every fight: the stomp, the floor, each tornado (copies: [end] and a tornado's end change them). */
    private fun cycle() {
        for (fight in fights.values.toList()) {
            if (!fight.over) stompTick(fight)
            if (!fight.over) fight.floor?.let { floorTick(fight, it) }
            if (!fight.over) for (tornado in fight.tornadoes.toList()) if (!fight.over) chase(fight, tornado)
        }
    }

    /*
     * The stomp. A player on his tiles stops the engine's own attack (the npc interaction only steps him off a target
     * under him), so the stomp is a timer of its own, as the Corporeal Beast's: each tick, a living player under him
     * holds him in place, and when his attack is due (the engine's own attack delay), he stomps, and the stomp uses it
     * up: his next attack, stomp or not, waits his attack speed.
     */
    private fun stompTick(fight: Fight) {
        val npc = fight.npc
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        val victims = players.filter { it.hitpoints > 0 && under(npc, it) }
        if (victims.isEmpty()) return
        // Held: he doesn't step off the player (this tick's movement is refused). The cycle's start runs before the
        // map clock moves on, on the same clock the npcs are processed with this tick.
        val now = npc.currentMapClock
        npc.frozenUntil = maxOf(npc.frozenUntil, now + HOLD_TICKS)
        if (npc.actionDelay <= now + 1) {
            npc.actionDelay = now + 1 + ATTACK_TICKS
            for (victim in victims) stomp(npc, victim)
        }
    }

    private fun end(npc: Npc) {
        val fight = fights.remove(npc)
        prayer.stop(npc)
        BossAttackLimits.limit(npc, null)
        if (fight == null) return
        fight.over = true
        fight.floor?.let { paint(it.painted, HunllefLocs.floor) }
        for (t in fight.tornadoes) if (t.npc.isSlotAssigned) runCatching { npcRepo.del(t.npc, Int.MAX_VALUE) }
        fight.tornadoes.clear()
    }

    /* Player hits: his prayer */

    private fun playerHit(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer || npc.hitpoints <= 0) return
        prayerHit(npc, hit)
    }

    private fun prayerHit(npc: Npc, hit: HitBuilder) {
        if (hit.type == HitType.Typeless || prayer.protecting(npc) == null) return
        if (prayer.blocks(npc, hit.type)) {
            hit.damage = 0
            return
        }
        prayer.hurt(npc, hit.type, minOf(hit.damage, npc.hitpoints))
    }

    /* His attacks */

    private fun attack(npc: Npc, target: Player, chosen: HitType) {
        val fight = fights[npc] ?: return
        if (under(npc, target)) {
            stomp(npc, target)
            return
        }
        fight.sinceTornado++
        // Wiki (Corrupted Hunllef, the same cycle): a summon is one of the four, "never ... the last attack before
        // switching styles": due on the fourth, it waits for the next style's first.
        if (fight.sinceTornado >= fight.tornadoAfter && fight.inStyle < STYLE_EVERY - 1) {
            fight.sinceTornado = 0
            fight.tornadoAfter = rollTornadoAfter()
            summon(fight, target)
        } else if (chosen == HitType.Magic && npc.currentMapClock >= fight.prayerOffUntil && random.of(estimate("prayer_off_one_in")) == 0) {
            fight.prayerOffUntil = npc.currentMapClock + estimate("prayer_off_cooldown_ticks")
            throwAt(npc, target, HitType.Magic, HunllefSpots.prayer_travel, HunllefSpots.prayer_impact, disables = true)
        } else if (chosen == HitType.Magic) {
            throwAt(npc, target, HitType.Magic, HunllefSpots.magic_travel, HunllefSpots.magic_impact, disables = false)
        } else {
            throwAt(npc, target, HitType.Ranged, HunllefSpots.range_travel, impact = null, disables = false)
        }
        fight.inStyle++
        if (fight.inStyle >= STYLE_EVERY) {
            fight.inStyle = 0
            fight.style = if (fight.style == HitType.Ranged) HitType.Magic else HitType.Ranged
            BossAttackLimits.limit(npc, ATTACKS_OF.getValue(fight.style))
        }
    }

    private fun throwAt(npc: Npc, target: Player, type: HitType, travel: org.rsmod.game.type.spot.SpotanimType, impact: org.rsmod.game.type.spot.SpotanimType?, disables: Boolean) {
        val path = if (type == HitType.Ranged) projanims.arrow else projanims.magic_spell
        val flight = world.projAnim(npc, target, travel, path).durations
        // The game's own npc accuracy roll, as his attack leaves.
        val landed = if (type == HitType.Ranged) accuracy.rollRangedAccuracy(npc, target, random) else accuracy.rollMagicAccuracy(npc, target, random)
        impact?.let { target.spotanim(it, delay = flight.clientDelay, height = IMPACT_HEIGHT) }
        val delay = maxOf(1, flight.serverDelay)
        // The prayer is judged as it lands (the tick before the hit shows).
        worldQueues.add(maxOf(1, delay - 1)) {
            if (!npc.isSlotAssigned || npc.hitpoints <= 0 || !target.isSlotAssigned || target.hitpoints <= 0) return@add
            val damage = if (landed) random.of(0..maxHit(target, prayed(type, target))) else 0
            target.queueHit(npc, 1, type, damage, modifier = SpecialThroughPrayerHitModifier)
            if (disables) {
                target.disablePrayers()
                target.mes(PRAYERS_DISABLED)
            }
        }
    }

    private fun stomp(npc: Npc, target: Player) {
        npc.anim(HunllefSeqs.stomp)
        target.mes(STOMP_MESSAGE)
        target.queueHit(npc, STOMP_DELAY, HitType.Typeless, random.of(0..maxHit(target, prayed = false)), modifier = SpecialThroughPrayerHitModifier)
    }

    /** The player stands on one of his tiles. */
    private fun under(npc: Npc, target: Player): Boolean {
        val size = npc.visType.size
        val at = target.coords
        val sw = npc.coords
        return at.level == sw.level && at.x in sw.x until sw.x + size && at.z in sw.z until sw.z + size
    }

    /** Wiki: the crystal armour's tier sum sets his max hit; prayed: the Wiki's table, unprayed: Estimate. */
    public fun maxHit(target: Player, prayed: Boolean): Int {
        val sum = tierSum(target)
        return if (prayed) between(PRAYED_MAX, sum) else between(unprayedMax(), sum)
    }

    /** The tornado damage range for [target]'s armour (Wiki table, in a straight line between its sums). */
    public fun tornadoRange(target: Player): IntRange {
        val sum = tierSum(target)
        return between(TORNADO_MIN, sum)..between(TORNADO_MAX, sum)
    }

    private fun unprayedMax(): IntArray =
        intArrayOf(estimate("unprayed_max_t0"), estimate("unprayed_max_t3"), estimate("unprayed_max_t6"), estimate("unprayed_max_t9"))

    /** Worn crystal helm, body and legs: 1 to 3 each by tier. */
    public fun tierSum(target: Player): Int {
        var sum = 0
        for ((tier, pieces) in HunllefObjs.armourByTier.withIndex()) {
            for (piece in pieces) if ((0 until target.worn.size).any { target.worn[it]?.id == piece.id }) sum += tier + 1
        }
        return sum
    }

    /* Tornadoes */

    private fun rollTornadoAfter(): Int = random.of(estimate("tornado_every_min")..estimate("tornado_every_max"))

    private fun summon(fight: Fight, target: Player) {
        val npc = fight.npc
        npc.anim(HunllefSeqs.special)
        val spots = FLOOR.filter { !collision.isWalkBlocked(it) && it.chebyshevDistance(target.coords) > TORNADO_SAFE_DISTANCE }
        val type = npcTypes.values.first { it.internalName == TORNADO }
        repeat(stage(npc)) {
            if (spots.isEmpty()) return
            val tornado = Npc(type, spots[random.of(spots.size)])
            npcRepo.add(tornado, TORNADO_TICKS + 2)
            fight.tornadoes += Tornado(tornado, target)
        }
    }

    /**
     * One tick of [tornado]: it ends after its 20 ticks or without its target, else hits on its tile or steps closer.
     * After a hit it rests one tick, so it hits every second tick (Estimate).
     */
    private fun chase(fight: Fight, tornado: Tornado) {
        val npc = tornado.npc
        val target = tornado.target
        if (!npc.isSlotAssigned) {
            fight.tornadoes -= tornado
            return
        }
        if (tornado.ticks + 1 >= TORNADO_TICKS || !target.isSlotAssigned || target.hitpoints <= 0 || !inArena(target.coords)) {
            fight.tornadoes -= tornado
            runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
            return
        }
        var pause = false
        if (!tornado.paused) {
            if (npc.coords == target.coords) {
                val range = tornadoRange(target)
                target.spotanim(HunllefSpots.crystals_hit, height = 0)
                target.queueHit(fight.npc, 1, HitType.Typeless, random.of(range), modifier = SpecialThroughPrayerHitModifier)
                pause = true
            } else {
                val dx = Integer.signum(target.coords.x - npc.coords.x)
                val dz = Integer.signum(target.coords.z - npc.coords.z)
                PathingEntityCommon.telejump(npc, collision, npc.coords.translate(dx, dz))
            }
        }
        tornado.ticks++
        tornado.paused = pause
    }

    /** 1 above 2/3 of his hitpoints, 2 above 1/3, else 3 (Estimate). */
    public fun stage(npc: Npc): Int {
        val hp = npc.hitpoints * 3
        val full = npc.baseHitpointsLvl.coerceAtLeast(1)
        return when {
            hp > full * 2 -> 1
            hp > full -> 2
            else -> 3
        }
    }

    /* The floor */

    private fun floorTurn(fight: Fight) {
        if (fight.over || !fight.floorOn) return
        val stage = stage(fight.npc)
        val options = HunllefFloorPatterns.of(stage).filter { it != fight.floor?.pattern }
        val pattern = options[random.of(options.size)]
        val floor = Floor(pattern, estimate("floor_warn_ticks_$stage"), estimate("floor_cycle_ticks_$stage"))
        fight.floor = floor
        paint(pattern, HunllefLocs.floor_warning)
        floor.painted = pattern
    }

    /** One tick of the lit [floor]: blue until its warning ends, then orange and hurting; at its cycle's end, the next. */
    private fun floorTick(fight: Fight, floor: Floor) {
        if (!fight.npc.isSlotAssigned || fight.npc.hitpoints <= 0) {
            end(fight.npc)
            return
        }
        floor.step++
        if (floor.step == floor.warn) paint(floor.pattern, HunllefLocs.floor_hit)
        if (floor.step >= floor.warn) {
            for (player in players) {
                if (player.coords !in floor.pattern || player.hitpoints <= 0) continue
                val damage = random.of(estimate("floor_damage_min")..estimate("floor_damage_max"))
                player.queueHit(fight.npc, 1, HitType.Typeless, damage, modifier = SpecialThroughPrayerHitModifier)
            }
        }
        if (floor.step >= floor.cycle) {
            paint(floor.pattern, HunllefLocs.floor)
            floor.painted = emptySet()
            floorTurn(fight)
        }
    }

    /** Each tile of [tiles] that has one of the floor's three locs shows [into]. */
    private fun paint(tiles: Set<CoordGrid>, into: LocType) {
        for (tile in tiles) {
            val placed = HunllefLocs.floorStates.firstNotNullOfOrNull { locRepo.findExact(tile, it) } ?: continue
            if (placed.id == into.id) continue
            locRepo.change(placed, into, Int.MAX_VALUE)
        }
    }

    /** Tests: the loc shown at [tile] of the floor (null: none of the floor's). */
    public fun floorAt(tile: CoordGrid): LocType? = HunllefLocs.floorStates.firstOrNull { locRepo.findExact(tile, it) != null }

    private fun inArena(c: CoordGrid): Boolean = c.level == LEVEL && c.x in 1904..1919 && c.z in 5680..5695

    /* Tests */

    public val prayerSwitch: BossPrayerSwitch
        get() = prayer

    /** His attack style now, and the attacks made in it. */
    public fun style(npc: Npc): HitType? = fights[npc]?.style

    public fun inStyle(npc: Npc): Int = fights[npc]?.inStyle ?: 0

    /** His live tornadoes. */
    public fun tornadoes(npc: Npc): List<Npc> = fights[npc]?.tornadoes?.map { it.npc }.orEmpty()

    /** The next attack is a tornado summon (tests: one of [attack]'s branches without waiting 8-11 attacks). */
    public fun tornadoNext(npc: Npc) {
        val fight = fights[npc] ?: return
        fight.tornadoAfter = 1
        fight.sinceTornado = 0
    }

    /** No tornado for a long while (tests that count his style attacks). */
    public fun noTornadoes(npc: Npc) {
        fights[npc]?.tornadoAfter = Int.MAX_VALUE
    }

    /** No prayer disable for a long while (tests that count his plain orbs). */
    public fun noPrayerOff(npc: Npc) {
        fights[npc]?.prayerOffUntil = Int.MAX_VALUE
    }

    /** No floor from now on (tests of his other damage); a pattern already lit goes back to plain. */
    public fun floorOff(npc: Npc) {
        val fight = fights[npc] ?: return
        fight.floorOn = false
        fight.floor?.let { paint(it.painted, HunllefLocs.floor) }
        fight.floor = null
    }

    /** The floor's current pattern, and whether it is orange. */
    public fun floorPattern(npc: Npc): Set<CoordGrid> = fights[npc]?.floor?.pattern.orEmpty()

    public fun floorHurts(npc: Npc): Boolean = fights[npc]?.floor?.let { it.step >= it.warn } ?: false

    /** The lit floor's ticks so far (-1: none lit). */
    public fun floorStep(npc: Npc): Int = fights[npc]?.floor?.step ?: -1

    public companion object {
        /** Tests: the script the game booted. */
        @Volatile public var live: HunllefScript? = null

        /** Called with him and the player whose hit kills him, as it lands ([HunllefGauntletScript] sets it). */
        @Volatile internal var killingBlow: ((Npc, Player) -> Unit)? = null
        public const val KEY: String = "crystalline_hunllef"
        public const val RANGED_HOOK: String = "hunllef_ranged"
        public const val MAGIC_HOOK: String = "hunllef_magic"
        public const val TORNADO: String = "crystal_hunllef_crystals"

        /** "will alternate between the two attack styles every 4 attacks". */
        public const val STYLE_EVERY: Int = 4
        /** "Every sixth off-prayer attack". */
        public const val OFF_PRAYER_SWITCH: Int = 6
        /** Tornadoes "always last for 20 ticks". */
        public const val TORNADO_TICKS: Int = 20
        /** Estimate (the original's): tornadoes appear more than this many tiles from the player; the stomp lands after 2. */
        private const val TORNADO_SAFE_DISTANCE = 2
        private const val STOMP_DELAY = 2
        /** The spec's speed of both his attacks: the stomp timer's wait. */
        public const val ATTACK_TICKS: Int = 5
        /** A player under him holds him this many ticks from now (renewed each tick they stay). */
        private const val HOLD_TICKS = 2
        private const val IMPACT_HEIGHT = 124
        public const val LEVEL: Int = 1

        /** Authored (the original's lines, not on the Wiki). */
        public const val PRAYERS_DISABLED: String = "<col=ef1020>Your prayers have been disabled!</col>"
        public const val STOMP_MESSAGE: String = "You're trampled beneath the Hunllef."

        /** Wiki: max hit through the right prayer at tier sums 0/3/6/9; tornado damage at the same sums. */
        private val PRAYED_MAX = intArrayOf(12, 10, 8, 6)
        private val TORNADO_MIN = intArrayOf(10, 10, 7, 5)
        private val TORNADO_MAX = intArrayOf(20, 16, 13, 10)

        /** The value at tier sum [sum] (0-9) of a table at 0/3/6/9, in a straight line between them (Estimate). */
        public fun between(at: IntArray, sum: Int): Int {
            val s = sum.coerceIn(0, 9)
            val seg = minOf(s / 3, 2)
            val from = at[seg]
            val to = at[seg + 1]
            return Math.round(from + (to - from) * (s - seg * 3) / 3.0).toInt()
        }

        private val STYLES = listOf(HitType.Melee, HitType.Ranged, HitType.Magic)

        public val FORMS: BossStyleForms =
            BossStyleForms(
                listOf(mapOf(HitType.Melee to "crystal_hunllef_melee", HitType.Ranged to "crystal_hunllef_ranged", HitType.Magic to "crystal_hunllef_magic"))
            )

        private val ATTACKS_OF: Map<HitType, Set<String>> = mapOf(HitType.Ranged to setOf("crystal"), HitType.Magic to setOf("orb"))

        /** The fight floor: x 1906-1917, z 5682-5693 on level 1 (map probe). */
        public val FLOOR: List<CoordGrid> = (1906..1917).flatMap { x -> (5682..5693).map { z -> CoordGrid(x, z, LEVEL) } }

        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }

        public fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()
    }
}

/**
 * The floor's patterns by stage (Estimate: the original's shapes, which the Wiki only describes as lighting up "in various
 * places"). Each leaves safe tiles. The floor is 12 x 12 ([HunllefScript.FLOOR]); a pattern is its tiles.
 */
internal object HunllefFloorPatterns {
    private const val X0 = 1906
    private const val Z0 = 5682
    private const val SIZE = 12

    private fun rect(x1: Int, z1: Int, x2: Int, z2: Int): Set<CoordGrid> =
        (x1..x2).flatMap { x -> (z1..z2).map { z -> CoordGrid(X0 + x, Z0 + z, HunllefScript.LEVEL) } }.toSet()

    private fun ring(inset: Int, width: Int): Set<CoordGrid> {
        val outer = rect(inset, inset, SIZE - 1 - inset, SIZE - 1 - inset)
        val inner = rect(inset + width, inset + width, SIZE - 1 - inset - width, SIZE - 1 - inset - width)
        return outer - inner
    }

    private val quadrants = listOf(rect(0, 0, 5, 5), rect(6, 0, 11, 5), rect(0, 6, 5, 11), rect(6, 6, 11, 11))

    private val stage1: List<Set<CoordGrid>> = quadrants + listOf(ring(0, 2), rect(3, 3, 8, 8))
    private val stage2: List<Set<CoordGrid>> =
        listOf(quadrants[0] + quadrants[3], quadrants[1] + quadrants[2], ring(0, 3), ring(2, 2) + rect(5, 5, 6, 6))
    private val stage3: List<Set<CoordGrid>> =
        quadrants.indices.map { safe -> quadrants.filterIndexed { i, _ -> i != safe }.flatten().toSet() } + listOf(ring(0, 4) + rect(5, 5, 6, 6))

    fun of(stage: Int): List<Set<CoordGrid>> =
        when (stage) {
            1 -> stage1
            2 -> stage2
            else -> stage3
        }
}

/** His reach: the spec's range 10 for his crystal and orb, whatever the cache gives his three ids. */
internal object HunllefReachEditor : NpcEditor() {
    init {
        for (form in HunllefNpcs.forms) edit(form) { attackRange = 10 }
    }
}

internal object HunllefNpcs : NpcReferences() {
    val forms = listOf(find("crystal_hunllef_melee"), find("crystal_hunllef_ranged"), find("crystal_hunllef_magic"))
}

internal object HunllefSeqs : SeqReferences() {
    val stomp = find("hunllef_attack_melee")
    val special = find("hunllef_attack_special")
}

internal object HunllefSpots : SpotanimReferences() {
    val range_travel = find("crystal_hunllef_range_travel")
    val magic_travel = find("crystal_hunllef_magic_travel")
    val magic_impact = find("crystal_hunllef_magic_impact")
    val prayer_travel = find("crystal_hunllef_prayer_travel")
    val prayer_impact = find("crystal_hunllef_prayer_impact")
    val crystals_hit = find("crystal_hunllef_crystals_hit")
}

internal object HunllefLocs : LocReferences() {
    val floor = find("prif_gauntlet_floor_tile_01")
    val floor_warning = find("prif_gauntlet_floor_tile_01_warning")
    val floor_hit = find("prif_gauntlet_floor_tile_01_hit")
    val floorStates = listOf(floor, floor_warning, floor_hit)
}

internal object HunllefObjs : ObjReferences() {
    /** Crystal helm, body and legs by tier (basic, attuned, perfected). */
    val armourByTier: List<List<ObjType>> =
        (1..3).map { t -> listOf(find("gauntlet_helmet_t$t"), find("gauntlet_chestplate_t$t"), find("gauntlet_platelegs_t$t")) }
}
