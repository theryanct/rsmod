package org.rsmod.content.bosses.kq

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Kalphite Queen (OSRS Wiki "Kalphite Queen", "Kalphite Queen/Strategies"). Her arena, stats,
 * drops and KC come from specs/kalphite_queen.toml; this script is her hook `kalphite_queen`:
 * - Two forms: when the crawling form dies she sheds her exoskeleton and, 20 ticks later, fights
 *   on as the airborne form at full health (the same npc, transmogged; its type's stats and
 *   defences: the Wiki's "prayers that only add Defence" are those defence bonuses). Drops and the
 *   kill count come from the airborne form's death; then the crawling form respawns.
 * - Melee next to the target, else ranged (barbed spines; a hit drains 1 Prayer) or magic, 31 max
 *   hit each, 4 ticks. The in-reach split is not on the Wiki: `[estimates]`.
 * - The two lair ropes: a rope used on each tunnel entrance is tied there for good (cache varbits
 *   `kalphite_rope_1` / `kalphite_chamber_entrance`); the Wiki's rope used up per visit (until the
 *   hard Desert Diary) is a per-entry cost, which Ryan rules out.
 * Not built: ranged splash on players beside the target, magic bouncing between players, the
 * 20-minute revert to the crawling form, worker hatching from cocoons.
 */
public class KalphiteQueenScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val death: NpcDeath,
    private val aiInteractions: AiPlayerInteractions,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Queens currently in the airborne form (identity). */
    private val airborne: MutableSet<Npc> =
        java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    private val inReachMeleePercent by lazy {
        val spec = BossSpecLoader.loadAll().first { it.key == KEY }
        (spec.estimates["in_reach_melee_percent"] as Number).toInt()
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(QUEEN) { npc, target -> chooseAttack(npc, target) }
        onEvent<NpcAttackHitEvent> { if (npc.type.internalName == QUEEN) onHit(target, type, damage) }
        onNpcQueue(KqNpcs.crawling, queues.death) { transform(npc) }
        // Npc queues dispatch on the visible type, so the transmogged (airborne) form's death comes
        // here, not to the crawling handler (CI run 47730339929: the default death counted the kill
        // and left her airborne at 0 hp).
        onNpcQueue(KqNpcs.airborne, queues.death) {
            val hero = findHero(players)
            val at = npc.coords
            death.deathWithDrops(this)
            // One consumables roll per drop-table roll (the boss drop multiplier, default 1x).
            hero?.let { h -> repeat(h.bossDropMultiplier.coerceAtLeast(1)) { dropConsumable(h, at) } }
            // Wiki "Kq head (tattered)": guaranteed on the 256th kill (the kill count is counted on
            // NpcKilledEvent, published by the death above).
            hero?.let { h ->
                if (h.collectionLog.kills[KC_NAME] == TATTERED_KC) {
                    objRepo.add(KqObjs.tattered_head, at, constants.lootdrop_duration, h, 1)
                }
            }
            resetForm(npc)
        }
        BossArenas.onReset(KEY) { airborne.toList().forEach { resetForm(it) } }
        onOpLocU(KqLocs.burrow_norope, KqObjs.rope) { tieRope(KqVarBits.burrow_rope) }
        onOpLocU(KqLocs.chamber_norope, KqObjs.rope) { tieRope(KqVarBits.chamber_rope) }
        onOpLoc1(KqLocs.burrow_withrope) { climbDown() }
    }

    /* Forms */

    private suspend fun org.rsmod.api.npc.access.StandardNpcAccess.transform(npc: Npc) {
        val hero = findHero(players)
        noneMode()
        npc.hideAllOps()
        anim(KqSeqs.crawling_death)
        delay(SHED_TICKS)
        val airborneType = npcTypes[KqNpcs.airborne]
        npc.transmog(airborneType, Int.MAX_VALUE)
        npc.copyStats(airborneType)
        npc.hitpoints = npc.baseHitpointsLvl
        this@KalphiteQueenScript.airborne += npc
        anim(KqSeqs.emerging)
        delay(TRANSFORM_TICKS - SHED_TICKS)
        npc.showAllOps()
        hero?.let { npc.opPlayer2(it, aiInteractions) }
    }

    private fun resetForm(npc: Npc) {
        airborne.remove(npc)
        if (npc.transmog == null) return
        npc.resetTransmog()
        npc.copyStats(npcTypes[KqNpcs.crawling])
        npc.hitpoints = npc.baseHitpointsLvl
    }

    /**
     * Wiki Drops: "The player will always receive two items ... one from the regular drop table, and
     * one from the Consumables table" (drop_tables.tsv `963` is the regular table; nine 1/9 rows).
     */
    private fun dropConsumable(hero: Player, at: CoordGrid) {
        val (type, count) = KqObjs.consumables[random.of(KqObjs.consumables.size)]
        objRepo.add(type, at, constants.lootdrop_duration, hero, count)
    }

    /* Attacks */

    private fun chooseAttack(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        val flying = npc.transmog != null
        if (NpcAttackChoosers.meleeReach(npc, target) && random.of(100) < inReachMeleePercent) {
            return NpcAttackChoice.Melee()
        }
        val anim = if (flying) KqSeqs.airborne_ranged else KqSeqs.crawling_ranged
        return if (random.of(2) == 0) {
            NpcAttackChoice.Ranged(MAX_HIT, ATTACK_SPEED, anim = anim, travel = KqSpots.spine)
        } else {
            NpcAttackChoice.Magic(
                MAX_HIT,
                ATTACK_SPEED,
                anim = anim,
                impact = KqSpots.glow_impact,
                travel = KqSpots.glow_travel,
            )
        }
    }

    /** Wiki: "Her Ranged attacks will drain 1 prayer point" (when they deal damage, Strategies). */
    private fun onHit(target: Player, type: HitType, damage: Int) {
        if (type == HitType.Ranged && damage > 0) target.statSub(stats.prayer, constant = 1, percent = 0)
    }

    /* The lair ropes */

    private fun ProtectedAccess.tieRope(varbit: org.rsmod.game.type.varbit.VarBitType) {
        if (player.vars[varbit] != 0) return
        invDel(inv, KqObjs.rope, 1)
        VarPlayerIntMapSetter.set(player, varbit, 1)
        // Authored line (not Wiki).
        mes("You tie the rope securely in place.")
    }

    private fun ProtectedAccess.climbDown() {
        telejump(LAIR_TOP)
        // Desert Easy: "Enter the Kalphite Hive." (the burrow's tunnels: Quest Helper's zone).
        diaries.complete(player, DiaryTask.DesertKalphiteHive)
    }

    private companion object {
        const val KEY = "kalphite_queen"
        /** The collection log's kill count key (BossToolkit kcName). */
        const val KC_NAME = "kalphite queen"
        const val TATTERED_KC = 256
        const val QUEEN = "kalphite_queen"
        const val MAX_HIT = 31
        const val ATTACK_SPEED = 4
        /** Wiki: the transition to the airborne form takes 20 ticks. */
        const val TRANSFORM_TICKS = 20
        const val SHED_TICKS = 8
        /** Under the rope in the lair (the cache transport of the burrow entrance). */
        val LAIR_TOP = CoordGrid(3483, 9510, 2)
    }
}

internal object KqNpcs : NpcReferences() {
    val crawling = find("kalphite_queen")
    val airborne = find("kalphite_flyingqueen")
}

internal object KqSeqs : SeqReferences() {
    val crawling_death = find("kalphite_update_queen_death")
    val emerging = find("kalphite_update_flying_queen_emerging")
    val crawling_ranged = find("kalphite_update_queen_ranged_attack")
    val airborne_ranged = find("kalphite_update_flying_queen_ranged_attack")
}

internal object KqSpots : SpotanimReferences() {
    val spine = find("kalphite_queen_spine")
    val glow_travel = find("kalphite_glow_travel")
    val glow_impact = find("kalphite_glow_impact")
}

internal object KqLocs : LocReferences() {
    val burrow_norope = find("kalphite_burrow_entrance_norope")
    val burrow_withrope = find("kalphite_burrow_entrance_withrope")
    val chamber_norope = find("kalphite_chamber_entrance_norope")
}

internal object KqObjs : ObjReferences() {
    val rope = find("rope")
    val tattered_head = find("poh_pitydrop_kalphitequeen")
    val consumables =
        listOf(
            find("monkfish") to 3,
            find("shark") to 2,
            find("dark_crab") to 2,
            find("4dosepotionofsaradomin") to 1,
            find("4doseprayerrestore") to 2,
            find("4dose2restore") to 1,
            find("2dose2combat") to 1,
            find("3doserangerspotion") to 1,
            find("2dose2antipoison") to 1,
        )
}

internal object KqVarBits : VarBitReferences() {
    /** Multiloc `kalphite_burrow_entrance`: 0 no rope, 1 rope (Climb-down). */
    val burrow_rope = find("kalphite_rope_1")
    /** Multiloc `kalphite_chamber_entrance_update`: 0 no rope, 1 rope (normal), 2 private. */
    val chamber_rope = find("kalphite_chamber_entrance")
}
