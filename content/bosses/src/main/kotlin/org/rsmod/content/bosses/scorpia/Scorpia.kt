package org.rsmod.content.bosses.scorpia

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Scorpia (specs/scorpia.toml: stats, melee, drops, KC; poison 20 from generic-poison's
 * poison.tsv). This script is her hook `scorpia_guardians` (Wiki "Scorpia's guardian"):
 * - The first player hit on her once she is at or below half health (99 of 200) summons two
 *   guardians beside her, once per fight: killed guardians do not come back.
 * - Each guardian heals her 8 every 3 ticks (1.8 s) while within 3 tiles of her; one that has not
 *   healed her for 25 ticks (15 s) despawns (frozen, or she was lured away).
 * - They go when she dies.
 */
public class ScorpiaScript
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val summoned: MutableSet<Npc> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    private val guardians = java.util.IdentityHashMap<Npc, MutableList<Npc>>()
    /** Each guardian's map clock at its last heal (or its spawn). */
    private val lastHeal = java.util.IdentityHashMap<Npc, Int>()

    override fun ScriptContext.startup() {
        BossHitHooks.register(SCORPIA, "scorpia:guardians") {
            if (hit.isFromPlayer) maybeSummon(npc)
        }
        onNpcQueueWithArgs<Npc>(ScorpiaQueues.guardian_heal) { guardianTick(npc, it.args) }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == SCORPIA) dismiss(npc) }
        BossArenas.onReset(SCORPIA) { for (boss in guardians.keys.toList()) dismiss(boss) }
    }

    private fun maybeSummon(boss: Npc) {
        if (!BossArenas.isBoss(boss) || boss.hitpoints <= 0 || boss in summoned) return
        if (boss.hitpoints * 2 >= boss.baseHitpointsLvl) return
        summoned += boss
        val type = npcTypes[ScorpiaNpcs.guardian]
        val batch = ArrayList<Npc>()
        for (spot in spotsAround(boss).take(GUARDIANS)) {
            val guardian = Npc(type, spot)
            npcRepo.add(guardian, GUARDIAN_MAX_TICKS)
            lastHeal[guardian] = boss.currentMapClock
            // The first heal 3 ticks after they appear, as before rsmod-backlog#1606: a player's hit lands in her npcMain
            // turn, and since NpcRegistry.add gives the guardian this tick's clock, its later turn in the same npcMain
            // counts this queue down already. Wiki: a heal "every 1.8 seconds"; when the first one comes isn't given.
            guardian.queue(ScorpiaQueues.guardian_heal, HEAL_TICKS + 1, boss)
            batch += guardian
        }
        guardians[boss] = batch
    }

    private fun guardianTick(guardian: Npc, boss: Npc) {
        if (!alive(guardian)) return
        if (!alive(boss) || guardians[boss]?.any { it === guardian } != true) {
            remove(guardian)
            return
        }
        val now = guardian.currentMapClock
        if (inHealRange(guardian, boss)) {
            boss.hitpoints = (boss.hitpoints + HEAL).coerceAtMost(boss.baseHitpointsLvl)
            lastHeal[guardian] = now
            ScorpiaGuardians.heals++
        } else if (now - (lastHeal[guardian] ?: now) >= IDLE_DESPAWN_TICKS) {
            remove(guardian)
            return
        }
        guardian.queue(ScorpiaQueues.guardian_heal, HEAL_TICKS, boss)
    }

    /** Within [HEAL_RANGE] tiles of her footprint (same level). */
    private fun inHealRange(guardian: Npc, boss: Npc): Boolean {
        if (guardian.coords.level != boss.coords.level) return false
        val size = boss.visType.size
        val dx = maxOf(boss.coords.x - guardian.coords.x, guardian.coords.x - (boss.coords.x + size - 1), 0)
        val dz = maxOf(boss.coords.z - guardian.coords.z, guardian.coords.z - (boss.coords.z + size - 1), 0)
        return maxOf(dx, dz) <= HEAL_RANGE
    }

    /** Free tiles in the ring just outside her footprint. */
    private fun spotsAround(boss: Npc): List<CoordGrid> {
        val size = boss.visType.size
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = boss.coords.translate(x, z)
            if (collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun remove(guardian: Npc) {
        lastHeal.remove(guardian)
        if (guardian.isSlotAssigned) npcRepo.del(guardian, Int.MAX_VALUE)
    }

    private fun dismiss(boss: Npc) {
        for (g in guardians.remove(boss).orEmpty()) remove(g)
        summoned -= boss
    }

    private companion object {
        const val SCORPIA = "scorpia"
        const val GUARDIANS = 2
        const val HEAL = 8
        const val HEAL_TICKS = 3
        const val HEAL_RANGE = 3
        const val IDLE_DESPAWN_TICKS = 25
        /** A cap only: guardians go when idle, killed, or she dies. */
        const val GUARDIAN_MAX_TICKS = 1000
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** Test seam: guardian heals so far. */
public object ScorpiaGuardians {
    @Volatile public var heals: Int = 0
}

object ScorpiaSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<ScorpiaSpawns>("spawns.toml")
    }
}

internal object ScorpiaNpcs : NpcReferences() {
    val guardian = find("scorpia_guardian")
}

internal object ScorpiaQueues : QueueReferences() {
    /** Custom queue (65740, world range): a guardian's 3-tick heal on Scorpia. */
    val guardian_heal = find("scorpia_guardian_heal")
}
