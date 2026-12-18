package org.rsmod.content.bosses.vetion

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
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
 * Vet'ion, and Calvar'ion his singles-plus variant (specs/vetion.toml, specs/calvarion.toml: stats,
 * drops, KC, and attacks through spec_attacks: lightning and the shield bash). This script is their
 * hook `vetion` (Wiki "Vet'ion", "Calvar'ion" + "/Strategies"; same mechanics, smaller numbers):
 * - Unsourced rate: in melee range the shield bash is weighted 2:1 over lightning (~67% of attacks,
 *   specs/vetion.toml and calvarion.toml `weight = 2`). Wiki says only "occasionally ... shield
 *   bash", no rate, so this split may be too frequent.
 * - Once per form, the first player hit at or below half health summons two skeletal hellhounds
 *   (greater ones when enraged). While any lives he takes no damage.
 * - At 0 hp in his first form he does not die: lightning strikes in a ring around him (players
 *   1-[RING] tiles from him are hit; under him or further out is safe), then he rises as the
 *   enraged `vetion_2` at full health. His second death is the real one (drops, KC, pet).
 */
public class VetionScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val death: NpcDeath,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    /** One boss: its two forms, its hellhounds, its ring max hit and its spec key. */
    private class Kind(
        val key: String,
        val first: NpcType,
        val second: NpcType,
        val hound: NpcType,
        val greaterHound: NpcType,
        val ringMax: Int,
    )

    private val kinds by lazy {
        listOf(
            Kind("vetion", VetionNpcs.vetion, VetionNpcs.enraged, VetionNpcs.hound, VetionNpcs.greater_hound, 44),
            Kind(
                "calvarion",
                VetionNpcs.calvarion,
                VetionNpcs.calvarion_enraged,
                VetionNpcs.calvarion_hound,
                VetionNpcs.calvarion_greater_hound,
                26,
            ),
        )
    }

    private fun kind(npc: Npc): Kind = kinds.first { it.first.id == npc.id }

    private val enraged: MutableSet<Npc> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    /** Forms whose hellhounds have come: `npc` (first form) and `npc` again once enraged. */
    private val summonedIn = java.util.IdentityHashMap<Npc, MutableSet<Boolean>>()
    private val hounds = java.util.IdentityHashMap<Npc, MutableList<Npc>>()

    override fun ScriptContext.startup() {
        for (k in kinds) {
            for (form in listOf(k.first, k.second)) {
                val name = checkNotNull(form.internalName)
                BossHitHooks.register(name, "vetion:hellhounds") { if (hit.isFromPlayer) maybeSummon(npc) }
                onModifyNpcHit(form) { shielded(npc, hit) }
            }
            onNpcQueue(k.first, queues.death) { rise(npc) }
            // Npc queues dispatch on the visible type: the enraged form's death comes here.
            onNpcQueue(k.second, queues.death) {
                dismissHounds(npc)
                death.deathWithDrops(this)
                resetForm(npc)
            }
            BossArenas.onReset(k.key) {
                for (boss in (enraged + hounds.keys).filter { it.id == k.first.id }) {
                    dismissHounds(boss)
                    resetForm(boss)
                }
            }
        }
    }

    /* Hellhounds */

    private fun maybeSummon(boss: Npc) {
        if (!BossArenas.isBoss(boss) || boss.hitpoints <= 0) return
        if (boss.hitpoints * 2 > boss.baseHitpointsLvl) return
        val form = boss in enraged
        val done = summonedIn.getOrPut(boss) { HashSet() }
        if (!done.add(form)) return
        val k = kind(boss)
        val type = npcTypes[if (form) k.greaterHound else k.hound]
        val target = nearestPlayer(boss)
        val batch = ArrayList<Npc>()
        for (spot in spotsAround(boss).take(HOUNDS)) {
            val hound = Npc(type, spot)
            npcRepo.add(hound, HOUND_MAX_TICKS)
            target?.let { hound.opPlayer2(it, aiInteractions) }
            batch += hound
        }
        hounds[boss] = batch
        VetionFight.houndsSummoned++
    }

    private fun shielded(boss: Npc, hit: HitBuilder) {
        if (hit.type == HitType.Typeless) return
        if (hounds[boss]?.any(::alive) == true) hit.damage = 0
    }

    private fun dismissHounds(boss: Npc) {
        for (h in hounds.remove(boss).orEmpty()) if (alive(h)) npcRepo.del(h, Int.MAX_VALUE)
    }

    /* Forms */

    private suspend fun StandardNpcAccess.rise(npc: Npc) {
        dismissHounds(npc)
        noneMode()
        npc.hideAllOps()
        anim(VetionSeqs.enrage)
        delay(RING_TICKS)
        val k = kind(npc)
        ring(npc, k.ringMax)
        val type = npcTypes[k.second]
        npc.transmog(type, Int.MAX_VALUE)
        npc.copyStats(type)
        npc.hitpoints = npc.baseHitpointsLvl
        this@VetionScript.enraged += npc
        VetionFight.rises++
        npc.showAllOps()
        nearestPlayer(npc)?.let { npc.opPlayer2(it, aiInteractions) }
    }

    /** The lightning ring: players 1..[RING] tiles out from his footprint take a hit. */
    private fun ring(npc: Npc, max: Int) {
        val size = npc.visType.size
        for (p in players) {
            if (p.coords.level != npc.coords.level) continue
            val dx = maxOf(npc.coords.x - p.coords.x, p.coords.x - (npc.coords.x + size - 1), 0)
            val dz = maxOf(npc.coords.z - p.coords.z, p.coords.z - (npc.coords.z + size - 1), 0)
            val d = maxOf(dx, dz)
            if (d in 1..RING) p.queueHit(npc, 0, HitType.Typeless, random.of(0, max))
        }
    }

    private fun resetForm(npc: Npc) {
        enraged.remove(npc)
        summonedIn.remove(npc)
        if (npc.transmog == null) return
        npc.resetTransmog()
        npc.copyStats(npcTypes[kind(npc).first])
        npc.hitpoints = npc.baseHitpointsLvl
    }

    /** Free tiles in the ring just outside his footprint. */
    private fun spotsAround(npc: Npc): List<CoordGrid> {
        val size = npc.visType.size
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = npc.coords.translate(x, z)
            if (collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private fun nearestPlayer(npc: Npc): Player? {
        var best: Player? = null
        for (p in players) {
            if (p.coords.level != npc.coords.level) continue
            val d = p.coords.chebyshevDistance(npc.coords)
            if (d <= TARGET_RANGE && (best == null || d < best.coords.chebyshevDistance(npc.coords))) best = p
        }
        return best
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private companion object {
        const val HOUNDS = 2
        const val HOUND_MAX_TICKS = 1000
        const val TARGET_RANGE = 16
        /** Authored: the charge before the ring strikes and its reach (Wiki: none); the max is per boss. */
        const val RING_TICKS = 4
        const val RING = 4
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** Test seams. */
public object VetionFight {
    @Volatile public var houndsSummoned: Int = 0
    @Volatile public var rises: Int = 0
}

object VetionSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<VetionSpawns>("spawns.toml")
    }
}

internal object VetionNpcs : NpcReferences() {
    val vetion = find("vetion")
    val enraged = find("vetion_2")
    val hound = find("vetion_hellhound_jnr")
    val greater_hound = find("vetion_hellhound_snr")
    val calvarion = find("vetion_single")
    val calvarion_enraged = find("vetion_2_single")
    val calvarion_hound = find("vetion_hellhound_jnr_singles")
    val calvarion_greater_hound = find("vetion_hellhound_snr_singles")
}

internal object VetionSeqs : SeqReferences() {
    val enrage = find("npc_vetion_enrage_01")
}
