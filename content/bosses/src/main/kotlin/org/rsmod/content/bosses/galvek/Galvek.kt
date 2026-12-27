package org.rsmod.content.bosses.galvek

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.npc.vars.intVarn
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Galvek's own parts (specs/galvek.toml runs his stats, attacks, dragonfires, tsunami, phases and arena). Wiki "Galvek",
 * "Pool of Dreams":
 * - His phases (`galvek_phase`, each phase's on_enter after the toolkit has moved him and reset his Defence): he shows
 *   the phase's element (fire, air, water, earth); entering phase 2 his fire traps go off ("explode ... when forced to
 *   the next phase").
 * - The bomb (`galvek_bomb`) "lands on the player's position at the time of firing"; antifire does nothing. Its
 *   damage from Dragon Slayer II: "up to 115 damage on direct hit and 57 if the player is within one tile", typeless (the
 *   boss page says "instantly kill ... 50% as much damage" next to it).
 * - Phase 1's fire traps (`galvek_traps`): "always placed in the same position, and will explode after a set amount
 *   of time has passed or if the player moves within one tile of it"; "if touched (bombs cover a 3x3 radius), will deal
 *   an incredible amount of damage, and will very likely instantly kill the player" (our reading: a roll of 0 to the
 *   infobox's 121). They can't go off in their first ticks, so a player standing where one appears walks out.
 * - His hits taken (`galvek_hits`): "immune to reflect damage": a vengeance (its spell rides on the hit) lands nothing,
 *   nor a thrall's hit (its Resurrect spell). Every other hit of a player's lands, typeless ones too (the Ancient
 *   godsword's Blood Sacrifice). Recoil isn't built in our hit processing, so none comes.
 * - The tsunami: no second while one runs; out of phase 3, and at his death, waves still running end.
 * - Phase 2's gust (`galvek_wind`): it drains "the player's stats by 2 and run energy by 40%".
 * - Phase 4's earth projectile (`galvek_earth`): "if the player is caught in, will be bound for several seconds. This
 *   deals no actual damage ... he almost always uses [dragonfire] if he is successful in binding the player. His earth
 *   attack can be avoided by simply moving one square."
 * - The pull (`galvek_pull`, only from afar): "a blue attack that pulls the player closer"; phase 1 "can also teleport
 *   the player in front of him".
 * - The dream: "Deaths in this instance are considered safe, and the player will be returned outside the pool regardless
 *   of victory or death": a death on the deck (once Dragon Slayer II is complete; the quest's own fight is the quest's)
 *   respawns them by the pool, stats restored and nothing lost; a kill sends them back once his death is over. No drop.
 * Estimates (the Wiki gives no number), each a constant below: the bomb's and the earth rock's flight, the traps' tiles
 * and fuse, the bind's length, where the pull lands, how long after the kill the player goes back.
 * One tick source: his engine timer (aiTimer, 1 tick), in each of his four forms (an npc's timer goes by the form it shows).
 * The deck is Dragon Slayer II's too: a player on it before the quest is complete (its battle, 185-199) is no part of
 * the dream ([inDream]; his arena's `refuse.outside` for the toolkit). He never hunts, chases or hits them, none of his
 * bombs, traps or gusts lands on them, nor does one set off a trap; their hits on him land nothing and their Attack on
 * him is refused. A spell, a special or a thrall of theirs marks him in combat with them ("Someone else is fighting
 * that." for the dreamer): he is claimed for his dream fighter each tick and on every such hit (as the quests'
 * FinaleOwner does). Authored (not Wiki): in OSRS the dream is each player's own instance.
 */
public class GalvekScript
@Inject
constructor(
    private val random: GameRandom,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val worldRepo: WorldRepository,
    private val death: NpcDeath,
    private val playerDeath: PlayerDeath,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val clock: MapClock,
    private val worldQueues: WorldQueueList,
    private val aiPlayers: AiPlayerInteractions,
) : PluginScript() {
    /** A fire trap: its middle tile, the tick it can go off from (its warning), the tick it goes off by itself, its loc. */
    public class Trap(public val centre: CoordGrid, public val armedAt: Int, public val fuseEnds: Int, public val loc: LocInfo?)

    /** One fight of his, from his spawn to his kill or the arena's reset. */
    public class Fight(public val npc: Npc) {
        public val traps: MutableList<Trap> = ArrayList()
        /** Bombs in flight: the tick each lands, and where. */
        public val bombs: MutableList<Pair<Int, CoordGrid>> = ArrayList()
        /** Earth rocks in flight: the tick each lands, the tile, the player it was thrown at. */
        public val rocks: MutableList<Triple<Int, CoordGrid, Player>> = ArrayList()
        /** Gusts in flight: the tick each lands, and on whom. */
        public val gusts: MutableList<Pair<Int, Player>> = ArrayList()
        /** A bind landed: his next attack is a dragonfire. */
        public var fireNext: Boolean = false
        public var phase: Int = 0
        public var bombsFired: Int = 0
        public var trapsSet: Int = 0
        public var trapsGoneOff: Int = 0
        /** Players a trap's blast hit. */
        public var trapHits: Int = 0
        public var binds: Int = 0
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    private var Npc.aggressivePlayer by typePlayerUidVarn(varns.aggressive_player)
    private var Npc.lastCombat: Int by intVarn(varns.lastcombat)

    /** The zones [places] made, by their south-west tile (tests). */
    public val madeZones: MutableSet<CoordGrid> = HashSet()
    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        fights.clear()
        lastSpawn = null
        BossArenas.onSpawn(KEY) { npc -> start(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight) }
        for (form in GalvekNpcs.forms) onAiTimer(form) { tick(npc) }
        onEvent<BossHookEvent> {
            val fight = fights[npc] ?: return@onEvent
            when (name) {
                PHASE_HOOK -> phase(fight)
                BOMB_HOOK -> bomb(fight, target)
                TRAPS_HOOK -> traps(fight)
                WIND_HOOK -> wind(fight, target)
                EARTH_HOOK -> earth(fight, target)
                PULL_HOOK -> pull(fight, target)
                else -> return@onEvent
            }
            answer()
        }
        // After a bind his next attack is a dragonfire (the limit); any attack of his ends that.
        onEvent<NpcAttackHitEvent> { fights[npc]?.let { if (it.fireNext) clearFire(it) } }
        onEvent<BossHitOnHimEvent> {
            if (name != HIT_HOOK) return@onEvent
            answer()
            if (REFLECTED.any { isSecondaryObj(it) }) damage = 0
            // Outside the dream (a spell, a special, a thrall: anything the refused Attack doesn't stop): nothing lands,
            // and he is his dream fighter's again (the hit marked him in combat with them).
            val from = player
            if (from != null && !inFight(from)) {
                damage = 0
                claim(npc)
            }
        }
        onEvent<NpcKilledEvent> { fights[npc]?.let { won(it) } }
        // No drop (the Wiki lists none for the dream): his death in each form (an npc's queue goes by the form it shows).
        for (form in GalvekNpcs.forms) onNpcQueue(form, queues.death) { death.deathNoDrops(this) }
        playerDeath.registerRespawn { player -> if (inDream(player)) POOL else null }
        live = this@GalvekScript
        // His hunt passes over a player outside the dream (one veto for every world: it reads the live script).
        NpcHuntRules.removeVeto(OUTSIDE_HUNT)
        NpcHuntRules.addVeto(OUTSIDE_HUNT)
        OpInterceptors.register(OutsideAttack)
    }

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /**
     * He is out for someone (a dream, Dragon Slayer II's own fight): his fight runs and he is in the world; and after his
     * kill until his body is gone, so nobody's start finds the arena still holding the dead one (its entry spawns nobody
     * until then).
     */
    public fun isOut(): Boolean = fights.keys.any { it.isSlotAssigned } || lastSpawn?.isSlotAssigned == true

    /** His last spawn, dead or alive, until it leaves the world. */
    private var lastSpawn: Npc? = null

    /** The collision flags of [tile] in the world he runs in (tests: the zones [places] made). */
    public fun flagsAt(tile: CoordGrid): Int = collision[tile.x, tile.z, tile.level]

    /** On the deck, once Dragon Slayer II is complete: the pool's dream, not the quest's fight. */
    public fun inDream(player: Player): Boolean = spec.contains(player.coords) && player.vars[GalvekVarBits.ds2] >= QUEST_COMPLETE

    /**
     * In a fight with him on the deck: the dream ([inDream]), or Dragon Slayer II's own fight with him, which his arena's
     * `refuse.part_of` makes part of it (ds2 201). He hunts, hits and is hit only by these; the dream's own rules (the
     * pool after a death or a kill) stay the dreamer's: the quester's are the quest's.
     */
    public fun inFight(player: Player): Boolean = inDream(player) || spec.contains(player.coords) && BossArenas.partOf(KEY, player)

    private fun start(npc: Npc) {
        places(npc.size)
        fights[npc]?.let { end(it) }
        if (npc.transmog != null) npc.resetTransmog()
        fights[npc] = Fight(npc)
        lastSpawn = npc
        npc.aiTimer(1)
    }

    /**
     * His four places (`[[phases]]` at) with every tile he covers there: a zone of them the map doesn't load (the west
     * side's, off the deck) is made one he can be moved into, each of its tiles blocked as an unloaded tile is, so nobody
     * walks or is pulled onto it. Without it the phase's move fails (no move into an unloaded zone) and the phase with it.
     */
    private fun places(size: Int) {
        for (phase in spec.phases) {
            val at = (phase["at"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }?.takeIf { it.size == 3 } ?: continue
            val (x, z, level) = at
            for (dx in 0 until size) {
                for (dz in 0 until size) {
                    if (collision.isZoneAllocated(x + dx, z + dz, level)) continue
                    collision.allocateIfAbsent(x + dx, z + dz, level).fill(CollisionFlagMap.DEFAULT_COLLISION_FLAG)
                    madeZones += CoordGrid((x + dx) and ZONE_MASK, (z + dz) and ZONE_MASK, level)
                }
            }
        }
    }

    private fun end(fight: Fight) {
        fights.remove(fight.npc)
        for (trap in fight.traps) trap.loc?.let { runCatching { locRepo.del(it, Int.MAX_VALUE) } }
        fight.traps.clear()
        fight.bombs.clear()
        fight.rocks.clear()
        fight.gusts.clear()
        BossAttackLimits.limit(fight.npc, null)
    }

    /** He is dead: the dream is over, and every player on the deck goes back by the pool once his death is over. */
    private fun won(fight: Fight) {
        end(fight)
        endWaves(fight.npc)
        worldQueues.add(RETURN_TICKS) {
            for (player in players) if (player.isSlotAssigned && inDream(player)) PathingEntityCommon.telejump(player, collision, POOL)
        }
    }

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        val now = clock.cycle
        landBombs(fight, now)
        landRocks(fight, now)
        landGusts(fight, now)
        tickTraps(fight, now)
        // A respawn or a reset clears a limit: named again each tick while it holds.
        limit(fight)
        takeOn(npc)
        claim(npc)
    }

    /**
     * Keeps him down as in combat with his dream fighter (his target in the dream, else any player in it), as the quests'
     * FinaleOwner does: in single combat the game then refuses anyone else ("Someone else is fighting that."), and a
     * hit from outside the dream (a splash's 0 too, which goes through the hit hook as well) doesn't keep the dreamer
     * off him. Known: the Dorgeshuun special's guaranteed first hit never counts on him, since he always reads as
     * already fought by the dreamer.
     */
    private fun claim(npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target?.takeIf { inFight(it) }
        val dreamer = target ?: players.firstOrNull { it.isSlotAssigned && inFight(it) } ?: return
        npc.aggressivePlayer = dreamer.uid
        if (target != null) npc.lastCombat = maxOf(npc.lastCombat, dreamer.currentMapClock)
    }

    /**
     * With nobody to attack he takes on a player on the deck, wherever they stand. The engine's hunt looks by line of
     * sight from his south-west tile, which on the west side lies in the zone [places] made (blocked): there it finds
     * nobody. One closed deck: no sight is needed. As the hunt does, it passes over a player who isn't a target (logging
     * out, invisible, dead) and one with ::features "Monster aggression" off.
     */
    private fun takeOn(npc: Npc) {
        // A player outside the dream he turned on (one who hit him) he leaves at once.
        val target = (npc.interaction as? InteractionPlayer)?.target
        if (target != null && !inFight(target)) npc.resetMode()
        if (npc.interaction != null || npc.isDelayed) return
        val near = ArrayList<Player>()
        for (player in players) {
            if (!player.isValidTarget() || !inFight(player)) continue
            if (player.isFeatureOn(Feature.MonsterAggression)) near += player
        }
        if (near.isEmpty()) return
        npc.opPlayer2(near[random.of(near.size)], aiPlayers)
    }

    /**
     * After a bind only his fires; while a wave runs, no second wave and no pull (it could take a player out of the gap
     * just before the wave passes; the bomb after it stays); else none.
     */
    private fun limit(fight: Fight) {
        val names =
            when {
                fight.fireNext -> FIRES
                fight.phase == WATER && waves(fight.npc).any() -> spec.attacks.map { it.name }.toSet() - WAVES - PULL
                else -> null
            }
        BossAttackLimits.limit(fight.npc, names)
    }

    /* Phases */

    /** His phase by his hitpoints, as the engine's (the last threshold they are below). */
    private fun phaseByHp(npc: Npc): Int {
        val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
        return THRESHOLDS.indexOfLast { percent < it } + 1
    }

    private fun phase(fight: Fight) {
        val npc = fight.npc
        val phase = phaseByHp(npc)
        val left = fight.phase
        fight.phase = phase
        // Forced into the next phase, his armed traps go off where they lie; one not yet armed (its warning not yet
        // run) goes without a blast: none explodes unwarned.
        if (left == 0 && phase > 0) {
            for (trap in fight.traps.toList()) if (clock.cycle < trap.armedAt) defuse(fight, trap) else goOff(fight, trap)
        }
        // Out of phase 3 his waves still running end where they are: none hits anyone once he has moved on (Dragon
        // Slayer II's changes: "Fixed an issue where Galvek's waves were killing safe players as he changed phases").
        if (left == WATER && phase > WATER) endWaves(npc)
        if (phase == 0) {
            if (npc.transmog != null) npc.resetTransmog()
        } else {
            npc.transmog(npcTypes[GalvekNpcs.forms[phase]], Int.MAX_VALUE)
        }
    }

    private fun waves(npc: Npc): Sequence<Npc> =
        npcRepo.findAll(ZoneKey.from(npc.coords), WAVE_ZONES).filter { it.isSlotAssigned && it.type.id == GalvekNpcs.tsunami.id }

    private fun endWaves(npc: Npc) {
        for (wave in waves(npc).toList()) npcRepo.del(wave, Int.MAX_VALUE)
    }

    /* The bomb */

    private fun bomb(fight: Fight, target: Player) {
        val tile = target.coords
        worldRepo.projAnim(fight.npc, tile, GalvekSpots.bomb_travel, projanims.magic_spell)
        fight.bombs += (clock.cycle + BOMB_TICKS) to tile
        fight.bombsFired++
    }

    private fun landBombs(fight: Fight, now: Int) {
        if (fight.bombs.isEmpty()) return
        val due = fight.bombs.filter { it.first <= now }
        fight.bombs.removeAll(due)
        for ((_, tile) in due) {
            worldRepo.spotanimMap(GalvekSpots.boom, tile)
            for (player in players) {
                if (!player.isSlotAssigned || player.coords.level != tile.level || !inFight(player)) continue
                // Dragon Slayer II: 115 on it, 57 beside it.
                when (player.coords.chebyshevDistance(tile)) {
                    0 -> player.queueHit(fight.npc, 0, HitType.Typeless, BOMB_HIT)
                    1 -> player.queueHit(fight.npc, 0, HitType.Typeless, BOMB_BESIDE)
                }
            }
        }
    }

    /* Fire traps (phase 1) */

    private fun traps(fight: Fight) {
        // One set at a time: the same tiles each time.
        if (fight.traps.isNotEmpty()) return
        val until = clock.cycle + TRAP_FUSE_TICKS
        val armed = clock.cycle + TRAP_WARN_TICKS
        for (centre in TRAP_TILES) {
            val loc = runCatching { locRepo.add(centre, GalvekLocs.trap, TRAP_FUSE_TICKS + 1, LocAngle.West, LocShape.CentrepieceStraight) }.getOrNull()
            fight.traps += Trap(centre, armed, until, loc)
        }
        fight.trapsSet++
    }

    private fun tickTraps(fight: Fight, now: Int) {
        for (trap in fight.traps.toList()) {
            if (now < trap.armedAt) continue
            val near = players.any { it.isSlotAssigned && inFight(it) && it.coords.level == trap.centre.level && it.coords.chebyshevDistance(trap.centre) <= 1 }
            if (near || now >= trap.fuseEnds) goOff(fight, trap)
        }
    }

    /** [trap] goes without a blast. */
    private fun defuse(fight: Fight, trap: Trap) {
        if (!fight.traps.remove(trap)) return
        trap.loc?.let { runCatching { locRepo.del(it, Int.MAX_VALUE) } }
    }

    private fun goOff(fight: Fight, trap: Trap) {
        if (!fight.traps.remove(trap)) return
        fight.trapsGoneOff++
        trap.loc?.let { runCatching { locRepo.del(it, Int.MAX_VALUE) } }
        worldRepo.spotanimMap(GalvekSpots.boom, trap.centre)
        for (player in players) {
            if (!player.isSlotAssigned || player.coords.level != trap.centre.level || !inFight(player)) continue
            if (player.coords.chebyshevDistance(trap.centre) > 1) continue
            fight.trapHits++
            player.queueHit(fight.npc, 0, HitType.Typeless, random.of(0..TRAP_MAX))
        }
    }

    /* The gust (phase 2) */

    private fun wind(fight: Fight, target: Player) {
        val (serverDelay, _) = worldRepo.projAnim(fight.npc, target, GalvekSpots.wind_travel, projanims.magic_spell).durations
        fight.gusts += (clock.cycle + maxOf(1, serverDelay)) to target
    }

    private fun landGusts(fight: Fight, now: Int) {
        if (fight.gusts.isEmpty()) return
        val due = fight.gusts.filter { it.first <= now }
        fight.gusts.removeAll(due)
        for ((_, player) in due) {
            if (!player.isSlotAssigned || !inFight(player)) continue
            for (stat in WIND_STATS) player.statSub(stat, WIND_DRAIN, 0)
            player.runEnergy = player.runEnergy - player.runEnergy * WIND_ENERGY_PERCENT / 100
        }
    }

    /* The earth rock (phase 4) */

    private fun earth(fight: Fight, target: Player) {
        val tile = target.coords
        worldRepo.projAnim(fight.npc, tile, GalvekSpots.earth_travel, projanims.magic_spell)
        fight.rocks += Triple(clock.cycle + EARTH_TICKS, tile, target)
    }

    private fun landRocks(fight: Fight, now: Int) {
        if (fight.rocks.isEmpty()) return
        val due = fight.rocks.filter { it.first <= now }
        fight.rocks.removeAll(due)
        for ((_, tile, player) in due) {
            worldRepo.spotanimMap(GalvekSpots.earth_impact, tile)
            // "avoided by simply moving one square".
            if (!player.isSlotAssigned || player.coords != tile) continue
            if (player.freeze(BIND_TICKS, source = fight.npc, immunityTicks = 0, range = ARENA_REACH)) {
                fight.binds++
                fight.fireNext = true
                BossAttackLimits.limit(fight.npc, FIRES)
            }
        }
    }

    private fun clearFire(fight: Fight) {
        fight.fireNext = false
        limit(fight)
    }

    /* The pull */

    private fun pull(fight: Fight, target: Player) {
        val to = frontTile(fight.npc) ?: return
        worldRepo.spotanimMap(GalvekSpots.teleport, target.coords)
        PathingEntityCommon.telejump(target, collision, to)
    }

    /**
     * "In front of him" (an estimate): the deck tile beside his footprint nearest his middle, that a player can stand on.
     */
    public fun frontTile(npc: Npc): CoordGrid? {
        val size = npc.visType.size
        val sw = npc.coords
        val middle = sw.translate(size / 2, size / 2)
        var best: CoordGrid? = null
        var bestDistance = Int.MAX_VALUE
        for (x in DECK_X) for (z in DECK_Z) {
            val tile = CoordGrid(x, z, sw.level)
            val dx = maxOf(sw.x - x, 0, x - (sw.x + size - 1))
            val dz = maxOf(sw.z - z, 0, z - (sw.z + size - 1))
            if (maxOf(dx, dz) != 1 || collision.isWalkBlocked(tile)) continue
            val distance = (x - middle.x) * (x - middle.x) + (z - middle.z) * (z - middle.z)
            if (distance < bestDistance) {
                best = tile
                bestDistance = distance
            }
        }
        return best
    }

    public companion object {
        public const val KEY: String = "galvek"
        public const val PHASE_HOOK: String = "galvek_phase"
        public const val BOMB_HOOK: String = "galvek_bomb"
        public const val TRAPS_HOOK: String = "galvek_traps"
        public const val WIND_HOOK: String = "galvek_wind"
        public const val EARTH_HOOK: String = "galvek_earth"
        public const val PULL_HOOK: String = "galvek_pull"
        public const val HIT_HOOK: String = "galvek_hits"

        /** His water phase (phase 3), the one with the tsunami. */
        private const val WATER = 2
        /** Zones round him that hold every wave on the deck. */
        private const val WAVE_ZONES = 3

        /** His phase thresholds below the first (spec: 75, 50, 25). */
        private val THRESHOLDS = listOf(75, 50, 25)

        /** Dragon Slayer II's COMPLETE (content/quests DragonSlayerII): the dream is the post-quest fight. */
        public const val QUEST_COMPLETE: Int = 215

        /** The Pool of Dreams' side (our own: the tile west of the pool at 2466,2846), where the dream ends. */
        public val POOL: CoordGrid = CoordGrid(2465, 2846, 0)

        /** The deck (GalvekArenaTest: x 1626-1636, z 5711-5732, level 2). */
        public val DECK_X: IntRange = 1626..1636
        public val DECK_Z: IntRange = 5711..5732

        /** Estimate: the bomb lands 3 ticks after it is thrown (Vorkath's). */
        public const val BOMB_TICKS: Int = 3
        /** Dragon Slayer II: "up to 115 damage on direct hit and 57 if the player is within one tile". */
        public const val BOMB_HIT: Int = 115
        public const val BOMB_BESIDE: Int = 57

        /**
         * Estimates: the eight traps' middles, four down each side of the deck in front of him at the bow, with the
         * Wiki's "north-south line in front of him between the east and west traps" (x 1630-1632) clear; they go off
         * 30 ticks after they are set. The infobox's 121: "very likely instantly kill", rolled.
         */
        public val TRAP_TILES: List<CoordGrid> =
            listOf(5729, 5725, 5721, 5717).flatMap { z -> listOf(CoordGrid(1628, z, 2), CoordGrid(1634, z, 2)) }
        public const val TRAP_FUSE_TICKS: Int = 30
        /** Estimate: from appearing, 3 ticks before a trap can go off (a player where one appears walks out). */
        public const val TRAP_WARN_TICKS: Int = 3
        public const val TRAP_MAX: Int = 121

        /** Wiki: "drain the player's stats by 2 and run energy by 40%" (which stats: estimate, the five combat ones). */
        public const val WIND_DRAIN: Int = 2
        public const val WIND_ENERGY_PERCENT: Int = 40
        public val WIND_STATS: List<StatType> = listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)

        /** Estimates: the rock lands 3 ticks after it is thrown; "bound for several seconds": 8 ticks. */
        public const val EARTH_TICKS: Int = 3
        public const val BIND_TICKS: Int = 8

        /** How far from him the bind holds: the ship. */
        public const val ARENA_REACH: Int = 24

        /**
         * His hunt and chase range: every deck tile from each of his four places, measured from his south-west tile
         * (the farthest, the deck's south row from the bow, is 22 off).
         */
        public const val DECK_REACH: Int = 22

        /** Estimate: the winner goes back by the pool 6 ticks after the kill (his death over). */
        public const val RETURN_TICKS: Int = 6

        /** His two dragonfires (the spec's attack names): his attack after a bind. */
        public val FIRES: Set<String> = setOf("dragonfire", "pink_dragonfire")

        /** Hits he takes nothing from: a vengeance, and a thrall's (each Resurrect spell, ThrallScript). */
        private val REFLECTED =
            listOf(
                objs.spell_vengeance,
                objs.spell_resurrect_lesser_ghost, objs.spell_resurrect_lesser_skeleton, objs.spell_resurrect_lesser_zombie,
                objs.spell_resurrect_superior_ghost, objs.spell_resurrect_superior_skeleton, objs.spell_resurrect_superior_zombie,
                objs.spell_resurrect_greater_ghost, objs.spell_resurrect_greater_skeleton, objs.spell_resurrect_greater_zombie,
            )

        /** His two waves (the spec's attack names). */
        public val WAVES: Set<String> = setOf("tsunami_south", "tsunami_north")
        /** A tile's coordinate down to its zone's south-west (zones of 8 by 8). */
        private const val ZONE_MASK: Int = -8

        /** His pull to his front (the spec's attack name). */
        public const val PULL: String = "pull"

        /** The running script (tests). */
        @Volatile public var live: GalvekScript? = null

        /** Authored (not Wiki): the game's own line for another player's fight. */
        public const val OUTSIDE_LINE: String = "Someone else is fighting that."

        private val formIds: Set<Int> by lazy { GalvekNpcs.forms.map { it.id }.toSet() }

        /**
         * His hunt: a player outside the dream isn't his. By type (a veto sees no npc): a quest's own Galvek must take on
         * its player itself, not by the hunt.
         */
        private val OUTSIDE_HUNT = NpcHuntRules.HuntVeto { typeId, player -> typeId in formIds && live?.inFight(player) == false }

        /** Attack on him from outside the dream: refused with [OUTSIDE_LINE]. */
        private object OutsideAttack : OpInterceptors.NpcOp {
            override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean =
                op == InteractionOp.Op2 && npc.type.id in formIds && BossArenas.isBoss(npc) && live?.inFight(player) == false

            override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
                mes(OUTSIDE_LINE)
            }
        }
    }
}

/**
 * He never walks: he moves only between his four tiles (the spec's phases). Infobox "aggressive = Yes": he attacks a player
 * anywhere on the deck without being hit first, from the start and after every move. The default hunt range (5) didn't
 * reach the landing, 22 tiles from his south-west tile at the bow; his chase range from his spawn is the same.
 */
internal object GalvekNpcEditor : NpcEditor() {
    init {
        for (form in GalvekNpcs.forms) {
            edit(form) {
                wanderRange = 0
                moveRestrict = nomove
                huntRange = GalvekScript.DECK_REACH
                maxRange = GalvekScript.DECK_REACH
            }
        }
    }
}

internal object GalvekNpcs : NpcReferences() {
    val fire = find("galvek_fire")
    val wind = find("galvek_wind")
    val water = find("galvek_water")
    val earth = find("galvek_earth")
    /** The tsunami's wave (specs/galvek.toml's sweep). */
    val tsunami = find("galvek_tsunami")
    /** By phase: fire, air, water, earth. */
    val forms = listOf(fire, wind, water, earth)
}

internal object GalvekLocs : LocReferences() {
    val trap = find("galvek_bomb")
}

internal object GalvekSpots : SpotanimReferences() {
    val bomb_travel = find("galvek_area_travel")
    val boom = find("galvek_boom")
    val wind_travel = find("galvek_wind_proj")
    val earth_travel = find("galvek_earth_proj")
    val earth_impact = find("galvek_earth_impact")
    val teleport = find("galvek_teleport")
}

internal object GalvekVarBits : VarBitReferences() {
    val ds2 = find("ds2")
}
