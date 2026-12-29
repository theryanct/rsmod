package org.rsmod.content.bosses.skotizo

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.righthand
import org.rsmod.api.random.GameRandom
import org.rsmod.api.random.randomOrNullBySeed
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Skotizo's hook `skotizo` (specs/skotizo.toml: stats, attacks, arena, drops). Wiki "Skotizo",
 * "Skotizo/Strategies", "Awakened Altar":
 * - The four awakened altars (north, east, south, west walls) start dormant. From the start of the
 *   fight each runs its own timer of 50-129 ticks; when it runs out the altar awakens. While awake
 *   each cuts the damage Skotizo takes by 25% (up to 100%), or 15% (up to 60%) with a charged
 *   Arclight or Emberlight equipped. Killing an altar disables it; a charged Arclight or Emberlight
 *   disables one in a single hit. A disabled altar can't awaken again for a minute (100 ticks).
 * - Once two thirds of his health is gone he raises three reanimated demon spawns; while an altar
 *   is awake a dark ankou may join (one at a time, 1/`ankou_one_in` a tick; unsourced: Wiki says
 *   the ankou "may randomly" spawn, no rate, so 1/50 per tick is an estimate).
 * - Ancient shards: one guaranteed roll of 1-5 (75/15/5/4/1 in 100, Mod Ash), dropped here (the
 *   drop tool can't express it).
 * Authored (not Wiki): an altar's timer is re-rolled (50-129) after it awakens or is disabled.
 */
public class SkotizoScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private class Altar(val side: Int, var npc: Npc? = null, var awake: Boolean = false, var timer: Int = 0, var cooldown: Int = 0)

    private class Fight(val altars: List<Altar>) {
        var minionsRaised = false
        val minions = ArrayList<Npc>()
        var ankou: Npc? = null
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private val ankouOneIn: Int by lazy {
        val spec = BossSpecLoader.loadAll().first { it.key == KEY }
        (spec.estimates.getValue("ankou_one_in") as Number).toInt()
    }

    override fun ScriptContext.startup() {
        BossHitHooks.register(BOSS, "skotizo:fight") { if (hit.isFromPlayer) start(npc) }
        onModifyNpcHit(SkotizoNpcs.boss) { shielded(npc, hit) }
        for (open in SkotizoNpcs.altarsOpen) {
            onModifyNpcHit(open) { arclightBreaks(npc, hit) }
            onNpcQueue(open, queues.death) { disable(npc) }
        }
        onNpcTimer(SkotizoTimers.tick) { tick(npc) }
        onEvent<NpcKilledEvent> {
            if (npc.type.internalName != BOSS) return@onEvent
            dropShards(npc, hero)
            end(npc)
        }
        BossArenas.onReset(KEY) { for (boss in fights.keys.toList()) end(boss) }
    }

    /* The fight */

    private fun start(boss: Npc) {
        if (!BossArenas.isBoss(boss) || boss in fights) return
        val fight = Fight(List(4) { Altar(it) })
        for (altar in fight.altars) {
            altar.npc = place(SkotizoNpcs.altarsClosed[altar.side], ALTAR_SPOTS[altar.side])
            altar.timer = rollTimer()
        }
        fights[boss] = fight
        SkotizoFight.started++
        // A repeating npc timer, not a queue re-added from its own handler: that re-ran inside one tick
        // while another queue was pending and could hang the server (CI 48169149068, Zulrah).
        boss.timer(SkotizoTimers.tick, 1)
    }

    private fun tick(boss: Npc) {
        val fight = fights[boss] ?: return boss.clearTimer(SkotizoTimers.tick)
        if (!boss.isSlotAssigned || boss.hitpoints <= 0) return end(boss)
        for (altar in fight.altars) {
            if (altar.cooldown > 0) altar.cooldown--
            if (altar.awake) continue
            if (--altar.timer <= 0 || SkotizoFight.forceAwaken) {
                altar.timer = rollTimer()
                if (altar.cooldown == 0) awaken(altar)
            }
        }
        maybeRaiseMinions(boss, fight)
        maybeAnkou(boss, fight)
    }

    private fun end(boss: Npc) {
        boss.clearTimer(SkotizoTimers.tick)
        val fight = fights.remove(boss) ?: return
        for (altar in fight.altars) altar.npc?.let(::remove)
        for (m in fight.minions) remove(m)
        fight.ankou?.let(::remove)
    }

    /* Altars */

    private fun awaken(altar: Altar) {
        altar.npc?.let(::remove)
        altar.npc = place(SkotizoNpcs.altarsOpen[altar.side], ALTAR_SPOTS[altar.side])
        altar.awake = true
        SkotizoFight.awakened++
    }

    /** An awake altar died: it goes dormant for at least a minute. */
    private fun disable(altarNpc: Npc) {
        val (_, altar) = findAltar(altarNpc) ?: return remove(altarNpc)
        remove(altarNpc)
        altar.npc = place(SkotizoNpcs.altarsClosed[altar.side], ALTAR_SPOTS[altar.side])
        altar.awake = false
        altar.cooldown = ALTAR_COOLDOWN
        altar.timer = rollTimer()
        SkotizoFight.disabled++
    }

    private fun findAltar(npc: Npc): Pair<Npc, Altar>? {
        for ((boss, fight) in fights) for (altar in fight.altars) if (altar.npc === npc) return boss to altar
        return null
    }

    /** A charged Arclight or Emberlight disables an altar in one hit, whatever the player's stats. */
    private fun arclightBreaks(altarNpc: Npc, hit: HitBuilder) {
        val player = source(hit) ?: return
        if (demonbaneLight(player)) hit.damage = altarNpc.hitpoints
    }

    private fun shielded(boss: Npc, hit: HitBuilder) {
        if (hit.type == HitType.Typeless) return
        val awake = fights[boss]?.altars?.count { it.awake } ?: return
        if (awake == 0) return
        val light = source(hit)?.let(::demonbaneLight) == true
        val percent = if (light) minOf(60, awake * 15) else minOf(100, awake * 25)
        hit.damage = hit.damage * (100 - percent) / 100
    }

    private fun demonbaneLight(player: Player): Boolean {
        val weapon = player.righthand ?: return false
        return weapon.id == SkotizoObjs.arclight.id || weapon.id == SkotizoObjs.emberlight.id
    }

    private fun source(hit: HitBuilder): Player? {
        if (!hit.isFromPlayer) return null
        val uid = hit.sourceUid ?: return null
        return PlayerUid(uid).resolve(players)
    }

    private fun rollTimer(): Int = random.of(ALTAR_MIN_TICKS, ALTAR_MAX_TICKS)

    /* Minions */

    private fun maybeRaiseMinions(boss: Npc, fight: Fight) {
        if (fight.minionsRaised) return
        if (boss.hitpoints * 3 > boss.baseHitpointsLvl && !SkotizoFight.forceMinions) return
        fight.minionsRaised = true
        val target = nearestPlayer(boss)
        for (spot in spotsAround(boss).take(MINIONS)) {
            val minion = place(SkotizoNpcs.minion, spot)
            target?.let { minion.opPlayer2(it, aiInteractions) }
            fight.minions += minion
        }
        SkotizoFight.minionsRaised++
    }

    private fun maybeAnkou(boss: Npc, fight: Fight) {
        if (fight.altars.none { it.awake }) return
        if (fight.ankou?.let(::alive) == true) return
        if (!SkotizoFight.forceAnkou && random.of(ankouOneIn) != 0) return
        val spot = spotsAround(boss).randomOrNullBySeed(random.of(Int.MAX_VALUE)) ?: return
        val ankou = place(SkotizoNpcs.ankou, spot)
        nearestPlayer(boss)?.let { ankou.opPlayer2(it, aiInteractions) }
        fight.ankou = ankou
        SkotizoFight.ankous++
    }

    /* Shards */

    private fun dropShards(boss: Npc, hero: Player) {
        val roll = random.of(100)
        val count = SHARD_ROLL.first { roll < it.first }.second
        objRepo.add(SkotizoObjs.shard, boss.coords, constants.lootdrop_duration, hero, count)
    }

    /* Helpers */

    private fun place(type: NpcType, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, Int.MAX_VALUE)
        return npc
    }

    private fun remove(npc: Npc) {
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun nearestPlayer(boss: Npc): Player? =
        players.filter { it.coords.level == boss.coords.level }.minByOrNull { it.coords.chebyshevDistance(boss.coords) }
            ?.takeIf { it.coords.chebyshevDistance(boss.coords) <= ARENA_RADIUS }

    /** Free tiles in the ring just outside his footprint. */
    private fun spotsAround(boss: Npc): List<CoordGrid> {
        val size = boss.visType.size
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = boss.coords.translate(x, z)
            if (collision.isZoneAllocated(c.x, c.z, c.level) && collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private companion object {
        const val KEY = "skotizo"
        const val BOSS = "cata_boss"
        const val ALTAR_MIN_TICKS = 50
        const val ALTAR_MAX_TICKS = 129
        const val ALTAR_COOLDOWN = 100
        const val MINIONS = 3
        const val ARENA_RADIUS = 24
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        /** Awakened Altar map pins (Wiki): north, east, south, west. */
        val ALTAR_SPOTS =
            listOf(CoordGrid(2270, 5680, 0), CoordGrid(2290, 5664, 0), CoordGrid(2272, 5647, 0), CoordGrid(2254, 5664, 0))

        /** Cumulative percent -> shard count (Mod Ash: 75/15/5/4/1 in 100). */
        val SHARD_ROLL = listOf(75 to 1, 90 to 2, 95 to 3, 99 to 4, 100 to 5)
    }
}

/** Test seams and counters (tests only). */
public object SkotizoFight {
    @Volatile public var forceAwaken: Boolean = false
    @Volatile public var forceMinions: Boolean = false
    @Volatile public var forceAnkou: Boolean = false
    @Volatile public var started: Int = 0
    @Volatile public var awakened: Int = 0
    @Volatile public var disabled: Int = 0
    @Volatile public var minionsRaised: Int = 0
    @Volatile public var ankous: Int = 0

    public fun reset() {
        forceAwaken = false
        forceMinions = false
        forceAnkou = false
        started = 0
        awakened = 0
        disabled = 0
        minionsRaised = 0
        ankous = 0
    }
}

internal object SkotizoNpcs : NpcReferences() {
    val boss = find("cata_boss")
    val minion = find("cata_boss_minion")
    val ankou = find("cata_boss_ankou")
    val altarsOpen =
        listOf(find("cata_boss_altar_open_n"), find("cata_boss_altar_open_e"), find("cata_boss_altar_open_s"), find("cata_boss_altar_open_w"))
    val altarsClosed =
        listOf(
            find("cata_boss_altar_closed_n"),
            find("cata_boss_altar_closed_e"),
            find("cata_boss_altar_closed_s"),
            find("cata_boss_altar_closed_w"),
        )
}

/**
 * His lair, from his spawn tile (arena.spawn [2271, 5661], the south-west tile of his 5x5): the arena area's farthest
 * tiles are 19 off (x 2290, z 5680). An npc drops its target once that is more than maxRange + attackRange from its
 * spawn tile (NpcInteractionProcessor.isWithinMaxOpRange): with the default 7 and his old reach of 1 he gave up on
 * anyone 9 tiles from that tile, the altar's landing [2272, 5652] too (rsmod-backlog#1626, focused 52407086433).
 * 9 + npc_hybrid's 10 reaches the area's farthest tile and no farther; past the area's edge is the arena's leave
 * (reset on_leave). His hunt (aggressive_npcs.tsv, WikiAggression) reaches as far: the default 5 missed the landing.
 */
internal object SkotizoNpcEditor : NpcEditor() {
    init {
        edit(SkotizoNpcs.boss) {
            maxRange = 9
            huntRange = 19
        }
    }
}

internal object SkotizoObjs : ObjReferences() {
    val arclight = find("arclight")
    val emberlight = find("emberlight")
    val shard = find("cata_shard")
}

internal object SkotizoTimers : TimerReferences() {
    /** Custom timer (65793, world range): the fight's per-tick altar/minion check. */
    val tick = find("skotizo_tick")
}
