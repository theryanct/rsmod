package org.rsmod.content.bosses.hydra

import jakarta.inject.Inject
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.sign
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.spam
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Alchemical Hydra's specials (AlchemicalHydraScript runs them on his special attacks): `hydra_poison`,
 * `hydra_lightning` and `hydra_fire`. Wiki "Alchemical Hydra/Strategies"; where it gives no number, the fork's (recorded):
 * - Poison: "damaging poison blobs on and around the player's location which form poison pools"; "a 3x3 splatter
 *   effect dealing up to 7"; pools "up to 12 poison damage per tick"; poisoned for 6 by the targeted blob, else 4.
 *   Enraged: "a possibility of one poison blob being launched rather than five ... mostly guaranteed if any fires
 *   from the previous phase are present" (one while fires stand).
 * - Lightning: "an electric ball in the centre of the room, which spawns four lightning currents in the four corners
 *   of the chamber, converging on the player's location"; a hit binds and deals up to 22.
 * - Fire: he walks to the centre, binds the player ("a stun ... they can still attack it"), pushes anyone under him
 *   out at random, breathes a wall to each of the player's sides, then a tracking fire that "travels significantly
 *   faster the further the player is"; any fire hits up to 25 then burns 5 five times; he doesn't attack for "roughly
 *   seven ticks after the tracking fire is launched"; solid while the side fires stand.
 * A phase change ([phaseChanged]) ends the lightning ("they will dissipate immediately") and the fire special ("ends
 * abruptly. This also includes the tracking fire, but any fires started before ... will still persist"). [end]
 * clears everything (his fight is over).
 */
public class HydraSpecials
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) {
    private class Pool(val tile: CoordGrid, val from: Int, val until: Int)

    private class Blob(val tile: CoordGrid, val at: Int, val aimed: Player?)

    private class Current(var x: Int, var z: Int, val level: Int, val from: Int, var shown: Int = 0)

    private class Flame(val tile: CoordGrid, val activeAt: Int, val until: Int)

    private class Tracker(var x: Int, var z: Int, val level: Int, val until: Int, val target: Player)

    private class Burn(val since: Int, var hits: Int = 0)

    private enum class FireStage {
        Walk,
        Breath,
    }

    private class FireSpecial(val target: Player, var stage: FireStage, var since: Int, var diagonal: String = "SW")

    private class State {
        val pools = ArrayList<Pool>()
        val blobs = ArrayList<Blob>()
        var lightningTarget: Player? = null
        var spreadAt: Int = NONE
        val currents = ArrayList<Current>()
        var fire: FireSpecial? = null
        val flames = ArrayList<Flame>()
        val trackers = ArrayList<Tracker>()
        val burns = IdentityHashMap<Player, Burn>()
        val lastTiles = IdentityHashMap<Player, CoordGrid>()
        /** The fire special's blockers over his 6x6: removed when the side fires end, his phase changes or his fight ends. */
        val blockers = ArrayList<LocInfo>()
        /** The map tick his blockers go: [FIRE_TICKS] after the breath starts, as the side fires. */
        var blockedUntil = 0
    }

    private val states = IdentityHashMap<Npc, State>()

    private fun state(npc: Npc): State = states.getOrPut(npc) { State() }

    /** [name]: one of AlchemicalHydraScript.SPECIAL_HOOKS, at [target]; [phase] his phase (0-3). */
    public fun run(npc: Npc, target: Player, name: String, phase: Int) {
        val state = state(npc)
        when (name) {
            POISON -> poison(npc, state, target, phase)
            LIGHTNING -> lightning(npc, state, target)
            FIRE -> startFire(npc, state, target)
        }
    }

    /** Each tick of his fight. */
    public fun tick(npc: Npc) {
        val state = states[npc] ?: return
        val now = npc.currentMapClock
        val inside = players.filter { AlchemicalHydraScript.inChamber(it.coords) }
        landBlobs(npc, state, inside, now)
        tickPools(npc, state, inside, now)
        tickLightning(npc, state, inside, now)
        tickFire(npc, state, inside, now)
    }

    /** His phase changed: the lightning and the fire special stop; fires, pools and burns already started stay. */
    public fun phaseChanged(npc: Npc) {
        val state = states[npc] ?: return
        state.spreadAt = NONE
        state.lightningTarget = null
        state.currents.clear()
        state.fire?.let { reengage(npc, it) }
        state.fire = null
        state.trackers.clear()
        unblock(state)
    }

    /** His fight is over (death, reset, respawn): nothing of it stays in the chamber. */
    public fun end(npc: Npc) {
        states.remove(npc)?.let { unblock(it) }
    }

    private fun unblock(state: State) {
        for (loc in state.blockers) locRepo.del(loc, Int.MAX_VALUE)
        state.blockers.clear()
    }

    /** Test access: the fire special's blockers standing now. */
    public fun blockers(npc: Npc): Int = states[npc]?.blockers?.size ?: 0

    /* Poison */

    private fun poison(npc: Npc, state: State, target: Player, phase: Int) {
        val now = npc.currentMapClock
        val firesStand = state.flames.any { now < it.until }
        val count = if (phase == AlchemicalHydraScript.ENRAGED && firesStand) ENRAGED_BLOBS_WHILE_FIRE else BLOBS
        val base = target.coords
        val tiles = arrayListOf(base)
        var tries = 0
        while (tiles.size < count && tries++ < BLOB_TRIES) {
            val tile = base.translate(random.of(-POISON_SPREAD..POISON_SPREAD), random.of(-POISON_SPREAD..POISON_SPREAD))
            if (!AlchemicalHydraScript.inChamber(tile) || tile in tiles) continue
            tiles += tile
        }
        for ((index, tile) in tiles.withIndex()) {
            world.projAnim(npc, tile, HydraSpots.poisonFlight, projanims.magic_spell)
            world.spotanimMap(HydraSpots.poisonSplash, tile, delay = POISON_LAND_DELAY * CYCLES_PER_TICK)
            state.blobs += Blob(tile, now + POISON_LAND_DELAY, if (index == 0) target else null)
        }
    }

    private fun landBlobs(npc: Npc, state: State, inside: List<Player>, now: Int) {
        if (state.blobs.isEmpty()) return
        val due = state.blobs.filter { it.at <= now }
        state.blobs.removeAll(due.toSet())
        for (blob in due) {
            val angle = random.of(0 until HydraSpots.poisonLanding.size)
            world.spotanimMap(HydraSpots.poisonLanding[angle], blob.tile)
            for (player in inside) {
                if (chebyshev(player.coords, blob.tile) > 1) continue
                player.queueHit(npc, 0, HitType.Typeless, random.of(0..SPLASH_MAX))
                player.applyPoison(if (player === blob.aimed) POISON_TARGETED else POISON_NEAR)
            }
            state.pools += Pool(blob.tile, now + 1, now + POOL_TICKS)
            world.spotanimMap(HydraSpots.poisonLanded[angle], blob.tile, delay = CYCLES_PER_TICK)
        }
    }

    private fun tickPools(npc: Npc, state: State, inside: List<Player>, now: Int) {
        if (state.pools.isEmpty()) return
        for (player in inside) {
            if (state.pools.any { now >= it.from && it.tile == player.coords }) {
                player.queueHit(npc, 0, HitType.Typeless, random.of(1..POOL_MAX))
            }
        }
        state.pools.removeAll { now >= it.until }
    }

    /* Lightning */

    private fun lightning(npc: Npc, state: State, target: Player) {
        world.projAnim(npc, LIGHTNING_CENTRE, HydraSpots.lightningCaster, projanims.magic_spell)
        state.lightningTarget = target
        state.spreadAt = npc.currentMapClock + LIGHTNING_SPREAD_AFTER
    }

    /** The ball splits: one current to a random tile of each corner's block, a tick apart (recorded). */
    private fun spread(state: State, now: Int) {
        val corners = CURRENT_CORNERS.toMutableList()
        for (i in corners.indices.reversed()) {
            val j = random.of(i + 1)
            corners[i] = corners[j].also { corners[j] = corners[i] }
        }
        for ((index, corner) in corners.withIndex()) {
            val (xs, zs) = corner
            val tile = CoordGrid(random.of(xs), random.of(zs), 0)
            state.currents += Current(tile.x, tile.z, tile.level, now + 1 + index)
        }
    }

    private fun tickLightning(npc: Npc, state: State, inside: List<Player>, now: Int) {
        if (state.spreadAt != NONE && now >= state.spreadAt) {
            state.spreadAt = NONE
            spread(state, now)
        }
        if (state.currents.isEmpty()) return
        val target = state.lightningTarget?.takeIf { it in inside }
        val left = ArrayList<Current>()
        for (current in state.currents) {
            if (current.from > now) {
                left += current
                continue
            }
            if (target != null && current.shown > 0) {
                current.x += (target.coords.x - current.x).sign
                current.z += (target.coords.z - current.z).sign
            }
            current.shown++
            val tile = CoordGrid(current.x, current.z, current.level)
            world.spotanimMap(HydraSpots.shock, tile)
            val struck = inside.firstOrNull { it.coords == tile }
            if (struck != null) {
                struck.queueHit(npc, 0, HitType.Typeless, random.of(0..LIGHTNING_MAX))
                struck.mes(PARALYSED)
                struck.freeze(LIGHTNING_BIND, npc, immunityTicks = 0, range = BIND_RANGE)
                continue
            }
            if (current.shown < CURRENT_LIFETIME) left += current
        }
        state.currents.clear()
        state.currents += left
    }

    /* Fire */

    private fun startFire(npc: Npc, state: State, target: Player) {
        state.fire = FireSpecial(target, FireStage.Walk, npc.currentMapClock)
        holdAttacks(npc)
        leaveFight(npc)
        npc.walk(CENTRE)
    }

    /**
     * Out of his fight while the special runs (12-25, probe 51752126889: npc.walk under his player interaction never
     * moved him, he breathed where he stood; Wiki: he "will occasionally walk to the centre of the chamber"). No mode,
     * so his chase never takes the walk's route; set again each tick, as the hunt engages him again (Scurrius' travel).
     */
    private fun leaveFight(npc: Npc) {
        npc.noneMode()
    }

    /** The special is over (released, or ended by a phase change): he picks the player up again. */
    private fun reengage(npc: Npc, special: FireSpecial) {
        if (special.target.isSlotAssigned && AlchemicalHydraScript.inChamber(special.target.coords)) {
            npc.opPlayer2(special.target, aiInteractions)
        }
    }

    /** He makes no attack while the special runs (released when it ends). */
    private fun holdAttacks(npc: Npc) {
        npc.actionDelay = npc.currentMapClock + HOLD
    }

    private fun tickFire(npc: Npc, state: State, inside: List<Player>, now: Int) {
        state.fire?.let { special ->
            when (special.stage) {
                FireStage.Walk -> walkToCentre(npc, state, special, now)
                FireStage.Breath -> breathe(npc, state, special, inside, now)
            }
        }
        activateFlames(npc, state, inside, now)
        moveTrackers(state, inside, now)
        if (state.flames.isNotEmpty()) {
            for (player in inside) {
                val tile = player.coords
                val before = state.lastTiles.put(player, tile)
                if (before == null || before == tile) continue
                if (state.flames.any { it.activeAt <= now && now < it.until && it.tile == tile }) scorch(npc, state, player, now)
            }
        }
        burn(npc, state, now)
        state.flames.removeAll { now >= it.until }
        // The side fires are out: he is no longer solid (the fork's blockedUntil). Phase change and end take them too.
        if (state.blockers.isNotEmpty() && now >= state.blockedUntil) unblock(state)
        if (state.flames.isEmpty()) state.lastTiles.clear()
    }

    private fun walkToCentre(npc: Npc, state: State, special: FireSpecial, now: Int) {
        val there = npc.coords.x == CENTRE.x && npc.coords.z == CENTRE.z
        if (!there && now - special.since < FIRE_WALK_MAX) {
            holdAttacks(npc)
            leaveFight(npc)
            // Each tick (Scurrius' walk): a guard on last tick's step halved his pace, so from far off he breathed off the centre.
            npc.walk(CENTRE)
            return
        }
        special.stage = FireStage.Breath
        special.since = now
        special.diagonal = diagonalTo(npc.coords, special.target.coords)
        npc.abortRoute()
        holdAttacks(npc)
        block(npc, state)
    }

    /** Solid while his side fires burn: blockers over his 6x6 for [FIRE_TICKS]; anyone under him is put out at random (Wiki). */
    private fun block(npc: Npc, state: State) {
        val sw = npc.coords
        state.blockedUntil = npc.currentMapClock + FIRE_TICKS
        for (z in 0 until SIZE) {
            for (x in 0 until SIZE) {
                state.blockers +=
                    // One tick past blockedUntil: tickFire takes them while they stand, never after the repo did.
                    locRepo.add(sw.translate(x, z), HydraBlockLocs.blocking, FIRE_TICKS + 1, LocAngle.West, LocShape.CentrepieceStraight)
            }
        }
        for (player in players) {
            val at = player.coords
            if (!AlchemicalHydraScript.under(sw, at)) continue
            val sides =
                listOf(
                        CoordGrid(at.x, sw.z + SIZE, at.level),
                        CoordGrid(at.x, sw.z - 1, at.level),
                        CoordGrid(sw.x + SIZE, at.z, at.level),
                        CoordGrid(sw.x - 1, at.z, at.level),
                    )
                    .filter { AlchemicalHydraScript.inChamber(it) }
            if (sides.isEmpty()) continue
            player.abortRoute()
            PathingEntityCommon.telejump(player, collision, sides[random.of(sides.size)])
        }
    }

    /** The bind, then a wall each side ([FIRE_EVERY] ticks apart), then the tracking fire. */
    private fun breathe(npc: Npc, state: State, special: FireSpecial, inside: List<Player>, now: Int) {
        val k = now - special.since
        val (first, second) = SIDES.getValue(special.diagonal)
        when {
            k == 1 -> {
                for (player in inside) {
                    player.mes(STUNNED)
                    player.freeze(STUN_TICKS, npc, immunityTicks = 0, range = BIND_RANGE)
                }
            }
            k == FIRE_EVERY -> wall(npc, state, first, now)
            k == FIRE_EVERY * 2 -> wall(npc, state, second, now)
            k == FIRE_EVERY * 3 -> trackingFire(npc, state, special, now)
            k >= FIRE_EVERY * 3 + FIRE_NEXT_ATTACK -> {
                state.fire = null
                npc.actionDelay = now
                reengage(npc, special)
                // Released; he stays solid while his side fires burn (Wiki: "For the duration of the side fires, the
                // Hydra also becomes a solid NPC"; the fork: until FIRE_TICKS after the breath). tickFire takes them.
                return
            }
        }
        holdAttacks(npc)
        leaveFight(npc)
    }

    /** A wall of fire [WALL_WIDTH] wide and [WALL_LENGTH] long out of one side of him. */
    private fun wall(npc: Npc, state: State, direction: String, now: Int) {
        npc.anim(HydraFireSeqs.special)
        faceOut(npc, direction)
        for ((k, row) in wallRows(npc.coords, direction).withIndex()) {
            val delay = FIRE_FIRST_DELAY + FIRE_DELAY_PER_TILE * k
            for (tile in row) {
                if (!AlchemicalHydraScript.inChamber(tile)) continue
                if (k == 0) world.projAnim(npc, tile, HydraSpots.fireTravel, projanims.magic_spell)
                flame(state, tile, delay, now)
            }
        }
    }

    private fun trackingFire(npc: Npc, state: State, special: FireSpecial, now: Int) {
        npc.anim(HydraFireSeqs.special)
        faceOut(npc, special.diagonal)
        val start = trackerStart(npc.coords, special.diagonal)
        world.projAnim(npc, start, HydraSpots.fireTravel, projanims.magic_spell)
        flame(state, start, FIRE_FIRST_DELAY, now)
        state.trackers += Tracker(start.x, start.z, start.level, now + TRACK_TICKS, special.target)
    }

    private fun faceOut(npc: Npc, direction: String) {
        val (dx, dz) = STEPS.getValue(direction)
        val middle = npc.coords.translate(SIZE / 2, SIZE / 2)
        npc.faceSquare(middle.translate(dx * FACE_OUT, dz * FACE_OUT))
    }

    /** A tile catches fire as its graphic arrives ([delay] client cycles). */
    private fun flame(state: State, tile: CoordGrid, delay: Int, now: Int) {
        world.spotanimMap(HydraSpots.fire, tile, delay = delay)
        val at = now + maxOf(1, (delay + CYCLES_PER_TICK - 1) / CYCLES_PER_TICK)
        state.flames += Flame(tile, at, at + FIRE_TICKS)
    }

    private fun activateFlames(npc: Npc, state: State, inside: List<Player>, now: Int) {
        for (flame in state.flames) {
            if (flame.activeAt != now) continue
            for (player in inside) {
                if (player.coords != flame.tile) continue
                state.lastTiles[player] = player.coords
                scorch(npc, state, player, now)
            }
        }
    }

    /** A tile a tick toward its target, two when they are more than two off. */
    private fun moveTrackers(state: State, inside: List<Player>, now: Int) {
        if (state.trackers.isEmpty()) return
        val left = ArrayList<Tracker>()
        for (tracker in state.trackers) {
            val target = tracker.target
            if (now > tracker.until || target !in inside) continue
            val at = target.coords
            val steps = if (chebyshev(at, CoordGrid(tracker.x, tracker.z, tracker.level)) > 2) 2 else 1
            for (s in 0 until steps) {
                if (tracker.x == at.x && tracker.z == at.z) break
                tracker.x += (at.x - tracker.x).sign
                tracker.z += (at.z - tracker.z).sign
                flame(state, CoordGrid(tracker.x, tracker.z, tracker.level), TRACK_DELAY + TRACK_DELAY_STEP * s, now)
            }
            left += tracker
        }
        state.trackers.clear()
        state.trackers += left
    }

    /** "up to 25 damage, followed by a subsequent burn of 5 damage for 5 hits". */
    private fun scorch(npc: Npc, state: State, player: Player, now: Int) {
        player.queueHit(npc, 0, HitType.Typeless, random.of(0..FIRE_MAX))
        player.spam(SCORCHED)
        state.burns[player] = Burn(now)
    }

    private fun burn(npc: Npc, state: State, now: Int) {
        if (state.burns.isEmpty()) return
        for ((player, burn) in state.burns.entries.toList()) {
            val since = now - burn.since
            if (since <= 0 || since % BURN_EVERY != 0) continue
            player.queueHit(npc, 0, HitType.Typeless, BURN_DAMAGE)
            burn.hits++
            player.spam(if (burn.hits >= BURN_HITS) BURN_CLEARED else BURNING)
            if (burn.hits >= BURN_HITS) state.burns.remove(player)
        }
    }

    /** Tests: tiles burning, pools lying and currents moving now. */
    public fun flames(npc: Npc): List<CoordGrid> = states[npc]?.flames?.map { it.tile }.orEmpty()

    public fun pools(npc: Npc): List<CoordGrid> = states[npc]?.pools?.map { it.tile }.orEmpty()

    public fun currents(npc: Npc): Int = states[npc]?.currents?.size ?: 0

    public fun firing(npc: Npc): Boolean = states[npc]?.fire != null

    public companion object {
        public const val POISON: String = "hydra_poison"
        public const val LIGHTNING: String = "hydra_lightning"
        public const val FIRE: String = "hydra_fire"

        private const val NONE = -1
        private const val CYCLES_PER_TICK = 30
        private const val SIZE = 6
        /** Longer than any special runs: the special releases it. */
        private const val HOLD = 50

        public const val BLOBS: Int = 5
        public const val ENRAGED_BLOBS_WHILE_FIRE: Int = 1
        private const val POISON_SPREAD = 4
        private const val BLOB_TRIES = 40
        public const val POISON_LAND_DELAY: Int = 3
        public const val SPLASH_MAX: Int = 7
        public const val POOL_MAX: Int = 12
        public const val POOL_TICKS: Int = 13
        public const val POISON_TARGETED: Int = 6
        public const val POISON_NEAR: Int = 4

        public val LIGHTNING_CENTRE: CoordGrid = CoordGrid(1367, 10267, 0)
        /** The 3x3 blocks the four currents start in, one a corner (recorded). */
        private val CURRENT_CORNERS =
            listOf(
                (1360..1362) to (10261..10263),
                (1360..1362) to (10272..10274),
                (1371..1373) to (10261..10263),
                (1371..1373) to (10272..10274),
            )
        public const val LIGHTNING_SPREAD_AFTER: Int = 3
        public const val CURRENT_LIFETIME: Int = 12
        public const val LIGHTNING_MAX: Int = 22
        public const val LIGHTNING_BIND: Int = 3
        /**
         * His binds hold anywhere in his chamber (24 x 29 tiles): a freeze from an npc ends past 12 tiles from its
         * south-west tile (PlayerFreeze), and a current can strike farther from him than that (CI 51245489610).
         */
        public const val BIND_RANGE: Int = 30

        /** Where he walks for the fire special (his spawn, the spec's). */
        public val CENTRE: CoordGrid = CoordGrid(1364, 10265, 0)
        private const val FIRE_WALK_MAX = 15
        public const val FIRE_TICKS: Int = 56
        public const val FIRE_EVERY: Int = 3
        /** "will not attack for roughly seven ticks after the tracking fire is launched". */
        public const val FIRE_NEXT_ATTACK: Int = 7
        private const val FIRE_FIRST_DELAY = 45
        private const val FIRE_DELAY_PER_TILE = 5
        private const val FACE_OUT = 15
        public const val STUN_TICKS: Int = 7
        private const val TRACK_TICKS = 11
        private const val TRACK_DELAY = 60
        private const val TRACK_DELAY_STEP = 15
        public const val FIRE_MAX: Int = 25
        public const val BURN_DAMAGE: Int = 5
        public const val BURN_EVERY: Int = 5
        public const val BURN_HITS: Int = 5
        public const val WALL_WIDTH: Int = 4
        public const val WALL_LENGTH: Int = 8

        public const val STUNNED: String = "The Alchemical Hydra temporarily stuns you."
        public const val PARALYSED: String = "<col=ff0000>The electricity temporarily paralyzes you!</col>"
        public const val SCORCHED: String = "The fire scorches you leaving a lingering burn..."
        public const val BURNING: String = "You continue to suffer from the burn."
        public const val BURN_CLEARED: String = "The burn clears up."

        /** Compass steps, and each diagonal's two sides, clockwise first (recorded). */
        private val STEPS: Map<String, Pair<Int, Int>> =
            mapOf(
                "N" to (0 to 1),
                "NE" to (1 to 1),
                "E" to (1 to 0),
                "SE" to (1 to -1),
                "S" to (0 to -1),
                "SW" to (-1 to -1),
                "W" to (-1 to 0),
                "NW" to (-1 to 1),
            )
        private val SIDES: Map<String, Pair<String, String>> =
            mapOf("NW" to ("N" to "W"), "NE" to ("E" to "N"), "SE" to ("S" to "E"), "SW" to ("W" to "S"))

        public fun chebyshev(a: CoordGrid, b: CoordGrid): Int = maxOf(abs(a.x - b.x), abs(a.z - b.z))

        /** [tile]'s diagonal from the middle of a 6x6 at [sw]. */
        public fun diagonalTo(sw: CoordGrid, tile: CoordGrid): String {
            val half = (SIZE - 1) / 2.0
            val north = tile.z >= sw.z + half
            val east = tile.x >= sw.x + half
            return (if (north) "N" else "S") + (if (east) "E" else "W")
        }

        /** A wall's tiles out of one side of a 6x6 at [sw], row by row away from him. */
        public fun wallRows(sw: CoordGrid, direction: String): List<List<CoordGrid>> {
            val (dx, dz) = STEPS.getValue(direction)
            return (0 until WALL_LENGTH).map { k ->
                (1..WALL_WIDTH).map { w ->
                    val x =
                        when {
                            dx == 0 -> sw.x + w
                            dx > 0 -> sw.x + SIZE + k
                            else -> sw.x - 1 - k
                        }
                    val z =
                        when {
                            dz == 0 -> sw.z + w
                            dz > 0 -> sw.z + SIZE + k
                            else -> sw.z - 1 - k
                        }
                    CoordGrid(x, z, sw.level)
                }
            }
        }

        /** Where the tracking fire starts: the tile off his 6x6's corner on [direction]. */
        public fun trackerStart(sw: CoordGrid, direction: String): CoordGrid {
            val (dx, dz) = STEPS.getValue(direction)
            val x = if (dx > 0) sw.x + SIZE else sw.x - 1
            val z = if (dz > 0) sw.z + SIZE else sw.z - 1
            return CoordGrid(x, z, sw.level)
        }
    }
}

internal object HydraSpots : SpotanimReferences() {
    val poisonFlight = find("hydraboss_pools_proj")
    val poisonSplash = find("hydraboss_pools_splash")
    val poisonLanding = listOf(0, 45, 90, 135, 180, 225, 270, 315).map { find("hydraboss_pools_landing_$it") }
    val poisonLanded = listOf(0, 45, 90, 135, 180, 225, 270, 315).map { find("hydraboss_pools_landed_$it") }
    val lightningCaster = find("hydraboss_lightning_caster")
    val shock = find("hydraboss_shockwave")
    val fireTravel = find("hydraboss_fire_travel")
    val fire = find("hydraboss_fire")
}

internal object HydraBlockLocs : LocReferences() {
    val blocking = find("invisible_type8_blocking")
}

internal object HydraFireSeqs : SeqReferences() {
    val special = find("hydra_stage_3_attack_special")
}
