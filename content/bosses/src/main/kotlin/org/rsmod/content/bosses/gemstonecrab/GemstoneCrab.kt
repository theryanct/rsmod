package org.rsmod.content.bosses.gemstonecrab

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlin.math.abs
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDropTables
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.headbar.headbarFill
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.tools.bestTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.content.ContentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.content.bosses.toolkit.BossTopDamage
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.headbar.Headbar
import org.rsmod.game.hit.HitType
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/** The spec's key and his npc (specs/gemstone_crab.toml). */
public const val GEMSTONE_CRAB: String = "gemstone_crab"

/**
 * The Gemstone Crab (specs/gemstone_crab.toml; Wiki "Gemstone Crab", "Gemstone Crab/Strategies"), a world boss of the
 * Tlati Rainforest. The toolkit keeps him at full health (`undying`) and counts each player's damage
 * (`top_damage_reward`); this script, his hook gemstone_crab_attacks, runs the rest:
 *
 * - He stands at one of his three [GemstoneCrabState.NESTS] for [GemstoneCrabState.STAY_TICKS] ("remains stationary for
 *   approximately 10 minutes"); his health bar shows the time left, not damage ("depletes over time").
 * - Every attack's speed he hits the players in the quadrant he faces, with an accuracy roll, up to his max hit (1);
 *   the centre tile under him is safe. After `turn_attacks` attacks (an estimate) he faces another quadrant.
 * - Then he burrows: players under him are shoved out to the nearest free tile ("The burrowing crab forces you out of
 *   its way."); once his burrow animation is done he goes, his shell is left for the top 16 (the toolkit's
 *   [BossTopDamage.leave]), and 30 ticks after the burrow began he comes up at another nest.
 * - His nests are multi-combat (multiway.json, "Gemstone Crab nest"; the box is an estimate).
 * - Each nest's cave ("Crawl-through") leads beside the nest he is at, or will come up at.
 * - The shell's Mine: a top-16 player with a pickaxe and three free slots mines three gems (drop_tables.tsv 14780,
 *   rolls 3), "even if the shell disappears while mining".
 *
 * Not built (named gaps): Ru Merald's talk and Directions, his kill count, the gem bag's silent mining, and the
 * Wiki's rare bug of coming up at the same nest.
 */
public class GemstoneCrabScript
@Inject
constructor(
    private val state: GemstoneCrabState,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val accuracy: AccuracyFormulae,
    private val random: GameRandom,
    private val drops: NpcDropTables,
    private val topDamage: BossTopDamage,
    private val seqTypes: SeqTypeList,
) : PluginScript() {
    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(GEMSTONE_CRAB)
        state.reset()
        // He never retaliates by the default rules: his attacks are this script's.
        onNpcQueue(CrabNpcs.crab, queues.com_retaliate_player) {}
        BossHitHooks.register(GEMSTONE_CRAB, "gemstone_crab_attacks") { showTime(npc) }
        onEvent<GameLifecycle.LateCycle> { tick() }
        onOpLoc1(CrabLocs.cave) { crawl() }
        onOpNpc1(CrabNpcs.remains) { mine(it.npc) }
    }

    private fun tick() {
        val crab = state.crab
        if (crab == null) {
            if (state.ticks++ >= state.awayTicks) spawn(state.nest)
            return
        }
        if (!crab.isSlotAssigned) {
            state.crab = null
            return
        }
        if (state.leaving > 0) {
            // His burrow animation plays out before he goes.
            if (--state.leaving == 0) leave(crab)
            return
        }
        state.ticks++
        if (state.ticks >= GemstoneCrabState.STAY_TICKS) {
            burrow(crab)
            return
        }
        if (state.ticks % attack.speed == 0) {
            hitQuadrant(crab)
            if (++state.attacks % turnAttacks == 0) turn(crab)
        }
        if (state.ticks % BAR_TICKS == 0) showTime(crab)
    }

    private val attack
        get() = spec.attacks.first()

    private val turnAttacks: Int
        get() = (spec.estimates["turn_attacks"] as Number).toInt()

    private fun spawn(nest: Int) {
        val crab = Npc(npcTypes[CrabNpcs.crab], GemstoneCrabState.NESTS[nest].southWest)
        npcRepo.add(crab, Int.MAX_VALUE)
        crab.setHunt(0)
        crab.mode = NpcMode.None
        crab.anim(CrabSeqs.spawn)
        state.crab = crab
        state.ticks = 0
        state.attacks = 0
        state.facing = Quadrant.entries[random.of(0, Quadrant.entries.size - 1)]
        face(crab)
        showTime(crab)
    }

    /** His bar: the share of his stay that is left. */
    private fun showTime(crab: Npc) {
        val bar = crab.visHeadbar(params.headbar)
        val left = (GemstoneCrabState.STAY_TICKS - state.ticks).coerceAtLeast(0)
        val fill = headbarFill(bar.segments, left, GemstoneCrabState.STAY_TICKS)
        crab.showHeadbar(Headbar.fromNoSource(bar.id, bar.id, fill, fill, 0, 0))
    }

    private fun hitQuadrant(crab: Npc) {
        crab.anim(CrabSeqs.attack)
        for (player in inQuadrant(crab, state.facing)) {
            val lands = accuracy.rollMeleeAccuracy(crab, player, MeleeAttackType.Crush, random)
            player.queueHit(crab, 1, HitType.Melee, if (lands) random.of(0, attack.maxHit) else 0)
        }
    }

    /** The players his attack on [quadrant] reaches: beside or under him on that side, never on his centre tile. */
    internal fun inQuadrant(crab: Npc, quadrant: Quadrant): List<Player> =
        players.filter { it.coords.level == crab.coords.level && quadrantOf(crab, it.coords, attack.range) == quadrant }

    private fun turn(crab: Npc) {
        state.facing = Quadrant.entries.filter { it != state.facing }[random.of(0, Quadrant.entries.size - 2)]
        face(crab)
    }

    private fun face(crab: Npc) {
        val centre = centre(crab)
        crab.faceSquare(CoordGrid(centre.x + state.facing.dx * FACE_DISTANCE, centre.z + state.facing.dz * FACE_DISTANCE, centre.level))
    }

    /** He starts to burrow: the players under him are shoved out, and he goes once his animation is done ([leave]). */
    private fun burrow(crab: Npc) {
        for (player in players) {
            if (player.coords.level != crab.coords.level || !under(crab, player.coords)) continue
            PathingEntityCommon.telejump(player, collision, freeOutside(crab, player.coords))
            player.mes("The burrowing crab forces you out of its way.")
        }
        crab.anim(CrabSeqs.burrow)
        state.leaving = burrowAnimTicks()
    }

    /** The ticks of his burrow animation; [BURROW_ANIM_TICKS] (an estimate) if the cache gives it none. */
    private fun burrowAnimTicks(): Int = seqTypes[CrabSeqs.burrow].tickDuration.takeIf { it > 0 } ?: BURROW_ANIM_TICKS

    /** The nearest free tile beside him out from [at] ([outside]), or the nearest free one round it; else [outside]. */
    private fun freeOutside(crab: Npc, at: CoordGrid): CoordGrid {
        val first = outside(crab, at)
        fun free(tile: CoordGrid): Boolean =
            !under(crab, tile) && collision.isZoneValid(tile) && collision[tile.x, tile.z, tile.level] and BLOCKED == 0
        if (free(first)) return first
        for (r in 1..SHOVE_RADIUS) {
            val ring = (-r..r).flatMap { dx -> (-r..r).map { dz -> first.translate(dx, dz) } }.filter { maxOf(abs(it.x - first.x), abs(it.z - first.z)) == r }
            ring.filter(::free).minByOrNull { abs(it.x - at.x) + abs(it.z - at.z) }?.let { return it }
        }
        return first
    }

    /** His burrow animation is done: his shell is left for the top players, and he is away for the rest of the burrow. */
    private fun leave(crab: Npc) {
        val left = topDamage.leave(crab)
        if (left != null) {
            state.shell = left.remains
            for (player in left.rewarded.filter { it.isSlotAssigned }) player.mes("<col=006000>You gained enough understanding of the crab to mine from its remains.</col>")
            announce(left.ranked)
        }
        npcRepo.del(crab, Int.MAX_VALUE)
        state.crab = null
        state.ticks = 0
        // "about 18 seconds (or 30 ticks) to burrow away ... and respawn": from the start of the burrow.
        state.awayTicks = (GemstoneCrabState.BURROW_TICKS - burrowAnimTicks()).coerceAtLeast(1)
        state.nest = next(state.nest)
    }

    /** "The top 3 players ... recognised in a chat message as the top crab crushers"; under 5 damagers, only one. */
    private fun announce(ranked: List<Player>) {
        if (ranked.isEmpty()) return
        val top = ranked.take(if (ranked.size < CRUSHERS_MIN_PLAYERS) 1 else CRUSHERS)
        // Authored: the Wiki gives the idea, not the words.
        val text =
            if (top.size == 1) "The top crab crusher was ${top[0].displayName}."
            else "The top crab crushers were ${top.joinToString(", ") { it.displayName }}."
        // Only to the players still in the world.
        for (player in ranked.filter { it.isSlotAssigned }) player.mes(text)
    }

    /** Another nest than [current]. */
    private fun next(current: Int): Int {
        val others = GemstoneCrabState.NESTS.indices.filter { it != current }
        return others[random.of(0, others.size - 1)]
    }

    private suspend fun ProtectedAccess.crawl() {
        // "These caves always lead to its current location" (or where he comes up next, between fights).
        val nest = GemstoneCrabState.NESTS[state.nest]
        delay(1)
        telejumpNear(nest.landing)
    }

    private suspend fun ProtectedAccess.mine(remains: Npc) {
        if (!topDamage.mayTake(remains, player)) {
            mes("Your understanding of the gemstone crab is not great enough to mine its shell.")
            return
        }
        val pickaxe =
            player.bestTool(
                objTypes,
                usable = { it.isContentType(CrabContent.pickaxe) && player.miningLvl >= it.param(params.levelrequire) },
                rank = { it.param(params.levelrequire) },
            )
        if (pickaxe == null) {
            // Authored: the Wiki names the tool, not the message.
            mes("You need a pickaxe to mine the crab's shell.")
            return
        }
        if (inv.freeSpace() < GEMS) {
            // Authored.
            mes("You need $GEMS free inventory spaces to mine the crab's shell.")
            return
        }
        anim(objTypes[pickaxe].param(params.skill_anim))
        delay(MINE_TICKS)
        // Taken after the swing, once: the share outlives the shell ("Players will always obtain 3 gems, even if the
        // shell disappears while mining"). A logout during the swing gets nothing and loses the share
        // (BossTopDamage.forget); a second click finds it taken.
        if (!topDamage.take(remains, player)) return
        for ((gem, count) in drops.roll(remains.type.id).orEmpty()) {
            invAdd(inv, gem, count)
            mes("You mine an ${gem.name.lowercase()} from the crab shell.")
        }
    }

    internal companion object {
        /** His bar is redrawn this often, and after every hit (the hit's own bar shows his health, which is not his). */
        const val BAR_TICKS = 10
        /** A point this far out on the side he faces, for faceSquare. */
        const val FACE_DISTANCE = 10
        const val CRUSHERS = 3
        const val CRUSHERS_MIN_PLAYERS = 5
        /** "three random unnoted uncut gems". */
        const val GEMS = 3
        /** Estimate: one swing of the pickaxe before the gems come (the Wiki gives no time). */
        const val MINE_TICKS = 4
        /** Estimate, if the cache's burrow animation has no length: he goes this many ticks after it starts. */
        const val BURROW_ANIM_TICKS = 3
        /** How far round the tile beside him a shoved player may land (nest 1 lies beside the mine's rocks). */
        const val SHOVE_RADIUS = 3
        /** A tile a shoved player can't stand on (as ProtectedAccess.telejumpNear). */
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC

        fun centre(crab: Npc): CoordGrid = crab.coords.translate(crab.size / 2, crab.size / 2)

        fun under(crab: Npc, at: CoordGrid): Boolean =
            at.x in crab.coords.x until crab.coords.x + crab.size && at.z in crab.coords.z until crab.coords.z + crab.size

        /**
         * The quadrant of [at] around his centre, if his attack of [range] reaches it: north or south where the tile is at
         * least as far that way as it is east or west (the diagonals go to north and south), else east or west. Null on
         * the centre tile and out of reach.
         */
        fun quadrantOf(crab: Npc, at: CoordGrid, range: Int): Quadrant? {
            val c = centre(crab)
            val dx = at.x - c.x
            val dz = at.z - c.z
            val reach = crab.size / 2 + range
            if (abs(dx) > reach || abs(dz) > reach || (dx == 0 && dz == 0)) return null
            return when {
                dz > 0 && dz >= abs(dx) -> Quadrant.North
                dz < 0 && -dz >= abs(dx) -> Quadrant.South
                dx > 0 -> Quadrant.East
                else -> Quadrant.West
            }
        }

        /** The nearest tile beside him, out from [at] on its own side. */
        fun outside(crab: Npc, at: CoordGrid): CoordGrid {
            val west = at.x - crab.coords.x + 1
            val east = crab.coords.x + crab.size - at.x
            val south = at.z - crab.coords.z + 1
            val north = crab.coords.z + crab.size - at.z
            return when (minOf(west, east, south, north)) {
                west -> at.translate(-west, 0)
                east -> at.translate(east, 0)
                south -> at.translate(0, -south)
                else -> at.translate(0, north)
            }
        }
    }
}

/** The side of him his attack hits. */
public enum class Quadrant(internal val dx: Int, internal val dz: Int) {
    North(0, 1),
    East(1, 0),
    South(0, -1),
    West(-1, 0),
}

/** Where the crab is in his round (one world, one crab); tests read it. */
@Singleton
public class GemstoneCrabState {
    /** Index into [NESTS]: where he stands, or comes up next. */
    public var nest: Int = 0
    /** He, while at a nest; null while he is away. */
    public var crab: Npc? = null
    /** The shell he left last (gone once its ticks are up: see [Npc.isSlotAssigned]). */
    public var shell: Npc? = null
    /** Ticks at this nest, or since he left. */
    public var ticks: Int = 0
    /** Ticks away before he comes up: none at the server's start, [BURROW_TICKS] after a burrow. */
    public var awayTicks: Int = 0
    public var attacks: Int = 0
    public var facing: Quadrant = Quadrant.North
    /** Ticks of his burrow animation left before he goes; 0 while he isn't burrowing. */
    public var leaving: Int = 0

    internal fun reset() {
        nest = 0
        crab = null
        shell = null
        ticks = 0
        awayTicks = 0
        attacks = 0
        leaving = 0
        facing = Quadrant.North
    }

    /** A nest: his south-west tile there, and where its cave leads (beside it, toward the nest). */
    public class Nest(public val southWest: CoordGrid, public val cave: CoordGrid, public val landing: CoordGrid)

    public companion object {
        /** "remains in its nest for 10 minutes before burrowing". */
        public const val STAY_TICKS: Int = 1000
        /** "about 18 seconds (or 30 ticks) to burrow away ... and respawn in the new location". */
        public const val BURROW_TICKS: Int = 30

        /**
         * The Wiki's pins are 1275,3160 / 1351,3110 / 1237,3042 (specs/gemstone_crab.toml says why the first is moved).
         * The caves (cave_rock02_entrance01_gemstone) are the map's; each landing, a tile in front of its cave toward
         * the nest, is an estimate (telejumpNear takes the nearest free tile), on a tile the map leaves free (its locs
         * read from the cache: only floor decoration on it; the walls round each cave are on its edges). The second
         * cave's tile in front of its west corner, 1350,3122, holds a gold rock: its landing is the free 1352,3122.
         */
        public val NESTS: List<Nest> =
            listOf(
                Nest(CoordGrid(1271, 3171, 0), cave = CoordGrid(1278, 3167, 0), landing = CoordGrid(1277, 3168, 0)),
                Nest(CoordGrid(1351, 3110, 0), cave = CoordGrid(1350, 3123, 0), landing = CoordGrid(1352, 3122, 0)),
                Nest(CoordGrid(1237, 3042, 0), cave = CoordGrid(1245, 3035, 0), landing = CoordGrid(1244, 3036, 0)),
            )
    }
}

internal object CrabNpcs : NpcReferences() {
    val crab = find(GEMSTONE_CRAB)
    val remains = find("gemstone_crab_remains")
}

internal object CrabLocs : LocReferences() {
    val cave = find("cave_rock02_entrance01_gemstone")
}

internal object CrabSeqs : SeqReferences() {
    val spawn = find("crab_boss_spawn")
    val attack = find("crab_boss_attack")
    val burrow = find("crab_boss_death")
}

internal object CrabContent : ContentReferences() {
    val pickaxe = find("mining_pickaxe")
}
