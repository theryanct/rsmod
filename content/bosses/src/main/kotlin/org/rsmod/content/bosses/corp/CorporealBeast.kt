package org.rsmod.content.bosses.corp

import jakarta.inject.Inject
import java.util.IdentityHashMap
import kotlin.math.abs
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossSolo
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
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
 * The Corporeal Beast's own parts (specs/corporeal_beast.toml runs his stats, his melee and plain spell, the attack
 * weights, drops, the arena and [stats.solo]). Wiki "Corporeal Beast" and "Corporeal Beast/Strategies"; the shapes and
 * timings follow a reference build, each checked against the Wiki:
 * - `corp_drain`: his draining spell, up to [DRAIN_MAX]. When it lands (a 0 included) it drains Magic or Prayer by 1-2
 *   ("Your ... has been slightly drained!") and heals him half its damage.
 * - `corp_split`: his splitting spell at the player's tile, up to [SPLIT_MAX] there and [SPLIT_NEAR_MAX] beside it;
 *   then [SHARDS] splits fly to tiles within [SHARD_RADIUS], each up to [SHARD_MAX] there and [SHARD_NEAR_MAX] beside.
 * - Protect from Magic takes a third off each of his spells (the plain one by the spec's prayer_blocks).
 * - Every [TIMER_TICKS] ticks one timer: he stomps everyone under him for [STOMP_MIN]-[STOMP_MAX] (no prayer stops it);
 *   with nobody in his room he heals [EMPTY_HEAL_FIRST], then [EMPTY_HEAL_STEP] more each time in a row.
 * - Drained stats come back a level every [RESTORE_TICKS] ticks; [FULL_HEAL_TICKS] ticks after a player last hit him
 *   he is back to full hitpoints.
 * - The dark energy core: 1 in [CORE_ODDS] on a player hit of [CORE_MIN_HIT] or more, or as he attacks below half his
 *   hitpoints ("below 1,000": half of his 2,000; scaled with [stats.solo] to half of his scaled hitpoints). It jumps
 *   to the player furthest north (east breaks a tie), and every [LEECH_TICKS] ticks steals [LEECH_MIN]-[LEECH_MAX] from
 *   each player within a tile of it, healing him by that. With nobody beside it, it jumps again every other tick.
 * Every heal of his goes through [BossSolo.heal] (the spec's heal_percent).
 * In flight the core is hidden where it jumped from (no attack can start on it, and a hidden npc runs no queues: a hit
 * already on its way lands once it is shown, on its new tile). Killed, it drops its ashes and may come again.
 * Not built: "killed during a jump, it will not respawn for the remaining duration of the fight" (Wiki "Dark energy
 * core"): with the flight hidden, no hit lands mid-jump here; the poisoned core's slow leech, the elysian and
 * spectral spirit shields' effects on his hits, his attack waiting after the core goes out, the top-damager and the
 * 8+ player rules (see the spec).
 */
public class CorporealBeastScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val accuracy: AccuracyFormulae,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val projAnimTypes: ProjAnimTypeList,
) : PluginScript() {

    private class Fight {
        var ticks = 0
        var emptyHeals = 0
        var core: Core? = null
        /** The fight tick of the last player hit on him (his full heal comes [FULL_HEAL_TICKS] after it). */
        var lastAttackedAt = 0
    }

    private class Core(val npc: Npc) {
        var landsAt = 0
        var target: CoordGrid? = null
        var leechAt = 0
        var ticks = 0
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    override fun ScriptContext.startup() {
        BossArenas.onSpawn(KEY) { npc -> spawned(npc) }
        onAiTimer(CorpNpcs.beast) { tick(npc) }
        onModifyNpcHit(CorpNpcs.beast) {
            if (!hit.isFromPlayer) return@onModifyNpcHit
            fights[npc]?.let { it.lastAttackedAt = it.ticks }
            if (hit.damage >= CORE_MIN_HIT) maybeCore(npc)
        }
        onEvent<NpcAttackHitEvent> { if (isCorp(npc)) attacked(npc) }
        onEvent<BossHookEvent> {
            if (!isCorp(npc)) return@onEvent
            when (name) {
                DRAIN_HOOK -> drain(npc, target)
                SPLIT_HOOK -> split(npc, target)
                else -> return@onEvent
            }
            attacked(npc)
            answer()
        }
        onEvent<NpcKilledEvent> { if (isCorp(npc)) end(npc) }
        // The dark core never fights back when hit (it has no attack; maybeCore).
        onNpcQueue(CorpNpcs.dark_core, queues.com_retaliate_player) {}
        // The passage's Peek (Wiki update notes: it shows "the number of other players currently in the boss room").
        onOpLoc2(CorpLocs.passage) { mes(BossArenas.peekMessage(players.count { inRoom(it.coords) })) }
        // The private portal: on the live game 200,000 coins open an instance of his room for a clan (Wiki). Here
        // bosses cost nothing to enter and one player is the room's only visitor: it leads into his room, as the
        // passage does. Its Exit (the same option, shown inside an instance) never shows here.
        onOpLoc1(CorpLocs.private_portal) { telejump(ROOM_LAND) }
        live = this@CorporealBeastScript
    }

    private fun isCorp(npc: Npc): Boolean = npc.type.internalName == BEAST && BossArenas.isBoss(npc)

    private fun spawned(npc: Npc) {
        end(npc)
        fights[npc] = Fight()
        npc.aiTimer(1)
    }

    private fun end(npc: Npc) {
        fights.remove(npc)?.core?.let { removeCore(it) }
    }

    /* His spells */

    private fun drain(npc: Npc, target: Player) {
        val ticks = flight(npc, target.coords, CorpSpots.drain_travel)
        val landed = accuracy.rollMagicAccuracy(npc, target, random)
        val damage = prayed(target, if (landed) random.of(0, DRAIN_MAX) else 0)
        land(ticks) {
            // Not on a player who has left his room, nor from a dead beast (Wiki: since 21 September 2022 his spells
            // no longer follow a player out).
            if (!alive(npc) || !target.isValidTarget() || !inRoom(target.coords)) return@land
            // The hit as dealt (his solo share and the difficulty's taken, then capped at the player's hitpoints).
            val dealt = target.queueHit(npc, 1, HitType.Typeless, damage).damage
            if (!landed) return@land
            val prayer = random.of(2) == 0
            target.statSub(if (prayer) stats.prayer else stats.magic, random.of(DRAIN_LEVELS_MIN, DRAIN_LEVELS_MAX), 0)
            target.mes("Your ${if (prayer) "Prayer" else "Magic"} has been slightly drained!")
            heal(npc, dealt / 2)
        }
    }

    private fun split(npc: Npc, target: Player) {
        val tile = target.coords
        val ticks = flight(npc, tile, CorpSpots.split_travel)
        land(ticks) {
            if (!alive(npc)) return@land
            world.spotanimMap(CorpSpots.split_splash, tile, delay = HIT_SHOW_CYCLES)
            blast(npc, tile, SPLIT_MAX, SPLIT_NEAR_MAX)
            for (shard in shardTiles(tile)) {
                val proj = ProjAnim.fromCoordToCoord(tile, shard, CorpSpots.split_travel.id, projAnimTypes[projanims.magic_spell])
                world.projAnim(proj)
                land(maxOf(1, proj.durations.serverDelay)) { if (alive(npc)) blast(npc, shard, SHARD_MAX, SHARD_NEAR_MAX) }
            }
        }
    }

    /** The spell's projectile from him to [to]: the ticks until it lands. */
    private fun flight(npc: Npc, to: CoordGrid, spot: SpotanimType): Int =
        maxOf(1, world.projAnim(npc, to, spot, projanims.magic_spell).durations.serverDelay)

    /** Hits are queued a tick before they show. */
    private fun land(ticks: Int, action: () -> Unit) {
        if (ticks <= 1) action() else worldQueues.add(ticks - 1) { action() }
    }

    /** Up to [max] to each player on [tile] and [nearMax] to those beside it. */
    private fun blast(npc: Npc, tile: CoordGrid, max: Int, nearMax: Int) {
        for (victim in players) {
            if (!victim.isValidTarget() || victim.coords.level != tile.level) continue
            val reach = chebyshev(victim.coords, tile)
            if (reach > 1) continue
            val rolled = if (accuracy.rollMagicAccuracy(npc, victim, random)) random.of(0, if (reach == 0) max else nearMax) else 0
            victim.queueHit(npc, 1, HitType.Typeless, prayed(victim, rolled))
        }
    }

    /** [SHARDS] different walkable tiles in the square of [SHARD_RADIUS] round [centre], not the centre. */
    internal fun shardTiles(centre: CoordGrid): List<CoordGrid> {
        val tiles = ArrayList<CoordGrid>(SHARDS)
        var tries = 0
        while (tiles.size < SHARDS && tries++ < SHARD_TRIES) {
            val dx = random.of(-SHARD_RADIUS, SHARD_RADIUS)
            val dz = random.of(-SHARD_RADIUS, SHARD_RADIUS)
            if (dx == 0 && dz == 0) continue
            val tile = centre.translate(dx, dz)
            if (tile !in tiles && walkable(tile)) tiles += tile
        }
        return tiles
    }

    /** Protect from Magic keeps two thirds of a spell of his (Strategies: it "only reduces the damage by 33%"). */
    private fun prayed(target: Player, damage: Int): Int =
        if (target.vars[varbits.protect_from_magic] == 1) damage * PRAYED_KEEPS / PRAYED_OF else damage

    /* His timer */

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (!alive(npc)) return
        fight.ticks++
        // "It will fully heal after three minutes if no one has attacked it" (Strategies): to full, not a scaled heal.
        if (fight.ticks - fight.lastAttackedAt >= FULL_HEAL_TICKS) {
            npc.hitpoints = npc.baseHitpointsLvl
            fight.lastAttackedAt = fight.ticks
        }
        if (fight.ticks % RESTORE_TICKS == 0) restoreStats(npc)
        tendCore(npc, fight)
        if (fight.ticks % TIMER_TICKS != 0) return
        val inRoom = roomPlayers()
        stomp(npc, inRoom)
        if (inRoom.isEmpty()) {
            heal(npc, EMPTY_HEAL_FIRST + fight.emptyHeals * EMPTY_HEAL_STEP)
            fight.emptyHeals++
        } else {
            fight.emptyHeals = 0
        }
    }

    /** Everyone under him is trampled; no prayer stops it. */
    private fun stomp(npc: Npc, inRoom: List<Player>) {
        val victims = inRoom.filter { underneath(npc.coords, it.coords) }
        if (victims.isEmpty()) return
        npc.anim(CorpSeqs.stomp)
        for (victim in victims) {
            victim.queueHit(npc, 1, HitType.Typeless, random.of(STOMP_MIN, STOMP_MAX))
        }
    }

    /** A drained stat comes back a level (his hitpoints are the timer's heal and the engine's own regeneration). */
    private fun restoreStats(npc: Npc) {
        npc.attackLvl = step(npc.attackLvl, npc.baseAttackLvl)
        npc.strengthLvl = step(npc.strengthLvl, npc.baseStrengthLvl)
        npc.defenceLvl = step(npc.defenceLvl, npc.baseDefenceLvl)
        npc.rangedLvl = step(npc.rangedLvl, npc.baseRangedLvl)
        npc.magicLvl = step(npc.magicLvl, npc.baseMagicLvl)
    }

    private fun step(level: Int, base: Int): Int = level + (base - level).coerceIn(-1, 1)

    private fun heal(npc: Npc, amount: Int) {
        if (!alive(npc) || amount <= 0) return
        npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, amount))
    }

    /* The dark energy core */

    private fun attacked(npc: Npc) {
        if (npc.hitpoints * 2 < npc.baseHitpointsLvl) maybeCore(npc)
    }

    private fun maybeCore(npc: Npc) {
        val fight = fights[npc] ?: return
        if (fight.core != null || !alive(npc)) return
        if (!alwaysCore && random.of(CORE_ODDS) != 0) return
        val target = coreTarget(roomPlayers()) ?: return
        val origin = centreOf(npc.coords)
        val core = Npc(npcTypes[CorpNpcs.dark_core], origin)
        npcRepo.add(core, CORE_LIFE_TICKS)
        // It has no attack of its own (Wiki "Dark energy core": attack style None; its damage is the leech): no hunt
        // (the world's aggressive_npcs.tsv row would hunt and punch) and no retaliation (startup).
        core.setHunt(0)
        core.mode = NpcMode.None
        // Kept before the jump: a core that fails to jump is still the fight's (tendCore tidies it), never left behind.
        val kept = Core(core)
        fight.core = kept
        // His clock, not the new core's: it has had no tick yet (its own clock is still -1).
        jump(kept, origin, target.coords, npc.currentMapClock)
    }

    private fun tendCore(npc: Npc, fight: Fight) {
        val core = fight.core ?: return
        if (!core.npc.isSlotAssigned || core.npc.hitpoints <= 0) {
            // Killed (on the ground: hidden in flight it runs no queues, so a hit on its way lands after it is shown) it
            // drops its ashes (drop table 320) and may come again.
            fight.core = null
            return
        }
        val inRoom = roomPlayers()
        if (inRoom.isEmpty()) {
            removeCore(core)
            fight.core = null
            return
        }
        val now = npc.currentMapClock
        core.ticks++
        core.target?.let { at ->
            if (now < core.landsAt) return
            core.npc.teleport(collision, at)
            core.target = null
            core.leechAt = now + LEECH_TICKS
            return
        }
        val beside = inRoom.filter { chebyshev(it.coords, core.npc.coords) <= 1 }
        if (beside.isNotEmpty()) {
            if (now < core.leechAt) return
            core.leechAt = now + LEECH_TICKS
            for (player in beside) {
                if (player.hitpoints <= 0) continue
                // Dealt as his (the beast the source): his solo share and the difficulty's apply as to his own hits.
                val amount = player.queueHit(npc, 1, HitType.Typeless, random.of(LEECH_MIN, LEECH_MAX)).damage
                if (amount <= 0) continue
                heal(npc, amount)
                player.mes("The dark core creature steals some life from you for its master.")
            }
            return
        }
        if (core.ticks % 2 == 0) coreTarget(inRoom)?.let { jump(core, core.npc.coords, it.coords, now) }
    }

    /**
     * Off it flies to [to], out of sight until it lands: jumping at [now] (his clock), it lands at now + [flightTicks]
     * (tendCore moves it then) and is shown a tick later (NpcRepository's reveal, the same map clock).
     */
    private fun jump(core: Core, from: CoordGrid, to: CoordGrid, now: Int) {
        val cycles = jumpCycles(from, to)
        val proj = ProjAnim.fromCoordToCoord(from, to, CorpSpots.core_jump.id, projAnimTypes[projanims.magic_spell])
        world.projAnim(proj.copy(startTime = 0, endTime = cycles, startHeight = 0, endHeight = 0))
        val ticks = flightTicks(from, to)
        // Out of sight until it lands, where it stands: hidden, not moved a level up (that level of his cave has no map,
        // and a move there threw). Shown again a tick after tendCore moves it onto the target's tile.
        npcRepo.hide(core.npc, ticks + 1)
        core.landsAt = now + ticks
        core.target = to
    }

    private fun removeCore(core: Core) {
        if (core.npc.isSlotAssigned) npcRepo.del(core.npc, Int.MAX_VALUE)
    }

    /** The player furthest north, east breaking a tie (Strategies: "the northernmost player"). */
    private fun coreTarget(inRoom: List<Player>): Player? = inRoom.maxWithOrNull(compareBy<Player>({ it.coords.z }, { it.coords.x }))

    /* The room */

    private fun roomPlayers(): List<Player> = players.filter { it.isValidTarget() && inRoom(it.coords) }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun walkable(tile: CoordGrid): Boolean =
        collision.isZoneAllocated(tile.x, tile.z, tile.level) &&
            (collision[tile.x, tile.z, tile.level] and CollisionFlag.BLOCK_WALK) == 0

    /** The dark core in [npc]'s fight (tests). */
    public fun coreOf(npc: Npc): Npc? = fights[npc]?.core?.npc

    /** Whether [npc]'s core is mid-jump (tests). */
    public fun coreJumping(npc: Npc): Boolean = fights[npc]?.core?.target != null

    public companion object {
        public const val KEY: String = "corporeal_beast"
        public const val BEAST: String = "corp_beast"
        public const val DRAIN_HOOK: String = "corp_drain"
        public const val SPLIT_HOOK: String = "corp_split"

        /** The running script (tests). */
        public var live: CorporealBeastScript? = null

        /** Tests: the core comes on every chance, without its 1 in [CORE_ODDS] roll. */
        public var alwaysCore: Boolean = false

        public const val DRAIN_MAX: Int = 55
        public const val DRAIN_LEVELS_MIN: Int = 1
        public const val DRAIN_LEVELS_MAX: Int = 2
        public const val SPLIT_MAX: Int = 40
        public const val SPLIT_NEAR_MAX: Int = 30
        public const val SHARD_MAX: Int = 30
        public const val SHARD_NEAR_MAX: Int = 20
        public const val SHARDS: Int = 6
        public const val SHARD_RADIUS: Int = 3
        private const val SHARD_TRIES = 100
        public const val PRAYED_KEEPS: Int = 2
        public const val PRAYED_OF: Int = 3

        public const val TIMER_TICKS: Int = 7
        public const val STOMP_MIN: Int = 30
        public const val STOMP_MAX: Int = 51
        public const val EMPTY_HEAL_FIRST: Int = 75
        public const val EMPTY_HEAL_STEP: Int = 10
        public const val RESTORE_TICKS: Int = 20
        /** Three minutes. */
        public const val FULL_HEAL_TICKS: Int = 300

        public const val CORE_ODDS: Int = 8
        public const val CORE_MIN_HIT: Int = 32
        public const val LEECH_TICKS: Int = 2
        public const val LEECH_MIN: Int = 5
        public const val LEECH_MAX: Int = 13
        private const val CORE_LIFE_TICKS = 6000

        private const val HIT_SHOW_CYCLES = 30
        private const val CYCLES_PER_TICK = 30
        private const val SIZE = 5

        /** The passage's landing on his side (loc_transports_hand.tsv): where the private portal leads too. */
        public val ROOM_LAND: CoordGrid = CoordGrid(2974, 4256, 2)

        /** His room, east of the passage (the lobby, x 2964-2970, is outside it). */
        public fun inRoom(c: CoordGrid): Boolean = c.level == 2 && c.x in 2974..2998 && c.z in 4243..4268

        public fun centreOf(sw: CoordGrid): CoordGrid = sw.translate(SIZE / 2, SIZE / 2)

        public fun chebyshev(a: CoordGrid, b: CoordGrid): Int = maxOf(abs(a.x - b.x), abs(a.z - b.z))

        public fun underneath(beast: CoordGrid, p: CoordGrid): Boolean =
            p.level == beast.level && p.x >= beast.x && p.x < beast.x + SIZE && p.z >= beast.z && p.z < beast.z + SIZE

        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }

        private fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()

        /** The core's jump in client cycles: the spec's estimate, a base and so much a 3 tiles. */
        private fun jumpCycles(from: CoordGrid, to: CoordGrid): Int =
            estimate("core_jump_base") + (chebyshev(from, to) + 2) / 3 * estimate("core_jump_per_3")

        /** Ticks from the jump to its landing: the flight rounded up, and a tick (tests read it). */
        public fun flightTicks(from: CoordGrid, to: CoordGrid): Int = (jumpCycles(from, to) + CYCLES_PER_TICK - 1) / CYCLES_PER_TICK + 1
    }
}

internal object CorpLocs : LocReferences() {
    /** The passage between the lobby and his room (Go-through: loc_transports_hand.tsv; Peek: here). */
    val passage = find("corp_beast_entrance")
    val private_portal = find("corp_privateportal")
}

internal object CorpNpcs : NpcReferences() {
    val beast = find("corp_beast")
    val dark_core = find("dark_core")
}

internal object CorpSeqs : SeqReferences() {
    val stomp = find("corp_double_stomp")
}

internal object CorpSpots : SpotanimReferences() {
    val drain_travel = find("corp_spirit_beast_weak_proj")
    val split_travel = find("corp_spirit_beast_mid_proj")
    val split_splash = find("corp_magic_splash")
    val core_jump = find("dark_core_jump")
}
