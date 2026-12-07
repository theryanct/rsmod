package org.rsmod.content.bosses.vetion

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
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
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Vet'ion (specs/vetion.toml: stats, drops, KC, and his attacks through spec_attacks: lightning and
 * the shield bash). This script is his hook `vetion` (Wiki "Vet'ion" + "/Strategies"):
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
    private val enraged: MutableSet<Npc> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    /** Forms whose hellhounds have come: `npc` (first form) and `npc` again once enraged. */
    private val summonedIn = java.util.IdentityHashMap<Npc, MutableSet<Boolean>>()
    private val hounds = java.util.IdentityHashMap<Npc, MutableList<Npc>>()

    override fun ScriptContext.startup() {
        BossHitHooks.register(VETION, "vetion:hellhounds") { if (hit.isFromPlayer) maybeSummon(npc) }
        onModifyNpcHit(VetionNpcs.vetion) { shielded(npc, hit) }
        onModifyNpcHit(VetionNpcs.enraged) { shielded(npc, hit) }
        onNpcQueue(VetionNpcs.vetion, queues.death) { rise(npc) }
        // Npc queues dispatch on the visible type: the enraged form's death comes here.
        onNpcQueue(VetionNpcs.enraged, queues.death) {
            dismissHounds(npc)
            death.deathWithDrops(this)
            resetForm(npc)
        }
        BossArenas.onReset(KEY) { for (boss in (enraged + hounds.keys).toList()) { dismissHounds(boss); resetForm(boss) } }
    }

    /* Hellhounds */

    private fun maybeSummon(boss: Npc) {
        if (!BossArenas.isBoss(boss) || boss.hitpoints <= 0) return
        if (boss.hitpoints * 2 > boss.baseHitpointsLvl) return
        val form = boss in enraged
        val done = summonedIn.getOrPut(boss) { HashSet() }
        if (!done.add(form)) return
        val type = npcTypes[if (form) VetionNpcs.greater_hound else VetionNpcs.hound]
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
        ring(npc)
        val type = npcTypes[VetionNpcs.enraged]
        npc.transmog(type, Int.MAX_VALUE)
        npc.copyStats(type)
        npc.hitpoints = npc.baseHitpointsLvl
        this@VetionScript.enraged += npc
        VetionFight.rises++
        npc.showAllOps()
        nearestPlayer(npc)?.let { npc.opPlayer2(it, aiInteractions) }
    }

    /** The lightning ring: players 1..[RING] tiles out from his footprint take a hit. */
    private fun ring(npc: Npc) {
        val size = npc.visType.size
        for (p in players) {
            if (p.coords.level != npc.coords.level) continue
            val dx = maxOf(npc.coords.x - p.coords.x, p.coords.x - (npc.coords.x + size - 1), 0)
            val dz = maxOf(npc.coords.z - p.coords.z, p.coords.z - (npc.coords.z + size - 1), 0)
            val d = maxOf(dx, dz)
            if (d in 1..RING) p.queueHit(npc, 0, HitType.Typeless, random.of(0, RING_MAX))
        }
    }

    private fun resetForm(npc: Npc) {
        enraged.remove(npc)
        summonedIn.remove(npc)
        if (npc.transmog == null) return
        npc.resetTransmog()
        npc.copyStats(npcTypes[VetionNpcs.vetion])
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
        const val KEY = "vetion"
        const val VETION = "vetion"
        const val HOUNDS = 2
        const val HOUND_MAX_TICKS = 1000
        const val TARGET_RANGE = 16
        /** Authored: the charge before the ring strikes, and its reach and max (Wiki: none). */
        const val RING_TICKS = 4
        const val RING = 4
        const val RING_MAX = 44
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
}

internal object VetionSeqs : SeqReferences() {
    val enrage = find("npc_vetion_enrage_01")
}
