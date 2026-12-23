package org.rsmod.content.bosses.cerberus

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Cerberus's hooks (specs/cerberus.toml; Wiki "Cerberus", "Cerberus/Strategies"), answered as [BossHookEvent]s:
 * - `cerberus_souls`: three Summoned Souls (ranged, magic, melee, in a random order) come out of the river behind her
 *   and attack once each, west to east. Prayed against as the soul attacks: [SOUL_DRAIN] prayer (half with a spectral
 *   spirit shield); otherwise [SOUL_DAMAGE] damage. Gone when they're done or she dies.
 * - `cerberus_lava`: three pools, one on the player's tile and two at random in the room; standing on one burns
 *   [LAVA_SPAWN_DAMAGE] to whoever stands on its tile as it forms (antifire or not), then [LAVA_DAMAGE] every
 *   [LAVA_EVERY] ticks (less with an antifire potion) until it dissipates or she dies.
 */
public class CerberusScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private class Soul(val npc: Npc, val style: HitType, val attackAt: Int)

    private class Pool(val tile: CoordGrid, val burnsFrom: Int, val until: Int)

    private class Fight(var tick: Int = 0, val souls: MutableList<Soul> = ArrayList(), val pools: MutableList<Pool> = ArrayList())

    private val fights = IdentityHashMap<Npc, Fight>()

    override fun ScriptContext.startup() {
        onEvent<BossHookEvent> { if (npc.type.internalName == MAIN) answerHook(this) }
        onAiTimer(CerberusNpcs.boss) { tick(npc) }
        BossArenas.onReset(KEY) { clearAll() }
        BossArenas.onSpawn(KEY) { npc -> clear(npc) }
    }

    private fun answerHook(event: BossHookEvent) {
        when (event.name) {
            "cerberus_souls" -> summonSouls(event.npc)
            "cerberus_lava" -> spitLava(event.npc, event.target)
            else -> return
        }
        event.answer()
    }

    private fun fight(npc: Npc): Fight =
        fights.getOrPut(npc) {
            npc.aiTimer(1)
            Fight()
        }

    /* Summoned souls */

    private fun summonSouls(boss: Npc) {
        val fight = fight(boss)
        removeSouls(fight)
        val styles = listOf(HitType.Ranged, HitType.Magic, HitType.Melee).shuffledWith()
        for ((i, style) in styles.withIndex()) {
            val type = npcTypes[CerberusNpcs.soul(style)]
            val soul = Npc(type, SOUL_SPOTS[i])
            npcRepo.add(soul, SOUL_LIFE_TICKS)
            fight.souls += Soul(soul, style, fight.tick + SOUL_FIRST_TICKS + i * SOUL_GAP_TICKS)
        }
    }

    private fun List<HitType>.shuffledWith(): List<HitType> {
        val left = toMutableList()
        return List(size) { left.removeAt(random.of(left.size)) }
    }

    private fun soulAttacks(boss: Npc, fight: Fight) {
        val due = fight.souls.filter { it.attackAt == fight.tick }
        for (soul in due) {
            fight.souls.remove(soul)
            val target = nearestInLair(boss)
            if (target != null && soul.npc.isSlotAssigned) {
                soul.npc.anim(CerberusSeqs.soul(soul.style))
                soulHit(target, soul.style)
            }
            if (soul.npc.isSlotAssigned) npcRepo.del(soul.npc, Int.MAX_VALUE)
        }
    }

    private fun soulHit(target: Player, style: HitType) {
        val prayer =
            when (style) {
                HitType.Melee -> varbits.protect_from_melee
                HitType.Ranged -> varbits.protect_from_missiles
                else -> varbits.protect_from_magic
            }
        if (target.vars[prayer] == 1) {
            // Strategies: a spectral spirit shield halves the drain (Ward of Arceuus is not built).
            val drain = if (target.wears(CerberusObjs.spectral.id)) SOUL_DRAIN / 2 else SOUL_DRAIN
            if (target.prayerLvl > 0) target.statSub(stats.prayer, constant = drain, percent = 0)
        } else {
            target.queueHit(delay = 0, type = HitType.Typeless, damage = SOUL_DAMAGE)
        }
    }

    private fun Player.wears(obj: Int): Boolean = worn.objs.any { it?.id == obj }

    /* Lava pools */

    private fun spitLava(boss: Npc, target: Player) {
        val fight = fight(boss)
        val tiles = ArrayList<CoordGrid>()
        tiles += target.coords
        var tries = 0
        while (tiles.size < LAVA_POOLS && tries++ < LAVA_TRIES) {
            val c = CoordGrid(random.of(FLOOR_X.first, FLOOR_X.last), random.of(FLOOR_Z.first, FLOOR_Z.last), 0)
            if (c in tiles || collision[c.x, c.z, c.level] and BLOCKING != 0) continue
            tiles += c
        }
        for (tile in tiles) {
            world.spotanimMap(CerberusSpots.lava, tile, height = 0, delay = 0)
            fight.pools += Pool(tile, burnsFrom = fight.tick + LAVA_LAND_TICKS, until = fight.tick + LAVA_LAND_TICKS + LAVA_TICKS)
        }
    }

    private fun burn(fight: Fight, boss: Npc) {
        fight.pools.removeAll { it.until <= fight.tick }
        val live = fight.pools.filter { it.burnsFrom <= fight.tick && (fight.tick - it.burnsFrom) % LAVA_EVERY == 0 }
        if (live.isEmpty()) return
        for (player in players) {
            if (player.coords.level != boss.coords.level) continue
            val pool = live.firstOrNull { it.tile == player.coords } ?: continue
            // Wiki Cerberus/Strategies: "Standing on the tile when it spawns deals 10 damage", once it has formed (a
            // player who sees it forming can step off); antifire "won't help against the initial hit" (Mod Ash).
            val antifire = player.vars[CerberusVarBits.antifire] > 0 || player.vars[CerberusVarBits.super_antifire] > 0
            val damage =
                when {
                    fight.tick == pool.burnsFrom -> LAVA_SPAWN_DAMAGE
                    antifire -> LAVA_DAMAGE * LAVA_ANTIFIRE_PERCENT / 100
                    else -> LAVA_DAMAGE
                }
            player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
        }
    }

    /* Each tick of a fight */

    private fun tick(boss: Npc) {
        val fight = fights[boss] ?: return
        // Wiki: her pools stop burning and her souls go when she dies.
        if (boss.hitpoints <= 0 || !boss.isSlotAssigned) return clear(boss)
        fight.tick++
        soulAttacks(boss, fight)
        burn(fight, boss)
    }

    private fun nearestInLair(boss: Npc): Player? =
        players.filter { it.coords.level == boss.coords.level && it.coords.x in AREA_X && it.coords.z in AREA_Z }
            .minByOrNull { maxOf(kotlin.math.abs(it.coords.x - boss.coords.x), kotlin.math.abs(it.coords.z - boss.coords.z)) }

    private fun removeSouls(fight: Fight) {
        for (soul in fight.souls) if (soul.npc.isSlotAssigned) npcRepo.del(soul.npc, Int.MAX_VALUE)
        fight.souls.clear()
    }

    private fun clear(boss: Npc) {
        val fight = fights.remove(boss) ?: return
        removeSouls(fight)
        fight.pools.clear()
    }

    private fun clearAll() {
        for (boss in fights.keys.toList()) clear(boss)
    }

    /** Pools burning now and souls still to attack (tests). */
    public fun pools(boss: Npc): List<CoordGrid> = fights[boss]?.pools?.map { it.tile }.orEmpty()

    public fun soulsLeft(boss: Npc): Int = fights[boss]?.souls?.size ?: 0

    public companion object {
        public const val KEY: String = "cerberus"
        public const val MAIN: String = "cerberus_attacking"
        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }
        private fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()
        /** The spec's [estimates]. */
        public val LAVA_TICKS: Int by lazy { estimate("lava_ticks") }
        public val LAVA_LAND_TICKS: Int by lazy { estimate("lava_land_ticks") }
        public val LAVA_ANTIFIRE_PERCENT: Int by lazy { estimate("lava_antifire_percent") }
        public val SOUL_FIRST_TICKS: Int by lazy { estimate("soul_first_ticks") }
        public val SOUL_GAP_TICKS: Int by lazy { estimate("soul_gap_ticks") }
        /** Strategies: "Standing on a pool after it spawns deals 15 damage every two ticks." */
        public const val LAVA_DAMAGE: Int = 15
        public const val LAVA_SPAWN_DAMAGE: Int = 10
        public const val LAVA_EVERY: Int = 2
        public const val LAVA_POOLS: Int = 3
        private const val LAVA_TRIES = 40
        /** Strategies: blocked, 30 prayer (15 with a spectral spirit shield); unblocked, 30 damage. */
        public const val SOUL_DRAIN: Int = 30
        public const val SOUL_DAMAGE: Int = 30
        private const val SOUL_LIFE_TICKS = 30
        /** In the soul river behind her, west to east (estimate: the Wiki shows them there, not the tiles). */
        public val SOUL_SPOTS: List<CoordGrid> = listOf(CoordGrid(1237, 1256, 0), CoordGrid(1240, 1256, 0), CoordGrid(1243, 1256, 0))
        /** The west room (real map: bone walls x 1226-1253, z 1225-1251; the soul river behind her). */
        private val AREA_X = 1226..1253
        private val AREA_Z = 1225..1257
        private val FLOOR_X = 1231..1249
        private val FLOOR_Z = 1227..1250
        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/**
 * Her leash (max range + reach from her spawn, npc_hybrid.tsv's reach 10) covers her whole room: the cache's default max
 * range 7 gave 17, and her room's south end (the winch's landing at 1240,1227) is 23 from her spawn, its far corners 25.
 * Ours: the Wiki gives no range.
 */
internal object CerberusReachEditor : NpcEditor() {
    /** 15 + her reach 10 = 25, her room's farthest tile from her spawn (CerberusFightTest checks its corners). */
    private const val MAX_RANGE = 15

    init {
        edit(CerberusNpcs.boss) { maxRange = MAX_RANGE }
    }
}

internal object CerberusNpcs : NpcReferences() {
    val boss = find("cerberus_attacking")
    val soul_ranged = find("cerberus_spectre_ranged")
    val soul_magic = find("cerberus_spectre_magic")
    val soul_melee = find("cerberus_spectre_melee")

    fun soul(style: HitType) =
        when (style) {
            HitType.Ranged -> soul_ranged
            HitType.Magic -> soul_magic
            else -> soul_melee
        }
}

internal object CerberusSeqs : SeqReferences() {
    val soul_melee = find("spectre_ghost_melee_attack")
    val soul_magic = find("spectre_ghost_mage_attack")
    val soul_ranged = find("spectre_ghost_range_attack")

    fun soul(style: HitType) =
        when (style) {
            HitType.Ranged -> soul_ranged
            HitType.Magic -> soul_magic
            else -> soul_melee
        }
}

internal object CerberusSpots : SpotanimReferences() {
    val lava = find("fire_liquid")
}

internal object CerberusObjs : ObjReferences() {
    val spectral = find("spectral")
}

/** The antifire potions' cache varbits (herblore counts them down), as Dragonfire's. */
public object CerberusVarBits : VarBitReferences() {
    public val antifire: VarBitType = find("antifire_potion")
    public val super_antifire: VarBitType = find("super_antifire_potion")
}
