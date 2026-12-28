package org.rsmod.content.bosses.wildspiders

import jakarta.inject.Inject
import java.util.ArrayDeque
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.random.shuffledBySeed
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Venenatis and Spindel (OSRS Wiki "Venenatis", "Venenatis/Strategies", "Spindel", "Venenatis'
 * Spiderling (monster)"): the hook `wild_spider_attacks` of specs/venenatis.toml and
 * specs/spindel.toml. Arenas, stats, drops and KC come from the specs; per spider only the numbers
 * differ ([Spider]):
 * - Melee against a player she can reach, otherwise "8 range attacks, followed by 8 magic attacks"
 *   (Strategies), repeating.
 * - "She will spawn spiderlings on the 1st range attack in cycle" (two: "begins by summoning two
 *   spiderlings"; Spindel "is limited to a maximum of 10"). Spiderlings drain 1 prayer per attack
 *   "regardless if it hits or not"; while any live her ranged/magic max hit rises and protection
 *   prayers leak (spec `[estimates]`: the Wiki gives no numbers).
 * - "deploy her web attack on the 3rd mage attack in the cycle": a 7x5 web at the target's tile;
 *   "any player caught in it will take rapid hits of 3 damage, have their prayer drained by 3, and
 *   run energy by 10" (every `web_hit_every` ticks for `web_ticks`, estimates).
 * Not built: her shuffling to a new spot every four attacks and the 10+ player variant.
 */
public class WildSpidersScript
@Inject
constructor(
    private val random: GameRandom,
    private val mapClock: MapClock,
    private val npcList: NpcList,
    private val players: PlayerList,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val worldRepo: WorldRepository,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private class Spider(
        val key: String,
        val npc: String,
        val spiderling: String,
        val rangedMax: Int,
        val magicMax: Int,
        val speed: Int,
    )

    private class State(
        /** Ranged/magic attacks made: the cycle position is `attacks % CYCLE`. */
        var attacks: Int = 0,
        val spiderlings: MutableList<Npc> = ArrayList(),
        /** The live web: its tiles and ticks left. */
        var web: Set<CoordGrid> = emptySet(),
        var webTicks: Int = 0,
        var webQueued: Boolean = false,
    )

    private class Estimates(val pierce: Int, val bonus: Int, val webTicks: Int, val webEvery: Int)

    private val states = IdentityHashMap<Npc, State>()
    private val specs: Map<String, BossSpec> by lazy { BossSpecLoader.loadAll().filter { it.key in KEYS }.associateBy { it.npc.main } }
    private val estimates = HashMap<String, Estimates>()

    /** Rolled (pre-prayer) damage per (spider, target, style), consumed by the hit modifier in order. */
    private val pending = HashMap<Triple<Int, Int, HitType>, ArrayDeque<Int>>()

    override fun ScriptContext.startup() {
        for (spider in SPIDERS) NpcAttackChoosers.register(spider.npc) { npc, target -> chooseAttack(spider, npc, target) }
        PlayerHitModifiers.register { target -> pierce(this, target) }
        onEvent<NpcAttackHitEvent> {
            val name = npc.type.internalName
            if (SPIDERS.any { it.spiderling == name }) {
                // "drain prayer by 1 for every attack regardless if it hits or not".
                target.statSub(stats.prayer, constant = SPIDERLING_PRAYER_DRAIN, percent = 0)
                return@onEvent
            }
            if (spiderOf(npc) == null || type == HitType.Melee) return@onEvent
            pending.getOrPut(Triple(npc.slotId, target.slotId, type)) { ArrayDeque() }.addLast(damage)
        }
        onEvent<NpcKilledEvent> { if (spiderOf(npc) != null) clear(npc) }
        for (spider in SPIDERS) BossArenas.onReset(spider.key) { for (npc in states.keys.filter { it.type.internalName == spider.npc }) clear(npc) }
        onNpcQueueWithArgs<CoordGrid>(SpiderQueues.web) { webLands(npc, it.args) }
        onNpcTimer(SpiderTimers.web_tick) { webTick(npc) }
    }

    private fun spiderOf(npc: Npc): Spider? = SPIDERS.firstOrNull { it.npc == npc.type.internalName }?.takeIf { BossArenas.isBoss(npc) }

    private fun estimates(spider: Spider): Estimates =
        estimates.getOrPut(spider.key) {
            val e = checkNotNull(specs[spider.npc]) { "no boss spec for ${spider.npc}" }.estimates
            fun int(k: String) = (e[k] as Number).toInt()
            Estimates(int("spiderling_prayer_pierce_percent"), int("spiderling_max_hit_bonus"), int("web_ticks"), int("web_hit_every"))
        }

    /* Attack choice */

    private fun chooseAttack(spider: Spider, npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        if (NpcAttackChoosers.meleeReach(npc, target)) return NpcAttackChoice.Melee()
        val state = states.getOrPut(npc) { State() }
        // NvPCombatScript asks every tick; only an attack that swings now (its actionDelay is up)
        // counts toward the 8+8 cycle, summons or webs.
        val ready = npc.actionDelay <= mapClock.cycle
        val at = state.attacks % CYCLE
        if (ready) state.attacks++
        val forced = WildSpiders.forcePhase
        val ranged = forced?.let { it == HitType.Ranged } ?: (at < PHASE)
        val bonus = estimates(spider).bonus * liveSpiderlings(state)
        if (ranged) {
            if (ready && (at == SPIDERLING_ATTACK || WildSpiders.forceSpiderlings)) summon(spider, npc, target, state)
            return NpcAttackChoice.Ranged(
                maxHit = spider.rangedMax + bonus,
                speed = spider.speed,
                anim = SpiderSeqs.ranged,
                impact = SpiderSpots.ranged_impact,
                travel = SpiderSpots.ranged_projectile,
            )
        }
        if (ready && (at == WEB_ATTACK || WildSpiders.forceWeb)) {
            return NpcAttackChoice.Special(spider.speed) { boss, player -> sendWeb(boss, player) }
        }
        return NpcAttackChoice.Magic(
            maxHit = spider.magicMax + bonus,
            speed = spider.speed,
            anim = SpiderSeqs.magic,
            impact = SpiderSpots.magic_impact,
            travel = SpiderSpots.magic_projectile,
        )
    }

    /* Prayer leaks while spiderlings live */

    private fun pierce(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc || (hit.type != HitType.Ranged && hit.type != HitType.Magic)) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        val spider = SPIDERS.firstOrNull { it.npc == npc.type.internalName } ?: return
        val rolled = pending[Triple(slot, target.slotId, hit.type)]?.pollFirst() ?: return
        if (rolled <= 0 || !prayed(target, hit.type)) return
        val live = states[npc]?.let(::liveSpiderlings) ?: 0
        if (live == 0) return
        val percent = minOf(100, live * estimates(spider).pierce)
        hit.damage = rolled * percent / 100
    }

    private fun prayed(target: Player, type: HitType): Boolean =
        when (type) {
            HitType.Ranged -> target.vars[varbits.protect_from_missiles] == 1
            HitType.Magic -> target.vars[varbits.protect_from_magic] == 1
            else -> false
        }

    /* Spiderlings */

    private fun summon(spider: Spider, npc: Npc, target: Player, state: State) {
        state.spiderlings.removeAll { !alive(it) }
        val room = MAX_SPIDERLINGS - state.spiderlings.size
        if (room <= 0) return
        val type = npcTypes[SpiderNpcs.byName.getValue(spider.spiderling)]
        for (spot in spotsAround(npc).shuffledBySeed(random.of(Int.MAX_VALUE).toLong()).take(minOf(SPIDERLINGS_PER_SUMMON, room))) {
            val spiderling = Npc(type, spot)
            npcRepo.add(spiderling, SPIDERLING_TICKS)
            spiderling.opPlayer2(target, aiInteractions)
            state.spiderlings += spiderling
        }
        WildSpiders.lastSpiderlings.clear()
        WildSpiders.lastSpiderlings += state.spiderlings
    }

    private fun liveSpiderlings(state: State): Int = state.spiderlings.count(::alive)

    /** Free tiles in the ring just outside her footprint. */
    private fun spotsAround(npc: Npc): List<CoordGrid> {
        val size = npc.visType.size
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = npc.coords.translate(x, z)
            if (collision.isZoneAllocated(c.x, c.z, c.level) && collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    /* The sticky web */

    private fun sendWeb(npc: Npc, target: Player) {
        npc.anim(SpiderSeqs.magic)
        target.spotanim(SpiderSpots.web_projectile)
        npc.queue(SpiderQueues.web, WEB_FLIGHT_TICKS, target.coords)
    }

    private fun webLands(npc: Npc, center: CoordGrid) {
        val spider = spiderOf(npc) ?: return
        if (npc.hitpoints <= 0) return
        val state = states.getOrPut(npc) { State() }
        val e = estimates(spider)
        val tiles = HashSet<CoordGrid>()
        for (dx in -WEB_HALF_WIDTH..WEB_HALF_WIDTH) for (dz in -WEB_HALF_LENGTH..WEB_HALF_LENGTH) {
            val c = center.translate(dx, dz)
            if (!collision.isZoneAllocated(c.x, c.z, c.level) || collision[c.x, c.z, c.level] and BLOCKING != 0) continue
            tiles += c
            locRepo.add(c, locTypes[SpiderLocs.web], e.webTicks, LocAngle.West, LocShape.GroundDecor)
        }
        worldRepo.spotanimMap(SpiderSpots.web_impact, center)
        state.web = tiles
        state.webTicks = e.webTicks
        WildSpiders.lastWeb.clear()
        WildSpiders.lastWeb += tiles
        if (!state.webQueued) {
            state.webQueued = true
            // A repeating npc timer, not a queue re-added from its own handler: that re-ran inside one tick
            // while another queue was pending and could hang the server (CI 48169149068, Zulrah).
            npc.timer(SpiderTimers.web_tick, 1)
        }
    }

    private fun webTick(npc: Npc) {
        val state = states[npc] ?: return npc.clearTimer(SpiderTimers.web_tick)
        val spider = spiderOf(npc)
        state.webTicks--
        if (spider == null || npc.hitpoints <= 0 || state.webTicks < 0) {
            state.web = emptySet()
            state.webQueued = false
            npc.clearTimer(SpiderTimers.web_tick)
            return
        }
        val e = estimates(spider)
        if (state.webTicks % e.webEvery == 0) {
            for (player in players) {
                if (player.coords !in state.web) continue
                player.queueHit(delay = 0, type = HitType.Typeless, damage = WEB_DAMAGE)
                player.statSub(stats.prayer, constant = WEB_PRAYER_DRAIN, percent = 0)
                player.runEnergy = maxOf(0, player.runEnergy - WEB_RUN_DRAIN)
                player.mes("You're stuck in the sticky web!") // Authored (not Wiki).
            }
        }
    }

    private fun clear(npc: Npc) {
        val state = states.remove(npc) ?: return
        for (spiderling in state.spiderlings) if (alive(spiderling)) npcRepo.del(spiderling, Int.MAX_VALUE)
        pending.keys.removeAll { it.first == npc.slotId }
    }

    private companion object {
        val KEYS = setOf("venenatis", "spindel")
        /** Wiki infoboxes: max hits (ranged, magic) and attack speed 4. */
        val SPIDERS =
            listOf(
                Spider(key = "venenatis", npc = "venenatis", spiderling = "venenatis_spiderling", rangedMax = 35, magicMax = 30, speed = 4),
                Spider(key = "spindel", npc = "venenatis_singles", spiderling = "spindel_spiderling", rangedMax = 31, magicMax = 24, speed = 4),
            )
        /** "8 range attacks, followed by 8 magic attacks". */
        const val PHASE = 8
        const val CYCLE = PHASE * 2
        /** "on the 1st range attack in cycle" / "on the 3rd mage attack in the cycle" (0-based). */
        const val SPIDERLING_ATTACK = 0
        const val WEB_ATTACK = PHASE + 2
        /** "begins by summoning two spiderlings"; Spindel "is limited to a maximum of 10". */
        const val SPIDERLINGS_PER_SUMMON = 2
        const val MAX_SPIDERLINGS = 10
        const val SPIDERLING_PRAYER_DRAIN = 1
        /** A spiderling's lifetime if nobody kills it (authored; the fight's own length). */
        const val SPIDERLING_TICKS = 500
        /** "It will then expand into a 7x5 AoE ... rapid hits of 3 damage, ... prayer drained by 3, and run energy by 10". */
        const val WEB_HALF_WIDTH = 3
        const val WEB_HALF_LENGTH = 2
        const val WEB_DAMAGE = 3
        const val WEB_PRAYER_DRAIN = 3
        /** 10% of run energy (`constants.run_max_energy` is 100%). */
        const val WEB_RUN_DRAIN = constants.run_max_energy / 10
        /** The web's flight before it spreads (estimate). */
        const val WEB_FLIGHT_TICKS = 2
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** Test seams. */
public object WildSpiders {
    /** Ranged or Magic forces that phase for every non-melee attack; null follows the cycle. */
    @Volatile public var forcePhase: HitType? = null
    /** Every ranged attack summons spiderlings / every magic attack is the web. */
    @Volatile public var forceSpiderlings: Boolean = false
    @Volatile public var forceWeb: Boolean = false
    public val lastSpiderlings: MutableList<Npc> = ArrayList()
    public val lastWeb: MutableList<CoordGrid> = ArrayList()
}

internal object SpiderQueues : QueueReferences() {
    /** Custom queue (65526, skilling range): the sticky web landing. */
    val web = find("wild_spider_web")
}

internal object SpiderTimers : TimerReferences() {
    /** Custom timer (65795, world range): the sticky web's per-tick check. */
    val web_tick = find("wild_spider_web_timer")
}

internal object SpiderNpcs : NpcReferences() {
    val byName = mapOf("venenatis_spiderling" to find("venenatis_spiderling"), "spindel_spiderling" to find("spindel_spiderling"))
}

internal object SpiderLocs : LocReferences() {
    val web = find("venenatis_webbed_floor")
}

internal object SpiderSeqs : SeqReferences() {
    val ranged = find("npc_venenatis_ranged_01")
    val magic = find("npc_venenatis_magic_01")
}

internal object SpiderSpots : SpotanimReferences() {
    val ranged_projectile = find("fx_venenatis_ranged_projectile")
    val ranged_impact = find("fx_venenatis_ranged_impact")
    val magic_projectile = find("fx_venenatis_magic_projectile")
    val magic_impact = find("fx_venenatis_magic_impact")
    val web_projectile = find("fx_venenatis_web_projectile")
    val web_impact = find("fx_venenatis_web_impact")
}
