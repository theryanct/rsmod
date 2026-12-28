package org.rsmod.content.bosses.obor

import jakarta.inject.Inject
import java.util.ArrayDeque
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Obor, the hill giant boss (OSRS Wiki "Obor", Mechanics). His arena, stats, drops and KC come from
 * specs/obor.toml (per Ryan: no giant key, the gate just opens); this script is his hook
 * `obor_attacks`:
 * - Style per attack: not next to the player he throws (ranged) and walks in when the player prays
 *   Protect from Missiles, else with a 1/3 chance. Next to the player: Protect from Melee -> 50%
 *   melee / 50% ranged; Protect from Missiles -> 1/3 ranged, else melee. With neither prayer the
 *   Wiki gives no split: obor.toml `[estimates] in_reach_unprayed_ranged_percent`.
 * - His "ranged" is a stomp: rocks fall on the player (giant_basic_stamp, rockfall,
 *   human_rockfall_merge on the player; ids from a Zenyte Obor script, names from the cache).
 * - His ranged attack deals 50% less under Protect from Missiles (instead of being blocked).
 * - Melee: 25% chance to knock the player back a tile (when the tile behind is free;
 *   human_troll_flyback), then a 1/3 chance to knock them down: a short freeze (api/player
 *   PlayerFreeze; length obor.toml `[estimates] knockdown_ticks`) with human_knockdown.
 * - The climbing rocks (Climb) cross the spiked fence in his lair.
 */
public class OborScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcList: NpcList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val steps by lazy { StepValidator(collision) }

    private val unprayedRangedPercent by lazy {
        val spec = BossSpecLoader.loadAll().first { it.key == "obor" }
        (spec.estimates["in_reach_unprayed_ranged_percent"] as Number).toInt()
    }

    private val knockdownTicks by lazy {
        val spec = BossSpecLoader.loadAll().first { it.key == "obor" }
        (spec.estimates["knockdown_ticks"] as Number).toInt()
    }

    private val ranged by lazy {
        NpcAttackChoice.Ranged(maxHit = 26, speed = 6, anim = OborSeqs.stomp, impact = OborSpots.rockfall, projectile = false)
    }

    /** Rolled ranged damage per (Obor, target), consumed by the hit modifier in queue order. */
    private val pendingRanged = HashMap<Long, ArrayDeque<Int>>()

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(OBOR) { npc, target -> chooseAttack(npc, target) }
        PlayerHitModifiers.register { target -> halveProtectedRanged(this, target) }
        onEvent<NpcAttackHitEvent> { onAttack(npc, target, type, damage) }
        onOpLoc1(OborLocs.climbing_rocks) { climbRocks() }
    }

    /* Style choice (Wiki Mechanics) */

    private fun chooseAttack(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        val prayMelee = target.vars[varbits.protect_from_melee] == 1
        val prayMissiles = target.vars[varbits.protect_from_missiles] == 1
        if (!NpcAttackChoosers.meleeReach(npc, target)) {
            val approach = prayMissiles || random.of(3) == 0
            setReach(npc, if (approach) 1 else RANGED_REACH)
            return ranged
        }
        // Next to the player: keep the ranged reach so he throws again if the player steps away.
        setReach(npc, RANGED_REACH)
        val throwRocks =
            when {
                prayMelee -> random.of(2) == 0
                prayMissiles -> random.of(3) == 0
                else -> random.of(100) < unprayedRangedPercent
            }
        return if (throwRocks) ranged else NpcAttackChoice.Melee()
    }

    /**
     * His ap range: 1 walks him in to melee, [RANGED_REACH] throws from afar. Kept in [NpcApRanges]
     * (his mode rebuilds the interaction every tick) and set on the live interaction for this tick.
     */
    private fun setReach(npc: Npc, range: Int) {
        NpcApRanges[npc] = range
        npc.interaction?.apRange = range
    }

    /* Ranged: 50% less under Protect from Missiles */

    private fun onAttack(npc: Npc, target: Player, type: HitType, damage: Int) {
        if (npc.type.internalName != OBOR || !BossArenas.isBoss(npc)) return
        when (type) {
            HitType.Ranged -> {
                pendingRanged.getOrPut(key(npc.slotId, target)) { ArrayDeque() }.addLast(damage)
                if (damage > 0) target.anim(OborSeqs.rockfall_hit)
            }
            HitType.Melee -> if (random.of(100) < KNOCKBACK_PERCENT) knockBack(npc, target)
            else -> Unit
        }
    }

    private fun halveProtectedRanged(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc || hit.type != HitType.Ranged) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        if (npc.type.internalName != OBOR) return
        val rolled = pendingRanged[key(slot, target)]?.pollFirst() ?: return
        if (target.vars[varbits.protect_from_missiles] == 1) hit.damage = rolled / 2
    }

    private fun key(npcSlot: Int, target: Player): Long = (npcSlot.toLong() shl 32) or target.slotId.toLong()

    /* Melee knockback */

    private fun knockBack(npc: Npc, target: Player) {
        val size = npc.visType.size
        val from = target.coords
        val dx =
            when {
                from.x < npc.coords.x -> -1
                from.x > npc.coords.x + size - 1 -> 1
                else -> 0
            }
        val dz =
            when {
                from.z < npc.coords.z -> -1
                from.z > npc.coords.z + size - 1 -> 1
                else -> 0
            }
        if (dx == 0 && dz == 0) return
        if (!steps.canTravel(from.level, from.x, from.z, dx, dz)) return
        PathingEntityCommon.telejump(target, collision, from.translate(dx, dz))
        target.mes("Obor's club knocks you back!")
        if (random.of(KNOCKDOWN_CHANCE) == 0 && target.freeze(knockdownTicks, source = npc)) {
            target.anim(OborSeqs.knockdown)
            target.mes("You've been knocked down!")
        } else {
            target.anim(OborSeqs.knockback)
        }
    }

    /* The climbing rocks over the spiked fence */

    private fun ProtectedAccess.climbRocks() {
        val north = player.coords.z >= FENCE_NORTH_Z
        val dest = CoordGrid(player.coords.x.coerceIn(ROCKS_X), if (north) ROCKS_SOUTH_Z else FENCE_NORTH_Z, 0)
        mes("You climb over the rocks.")
        telejump(dest)
    }

    private companion object {
        const val OBOR = "hillgiant_boss"
        /** His throw's reach (api/combat npc_hybrid.tsv). */
        const val RANGED_REACH = 10
        const val KNOCKBACK_PERCENT = 25
        /** Wiki: a knockback knocks the player down with a 1/3 chance. */
        const val KNOCKDOWN_CHANCE = 3
        /** The rocks (2x2 at 3091,9805) sit in the fence row (z 9806-9807). */
        val ROCKS_X = 3091..3092
        const val FENCE_NORTH_Z = 9807
        const val ROCKS_SOUTH_Z = 9804
    }
}

internal object OborLocs : LocReferences() {
    val climbing_rocks = find("hillgiant_boss_climbingrocks")
}

internal object OborSeqs : SeqReferences() {
    val stomp = find("giant_basic_stamp")
    val rockfall_hit = find("human_rockfall_merge")
    val knockback = find("human_troll_flyback")
    val knockdown = find("human_knockdown")
}

internal object OborSpots : SpotanimReferences() {
    val rockfall = find("rockfall")
}
