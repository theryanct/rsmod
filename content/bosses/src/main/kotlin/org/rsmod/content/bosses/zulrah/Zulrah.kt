package org.rsmod.content.bosses.zulrah

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.applyVenom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAutoPrayer
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Zulrah's hook `zulrah` (specs/zulrah.toml: stats, arena, drops). OSRS Wiki "Zulrah" and
 * "Zulrah/Strategies":
 * - The fight always opens with her green form in the middle filling the shrine with venom clouds,
 *   then follows one of the four rotations (picked at random), phase by phase: each phase is a form
 *   (green serpentine: Ranged; red magma: the tail whip; blue tanzanite: Magic and Ranged, mostly
 *   Magic), a spot (middle, south, west, east) and an ordered list of attacks, venom cloud
 *   barrages and snakeling orbs, transcribed from the Wiki's rotation lists. After each phase she
 *   dives and resurfaces as the next. Each rotation ends with her green in the middle (Ranged x5,
 *   then clouds), which "counts as the first phase of the new rotation".
 * - "Jad" phases alternate Ranged and Magic, starting as the Wiki says per rotation.
 * - The tail whip: she stares at the player's tile, then whips it; standing on it or next to it
 *   takes 20-30 and a stun (Strategies; "moving two tiles away" avoids it).
 * - Her Ranged and Magic attacks envenom unless they miss, even through a protection prayer; so do
 *   snakelings' hits. Venom clouds (3x3) hurt each tick but do not envenom.
 * - Snakelings (1 hp, melee or magic) die off after 40 seconds or with her.
 * - Damage to her is capped at 50: a bigger hit deals 45-50 (Mod Ash).
 * - Auto protection prayer (the boss toolkit, when on) follows her: Missiles for green, Magic for
 *   blue, and each attack of a Jad phase.
 * Estimates (`[estimates]`, not on the Wiki): cloud life and damage, clouds per barrage, the stare
 * and stun lengths, the dive, tanzanite's Magic share. Authored (not Wiki): where she surfaces
 * (placed on the shrine map), where clouds and snakelings land (the target's tile first, then the
 * island), the killed boss re-emerging while you stay (the arena's on-entry respawn).
 * Not built: the later-rotation random phases and the late-fight random green form (the Wiki gives
 * no odds), hits landing during a dive registering after she resurfaces.
 */
public class ZulrahScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Cloud(val center: CoordGrid, val until: Int)

    private class Tail(val tile: CoordGrid, val at: Int)

    private class Fight(val boss: Npc) {
        var tick = 0
        var rotation = 0
        /** Index into [phasesOf] for [rotation]; 0 is the green middle opening/closing phase. */
        var phase = 0
        var opening = true
        var form = Form.Green
        val units = ArrayDeque<Step>()
        /** Ticks left under the swamp (0 = surfaced). */
        var diving = 0
        var target: Player? = null
        var jadMagicNext = false
        val clouds = ArrayList<Cloud>()
        /** Pending cloud/snakeling landings: (tick, tile, cloud?). */
        val landings = ArrayList<Triple<Int, CoordGrid, Boolean>>()
        val tails = ArrayList<Tail>()
        val snakelings = ArrayList<Npc>()
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    private val estimates: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }

    private fun estimate(key: String): Int = (estimates.getValue(key) as Number).toInt()

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(RANGED, onlyWhenReady = true) { npc, target -> choose(npc, target) }
        onNpcTimer(ZulrahTimers.tick) { tick(npc) }
        for (type in listOf(ZulrahNpcs.ranged, ZulrahNpcs.melee, ZulrahNpcs.magic)) {
            onModifyNpcHit(type) { cap(hit) }
        }
        onEvent<NpcAttackHitEvent> { venomOnHit(npc, target, type, damage) }
        onEvent<NpcKilledEvent> {
            if (npc.type.internalName != RANGED) return@onEvent
            killed(npc, hero)
        }
        BossArenas.onReset(KEY) { fights.keys.toList().forEach(::end) }
    }

    /* The rotation driver: every attack she makes comes from here. */

    private fun choose(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        val fight = fights[npc] ?: start(npc)
        fight.target = target
        if (fight.diving > 0) return IDLE
        val unit = fight.units.removeFirstOrNull() ?: return dive(fight)
        return when (unit) {
            Step.Ranged -> ranged(target)
            Step.Magic -> magic(target)
            Step.Tanzanite ->
                if (random.of(100) < estimate("tanzanite_magic_percent")) magic(target, protect = false)
                else ranged(target, protect = false)
            Step.Jad -> {
                val magic = fight.jadMagicNext
                fight.jadMagicNext = !magic
                if (magic) magic(target) else ranged(target)
            }
            Step.Tail -> NpcAttackChoice.Special(estimate("stare_ticks") + 1) { boss, player -> stare(fight, boss, player) }
            Step.Cloud -> NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> barrage(fight, boss, player) }
            Step.Orb -> NpcAttackChoice.Special(ATTACK_SPEED) { boss, _ -> orb(fight, boss) }
            is Step.JadStart -> {
                fight.jadMagicNext = unit.magicFirst
                choose(npc, target)
            }
        }
    }

    private fun ranged(target: Player, protect: Boolean = true): NpcAttackChoice {
        if (protect) BossAutoPrayer.protect(target, HitType.Ranged)
        return NpcAttackChoice.Ranged(MAX_HIT, ATTACK_SPEED, anim = ZulrahSeqs.attack, travel = ZulrahSpots.ranged)
    }

    private fun magic(target: Player, protect: Boolean = true): NpcAttackChoice {
        if (protect) BossAutoPrayer.protect(target, HitType.Magic)
        return NpcAttackChoice.Magic(MAX_HIT, ATTACK_SPEED, anim = ZulrahSeqs.attack, travel = ZulrahSpots.magic)
    }

    private fun start(boss: Npc): Fight {
        val fight = Fight(boss)
        fight.rotation = ZulrahFight.forceRotation ?: random.of(ROTATIONS.size)
        fight.phase = 0
        fight.opening = true
        fight.units += units(OPENING)
        fights[boss] = fight
        ZulrahFight.started++
        // A repeating timer, not a self-requeued queue: NpcQueueProcessor re-runs a queue re-added
        // while another is pending (her own queued hits) in the same tick, forever (CI 48169149068).
        boss.timer(ZulrahTimers.tick, 1)
        return fight
    }

    /** The phase is spent: she sinks, and [tick] brings her up as the next one. */
    private fun dive(fight: Fight): NpcAttackChoice {
        val dive = estimate("dive_ticks")
        fight.diving = dive
        fight.boss.anim(ZulrahSeqs.sink)
        fight.boss.hideAllOps()
        ZulrahFight.dives++
        return NpcAttackChoice.Special(dive + 1) { _, _ -> }
    }

    private fun resurface(fight: Fight) {
        val phases = ROTATIONS[fight.rotation]
        fight.opening = false
        fight.phase++
        val phase: Phase
        if (fight.phase > phases.size) {
            // The rotation is done: green in the middle again, the next rotation's first phase.
            fight.rotation = ZulrahFight.forceRotation ?: random.of(ROTATIONS.size)
            fight.phase = 0
            phase = CLOSING
        } else {
            phase = phases[fight.phase - 1]
        }
        val boss = fight.boss
        val hp = boss.hitpoints
        val type = npcTypes[phase.form.npc]
        if (phase.form == Form.Green) boss.resetTransmog() else boss.transmog(type, Int.MAX_VALUE)
        boss.copyStats(type)
        boss.hitpoints = hp
        boss.telejump(collision, phase.spot.grid)
        boss.anim(ZulrahSeqs.emerge)
        boss.showAllOps()
        fight.form = phase.form
        fight.units.clear()
        fight.units += units(phase)
        ZulrahFight.forms += phase.form
        fight.target?.let { target ->
            when (phase.form) {
                Form.Green -> BossAutoPrayer.protect(target, HitType.Ranged)
                Form.Blue -> BossAutoPrayer.protect(target, HitType.Magic)
                Form.Red -> Unit
            }
            if (boss.hitpoints > 0) boss.opPlayer2(target, aiInteractions)
        }
    }

    private fun units(phase: Phase): List<Step> = phase.parts.flatMap { it.expand(phase.form) }

    /* The per-tick work: dives, tail whips, clouds, landings. */

    private fun tick(boss: Npc) {
        val fight = fights[boss] ?: return
        if (!boss.isSlotAssigned || boss.hitpoints <= 0) return end(boss)
        fight.tick++
        if (fight.diving > 0 && --fight.diving == 0) resurface(fight)
        val now = fight.tick
        fight.tails.removeAll { tail -> if (tail.at <= now) whip(boss, tail) else false }
        fight.landings.removeAll { (at, tile, cloud) -> if (at <= now) land(fight, tile, cloud) else false }
        fight.clouds.removeAll { it.until <= now }
        for (cloud in fight.clouds) {
            if (!ZulrahFight.cloudDamage) break
            for (player in players) {
                if (player.coords.level != cloud.center.level) continue
                if (player.coords.chebyshevDistance(cloud.center) > 1) continue
                player.queueHit(boss, 0, HitType.Typeless, random.of(1, estimate("cloud_damage_max")))
            }
        }
        fight.snakelings.removeAll { !it.isSlotAssigned || it.hitpoints <= 0 }
    }

    private fun end(boss: Npc) {
        boss.clearTimer(ZulrahTimers.tick)
        val fight = fights.remove(boss) ?: return
        for (s in fight.snakelings) if (s.isSlotAssigned) runCatching { npcRepo.del(s, Int.MAX_VALUE) }
        if (boss.transmog != null) boss.resetTransmog()
        boss.copyStats(npcTypes[ZulrahNpcs.ranged])
        boss.showAllOps()
    }

    private fun killed(boss: Npc, hero: Player) {
        val at = hero.coords
        end(boss)
        // Wiki: the Zul-andra teleport left by the player after a kill: its Read op is the way out.
        locRepo.add(at, locTypes[ZulrahLocs.exit], EXIT_TICKS, LocAngle.West, LocShape.GroundDecor)
        // Western Provinces Hard: "Kill Zulrah."
        diaries.complete(hero, DiaryTask.WesternZulrah)
    }

    /* Tail whip */

    private fun stare(fight: Fight, boss: Npc, target: Player) {
        val tile = target.coords
        boss.faceSquare(tile)
        fight.tails += Tail(tile, fight.tick + estimate("stare_ticks"))
        ZulrahFight.stares++
    }

    private fun whip(boss: Npc, tail: Tail): Boolean {
        val left = tail.tile.x < boss.coords.x + boss.visType.size / 2
        boss.anim(if (left) ZulrahSeqs.tail_left else ZulrahSeqs.tail_right)
        for (player in players) {
            if (player.coords.level != tail.tile.level) continue
            if (player.coords.chebyshevDistance(tail.tile) > 1) continue
            player.queueHit(boss, 1, HitType.Typeless, random.of(TAIL_MIN, TAIL_MAX))
            player.freeze(estimate("stun_ticks"), boss)
            ZulrahFight.whips++
        }
        return true
    }

    /* Venom clouds and snakelings */

    private fun barrage(fight: Fight, boss: Npc, target: Player) {
        boss.anim(ZulrahSeqs.spit)
        val count = estimate("clouds_per_barrage")
        val taken = fight.clouds.map { it.center }.toMutableSet()
        fight.landings.forEach { if (it.third) taken += it.second }
        val tiles = ArrayList<CoordGrid>()
        if (onIsland(target.coords) && target.coords !in taken) tiles += target.coords
        val free = (CLOUD_SPOTS + islandTiles()).filter { it !in taken && it !in tiles }
        tiles += free.shuffled(kotlin.random.Random(random.of(Int.MAX_VALUE))).take(count - tiles.size)
        for (tile in tiles.take(count)) fight.landings += Triple(fight.tick + LAND_TICKS, tile, true)
        ZulrahFight.barrages++
    }

    private fun orb(fight: Fight, boss: Npc) {
        boss.anim(ZulrahSeqs.attack)
        val tile = islandTiles().randomOrNull(kotlin.random.Random(random.of(Int.MAX_VALUE))) ?: return
        fight.landings += Triple(fight.tick + LAND_TICKS, tile, false)
        ZulrahFight.orbs++
    }

    private fun land(fight: Fight, tile: CoordGrid, cloud: Boolean): Boolean {
        if (cloud) {
            val ticks = estimate("cloud_ticks")
            // The cloud loc is 3x3: placed by its south-west tile.
            locRepo.add(tile.translate(-1, -1), locTypes[ZulrahLocs.cloud], ticks, LocAngle.West, LocShape.CentrepieceStraight)
            fight.clouds += Cloud(tile, fight.tick + ticks)
            ZulrahFight.clouds++
            return true
        }
        val type = if (random.of(2) == 0) ZulrahNpcs.snakeling_melee else ZulrahNpcs.snakeling_magic
        val snakeling = place(type, tile)
        fight.target?.let { snakeling.opPlayer2(it, aiInteractions) }
        fight.snakelings += snakeling
        ZulrahFight.snakelings++
        return true
    }

    private fun place(type: NpcType, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[type], at)
        // Wiki: snakelings "die off if they have been lingering around for more than 40 seconds".
        npcRepo.add(npc, SNAKELING_TICKS)
        return npc
    }

    private fun onIsland(c: CoordGrid): Boolean = c in islandTiles()

    private fun islandTiles(): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (x in ISLAND_SW.x..ISLAND_NE.x) for (z in ISLAND_SW.z..ISLAND_NE.z) {
            val c = CoordGrid(x, z, 0)
            if (collision.isZoneAllocated(x, z, 0) && collision[x, z, 0] and BLOCKING == 0) out += c
        }
        return out
    }

    /* Venom, the damage cap */

    private fun venomOnHit(npc: Npc, target: Player, type: HitType, damage: Int) {
        if (npc.type.internalName !in VENOMOUS || type == HitType.Typeless) return
        // Strategies: her Ranged and Magic attacks "will envenom the player unless they miss, even
        // if blocked by a protection prayer" (the rolled damage is before the prayer).
        if (damage > 0 && target.applyVenom()) ZulrahFight.venoms++
    }

    /** Wiki: "Damage at Zulrah is capped at 50, with any hits greater than this amount dealing 45-50". */
    private fun cap(hit: HitBuilder) {
        if (hit.damage > DAMAGE_CAP) hit.damage = random.of(CAP_MIN, DAMAGE_CAP)
    }

    /* Rotation data (Wiki Zulrah/Strategies) */

    internal enum class Form(val npc: NpcType) {
        Green(ZulrahNpcs.ranged),
        Red(ZulrahNpcs.melee),
        Blue(ZulrahNpcs.magic),
    }

    /** Where she surfaces (her south-west tile; size 5). Authored: placed on the shrine map. */
    internal enum class Spot(val grid: CoordGrid) {
        Middle(CoordGrid(2266, 3072, 0)),
        South(CoordGrid(2266, 3061, 0)),
        West(CoordGrid(2256, 3070, 0)),
        East(CoordGrid(2276, 3070, 0)),
    }

    /** One step of a phase, as she takes it on her attack clock. */
    internal sealed interface Step {
        data object Ranged : Step
        data object Magic : Step
        data object Tanzanite : Step
        data object Jad : Step
        data object Tail : Step
        data object Cloud : Step
        data object Orb : Step
        data class JadStart(val magicFirst: Boolean) : Step
    }

    internal sealed interface Part {
        fun expand(form: Form): List<Step>
    }

    /** "attacking ... N times": her form's attack. */
    internal class Attacks(private val n: Int) : Part {
        override fun expand(form: Form): List<Step> =
            List(n) {
                when (form) {
                    Form.Green -> Step.Ranged
                    Form.Blue -> Step.Tanzanite
                    Form.Red -> Step.Tail
                }
            }
    }

    internal class Melee(private val n: Int) : Part {
        override fun expand(form: Form): List<Step> = List(n) { Step.Tail }
    }

    internal class Clouds(private val n: Int) : Part {
        override fun expand(form: Form): List<Step> = List(n) { Step.Cloud }
    }

    internal class Orbs(private val n: Int) : Part {
        override fun expand(form: Form): List<Step> = List(n) { Step.Orb }
    }

    /** "an alternating series of N snakeling orbs and venom cloud barrages". */
    internal class Alternate(private val n: Int, private val orbFirst: Boolean) : Part {
        override fun expand(form: Form): List<Step> =
            List(n) { i -> if ((i % 2 == 0) == orbFirst) Step.Orb else Step.Cloud }
    }

    /** The "Jad" phase: N attacks alternating Ranged and Magic. */
    internal class Jad(private val n: Int, private val magicFirst: Boolean) : Part {
        override fun expand(form: Form): List<Step> = listOf(Step.JadStart(magicFirst)) + List(n) { Step.Jad }
    }

    internal class Phase(val form: Form, val spot: Spot, vararg val parts: Part)

    internal companion object {
        const val KEY = "zulrah"
        const val RANGED = "snakeboss_boss_ranged"
        const val MAX_HIT = 41
        const val ATTACK_SPEED = 3
        const val TAIL_MIN = 20
        const val TAIL_MAX = 30
        const val DAMAGE_CAP = 50
        const val CAP_MIN = 45
        /** Orbs and cloud barrages land this long after she spits them. Authored. */
        const val LAND_TICKS = 2
        /** Wiki: 40 seconds. */
        const val SNAKELING_TICKS = 67
        /** How long the Zul-andra teleport stays after a kill. Authored. */
        const val EXIT_TICKS = 500
        val VENOMOUS = setOf(RANGED, "snakeboss_boss_magic", "snakeboss_minion_melee", "snakeboss_minion_magic")
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        /** The shrine island (map squares; the U around her middle spot). */
        val ISLAND_SW = CoordGrid(2262, 3068, 0)
        val ISLAND_NE = CoordGrid(2274, 3078, 0)

        /** Opening fill: the island but its east and west tips (Wiki). Authored centres. */
        val CLOUD_SPOTS =
            listOf(
                CoordGrid(2263, 3069, 0),
                CoordGrid(2266, 3069, 0),
                CoordGrid(2269, 3069, 0),
                CoordGrid(2272, 3069, 0),
                CoordGrid(2263, 3072, 0),
                CoordGrid(2273, 3072, 0),
            )

        val IDLE = NpcAttackChoice.Special(1) { _, _ -> }

        /** Phase 1 of the fight: green in the middle, 4 venom cloud barrages. */
        val OPENING = Phase(Form.Green, Spot.Middle, Clouds(4))

        /** The last phase of every rotation (and first of the next): Ranged x5, 4 barrages. */
        val CLOSING = Phase(Form.Green, Spot.Middle, Attacks(5), Clouds(4))

        /** Phases 2.. of each rotation (Wiki), up to the closing green middle phase. */
        val ROTATIONS: List<List<Phase>> =
            listOf(
                // Rotation 1 ("Crimson A")
                listOf(
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                    Phase(Form.Blue, Spot.Middle, Attacks(4)),
                    Phase(Form.Green, Spot.South, Attacks(5), Orbs(2), Clouds(2), Orbs(2)),
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                    Phase(Form.Blue, Spot.West, Attacks(5)),
                    Phase(Form.Green, Spot.South, Clouds(3), Orbs(4)),
                    Phase(Form.Blue, Spot.South, Attacks(5), Alternate(5, orbFirst = true)),
                    Phase(Form.Green, Spot.West, Jad(10, magicFirst = false), Clouds(4)),
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                ),
                // Rotation 2 ("Crimson B")
                listOf(
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                    Phase(Form.Blue, Spot.Middle, Attacks(4)),
                    Phase(Form.Green, Spot.West, Clouds(3), Orbs(4)),
                    Phase(Form.Blue, Spot.South, Attacks(5), Orbs(2), Clouds(2), Orbs(2)),
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                    Phase(Form.Green, Spot.East, Attacks(5)),
                    Phase(Form.Blue, Spot.South, Attacks(5), Alternate(5, orbFirst = true)),
                    Phase(Form.Green, Spot.West, Jad(10, magicFirst = false), Clouds(4)),
                    Phase(Form.Red, Spot.Middle, Melee(2)),
                ),
                // Rotation 3 ("Serp")
                listOf(
                    Phase(Form.Green, Spot.East, Attacks(5), Orbs(3)),
                    Phase(Form.Red, Spot.Middle, Alternate(6, orbFirst = false), Melee(2)),
                    Phase(Form.Blue, Spot.West, Attacks(5)),
                    Phase(Form.Green, Spot.South, Attacks(5)),
                    Phase(Form.Blue, Spot.East, Attacks(5)),
                    Phase(Form.Green, Spot.Middle, Clouds(3), Orbs(3)),
                    Phase(Form.Green, Spot.West, Attacks(5)),
                    Phase(Form.Blue, Spot.Middle, Attacks(5), Clouds(2), Orbs(3)),
                    Phase(Form.Green, Spot.East, Jad(10, magicFirst = true)),
                    Phase(Form.Blue, Spot.Middle, Orbs(4)),
                ),
                // Rotation 4 ("Tanz")
                listOf(
                    Phase(Form.Blue, Spot.East, Orbs(4), Attacks(6)),
                    Phase(Form.Green, Spot.South, Attacks(4), Clouds(2)),
                    Phase(Form.Blue, Spot.West, Orbs(4), Attacks(4)),
                    Phase(Form.Red, Spot.Middle, Melee(2), Clouds(2)),
                    Phase(Form.Green, Spot.East, Attacks(4)),
                    Phase(Form.Green, Spot.South, Orbs(6), Clouds(3)),
                    Phase(Form.Blue, Spot.West, Attacks(5), Orbs(4)),
                    Phase(Form.Green, Spot.Middle, Attacks(4)),
                    Phase(Form.Blue, Spot.Middle, Attacks(4), Clouds(3)),
                    Phase(Form.Green, Spot.East, Jad(8, magicFirst = true)),
                    Phase(Form.Blue, Spot.Middle, Orbs(4)),
                ),
            )
    }
}

/** Test seams and counters (tests only). */
public object ZulrahFight {
    @Volatile public var forceRotation: Int? = null
    /** Off: clouds still land but deal nothing (a test player can't step out of them). */
    @Volatile public var cloudDamage: Boolean = true
    @Volatile public var started: Int = 0
    @Volatile public var dives: Int = 0
    @Volatile public var stares: Int = 0
    @Volatile public var whips: Int = 0
    @Volatile public var barrages: Int = 0
    @Volatile public var clouds: Int = 0
    @Volatile public var orbs: Int = 0
    @Volatile public var snakelings: Int = 0
    @Volatile public var venoms: Int = 0
    /** Forms she resurfaced as, in order (names: Green, Red, Blue). */
    public val forms: MutableList<Any> = java.util.concurrent.CopyOnWriteArrayList()

    public fun reset() {
        forceRotation = null
        cloudDamage = true
        started = 0
        dives = 0
        stares = 0
        whips = 0
        barrages = 0
        clouds = 0
        orbs = 0
        snakelings = 0
        venoms = 0
        forms.clear()
    }
}

internal object ZulrahNpcs : NpcReferences() {
    val ranged = find("snakeboss_boss_ranged")
    val melee = find("snakeboss_boss_melee")
    val magic = find("snakeboss_boss_magic")
    val snakeling_melee = find("snakeboss_minion_melee")
    val snakeling_magic = find("snakeboss_minion_magic")
}

internal object ZulrahSeqs : SeqReferences() {
    val attack = find("snakeboss_attack_acidx1")
    val spit = find("snakeboss_attack_acidx3")
    val sink = find("snakeboss_sinkfast")
    val emerge = find("snakeboss_emergefast")
    val tail_left = find("snakeboss_attack_tail_left")
    val tail_right = find("snakeboss_attack_tail_right")
}

internal object ZulrahSpots : SpotanimReferences() {
    val ranged = find("snakeboss_orb")
    val magic = find("snakeboss_fireball")
}

internal object ZulrahLocs : LocReferences() {
    val cloud = find("snakeboss_poisoncloud")
    val exit = find("snakeboss_exit")
}

internal object ZulrahTimers : TimerReferences() {
    /** Custom timer (65792, world range): the fight's per-tick work. */
    val tick = find("zulrah_tick")
}
