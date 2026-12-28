package org.rsmod.content.bosses.sarachnis

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.feet
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Sarachnis (OSRS Wiki "Sarachnis" and "Sarachnis/Strategies"). Her arena, stats, drops and KC
 * come from specs/sarachnis.toml; this script is her hook `sarachnis_attacks`:
 * - Melee when the target is next to her, ranged (her own projectile) otherwise.
 * - Healing strike: a hit heals her by 5 (melee) or 10 (ranged). The Wiki says it also heals on
 *   accurate zeros, but the hit event only carries damage, so here only hits above 0 heal her.
 * - Sticky web: every four standard attacks she screeches "Hsss!", webs the target for 6 ticks
 *   (aranea boots negate it, Wiki) and then moves a short distance away.
 * - At 66% and 33% health she summons two Spawn of Sarachnis per player in the lair: the melee
 *   one on the west side, the magic one on the east. They die with her.
 */
public class SarachnisScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val worldRepo: WorldRepository,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val mapClock: MapClock,
) : PluginScript() {
    private class State(var attacks: Int = 0, val thresholds: MutableSet<Int> = HashSet(), val spawns: MutableList<Npc> = ArrayList())

    private val states = IdentityHashMap<Npc, State>()

    private val ranged by lazy {
        NpcAttackChoice.Ranged(
            maxHit = MAX_HIT,
            speed = ATTACK_SPEED,
            anim = SarachnisSeqs.ranged,
            travel = SarachnisSpots.ranged,
        )
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(SARACHNIS) { npc, target -> chooseAttack(npc, target) }
        onEvent<NpcAttackHitEvent> { if (npc.type.internalName == SARACHNIS) onHit(npc, target, type, damage) }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == SARACHNIS) clear(npc) }
        BossArenas.onReset(KEY) { for (boss in states.keys.toList()) clear(boss) }
    }

    /* Style, healing strike, sticky web */

    private fun chooseAttack(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        val state = states.getOrPut(npc) { State() }
        // NvPCombatScript asks every tick: the web cadence counts attacks, so only a choice that
        // swings now (her actionDelay is up) may advance it (the Venenatis fix, b7629f9a1).
        val ready = npc.actionDelay <= mapClock.cycle
        if (ready && state.attacks >= WEB_EVERY) {
            state.attacks = 0
            return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> web(boss, player) }
        }
        if (ready) state.attacks++
        return if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee() else ranged
    }

    private fun onHit(npc: Npc, target: Player, type: HitType, damage: Int) {
        if (!BossArenas.isBoss(npc)) return
        if (damage > 0) {
            val heal = if (type == HitType.Ranged) RANGED_HEAL else MELEE_HEAL
            npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + heal)
        }
        checkSpawns(npc, target)
    }

    private fun web(npc: Npc, target: Player) {
        npc.say("Hsss!")
        npc.anim(SarachnisSeqs.ranged)
        worldRepo.projAnim(npc, target, SarachnisSpots.web, projanims.arrow)
        val boots = target.feet?.id == SarachnisObjs.aranea_boots.id
        if (!boots) target.freeze(WEB_TICKS, source = npc)
        moveAway(npc)
    }

    /** "Moving a short distance away from where she was": a free spot 3-5 tiles off, inside the tomb. */
    private fun moveAway(npc: Npc) {
        val from = npc.coords
        val size = npc.visType.size
        val spots = ArrayList<CoordGrid>()
        for (dx in -MOVE_MAX..MOVE_MAX) for (dz in -MOVE_MAX..MOVE_MAX) {
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) < MOVE_MIN) continue
            val c = from.translate(dx, dz)
            if (c.x !in INNER_X || c.z !in INNER_Z) continue
            if (footprintFree(c, size)) spots += c
        }
        if (spots.isEmpty()) return
        npc.walk(spots[random.of(spots.size)])
    }

    private fun footprintFree(sw: CoordGrid, size: Int): Boolean {
        for (x in 0 until size) for (z in 0 until size) {
            if (collision[sw.x + x, sw.z + z, sw.level] and BLOCKING != 0) return false
        }
        return true
    }

    /* Spawns at 66% and 33% */

    private fun checkSpawns(npc: Npc, target: Player) {
        val state = states.getOrPut(npc) { State() }
        val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
        for (threshold in SPAWN_AT) {
            if (percent > threshold || !state.thresholds.add(threshold)) continue
            val inLair = players.filter { inLair(it.coords) }.ifEmpty { listOf(target) }
            for (player in inLair) {
                state.spawns += spawn(SarachnisNpcs.melee_spawn, WEST_SPAWN, player)
                state.spawns += spawn(SarachnisNpcs.mage_spawn, EAST_SPAWN, player)
            }
        }
    }

    private fun spawn(type: NpcType, at: CoordGrid, target: Player): Npc {
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, SPAWN_TICKS)
        npc.opPlayer2(target, aiInteractions)
        return npc
    }

    private fun clear(boss: Npc) {
        val state = states.remove(boss) ?: return
        for (spawn in state.spawns) if (spawn.isSlotAssigned && spawn.hitpoints > 0) npcRepo.del(spawn, Int.MAX_VALUE)
    }

    private fun inLair(c: CoordGrid): Boolean = c.level == 0 && c.x in LAIR_X && c.z in LAIR_Z

    private companion object {
        const val KEY = "sarachnis"
        const val SARACHNIS = "sarachnis"
        /** Wiki infobox: max hit 31, attack speed 4. */
        const val MAX_HIT = 31
        const val ATTACK_SPEED = 4
        /** Strategies: "heals 5 health for every successful melee attack, and 10 ... ranged". */
        const val MELEE_HEAL = 5
        const val RANGED_HEAL = 10
        /** Strategies: "Every four standard attacks ... bound for 6 ticks". */
        const val WEB_EVERY = 4
        const val WEB_TICKS = 6
        const val MOVE_MIN = 3
        const val MOVE_MAX = 5
        val SPAWN_AT = listOf(66, 33)
        /** Spawns live until killed, she dies or the lair resets (5 minutes as a cap). */
        const val SPAWN_TICKS = 500
        /** The tomb (specs/sarachnis.toml arena) and where her 5x5 south-west corner may stand. */
        val LAIR_X = 1833..1850
        val LAIR_Z = 9893..9911
        val INNER_X = 1834..1845
        val INNER_Z = 9894..9906
        val WEST_SPAWN = CoordGrid(1835, 9901, 0)
        val EAST_SPAWN = CoordGrid(1848, 9901, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

internal object SarachnisNpcs : NpcReferences() {
    val melee_spawn = find("sarachnis_melee_spawn")
    val mage_spawn = find("sarachnis_mage_spawn")
}

internal object SarachnisSeqs : SeqReferences() {
    val ranged = find("hosdun_spider_boss_attack_ranged")
}

internal object SarachnisSpots : SpotanimReferences() {
    val ranged = find("sarachnis_rangeproj")
    val web = find("sarachnis_web_proj")
}

internal object SarachnisObjs : ObjReferences() {
    val aranea_boots = find("aranea_boots")
}
