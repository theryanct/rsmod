package org.rsmod.content.bosses.gwd

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.content.bosses.toolkit.BossRoom
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * General Graardor (specs/general_graardor.toml: stats, melee, drops, KC, arena). This script is
 * his hook `graardor` (Wiki "General Graardor" + "/Strategies"):
 * - Out of melee range he walks in. In melee range a third of his attacks are the slam, a ranged
 *   attack on every player in the chamber for 15-35 each (equal chance), with its own accuracy
 *   roll per player; Protect from Missiles blocks it. The rest are his crush melee.
 * - His bodyguards (Strongstack melee, Steelwill magic, Grimspike ranged; world spawns in
 *   gwd/spawns.toml) attack the last player to hit him.
 * - The chamber reset (empty room: spec `reset`) heals them and puts them back on their spawns
 *   with him.
 */
public class GraardorScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcList: NpcList,
    private val collision: CollisionFlagMap,
    private val accuracy: AccuracyFormulae,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(GRAARDOR) { npc, target -> choose(npc, target) }
        BossHitHooks.register(GRAARDOR, "graardor:bodyguards") {
            if (hit.isFromPlayer) hit.resolvePlayerSource(players)?.let { rally(npc, it) }
        }
        BossArenas.onReset(KEY) { resetBodyguards() }
    }

    private fun choose(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        if (!NpcAttackChoosers.meleeReach(npc, target)) return NpcAttackChoice.Melee
        val slam = GraardorFight.forceSlam ?: (random.of(SLAM_ONE_IN) == 0)
        if (!slam) return NpcAttackChoice.Melee
        return NpcAttackChoice.Special(SPEED) { boss, _ -> slam(boss) }
    }

    /** The slam: every player in his chamber, rolled one by one. */
    private fun slam(boss: Npc) {
        boss.anim(GraardorSeqs.ranged)
        for (player in BossRoom.players(KEY, players)) {
            val damage = if (accuracy.rollRangedAccuracy(boss, player, random)) random.of(SLAM_MIN, SLAM_MAX) else 0
            player.queueHit(boss, SLAM_DELAY, HitType.Ranged, damage)
            GraardorFight.slams++
        }
    }

    private fun rally(boss: Npc, attacker: Player) {
        for (guard in bodyguards(boss)) {
            if (guard.hitpoints <= 0) continue
            guard.opPlayer2(attacker, aiInteractions)
        }
    }

    private fun bodyguards(boss: Npc): List<Npc> =
        npcList.filter {
            it.type.internalName in BODYGUARDS.keys && it.coords.level == boss.coords.level &&
                it.coords.chebyshevDistance(boss.coords) <= ROOM_RADIUS
        }

    private fun resetBodyguards() {
        for (guard in npcList) {
            val home = BODYGUARDS[guard.type.internalName] ?: continue
            if (guard.hitpoints <= 0 || guard.coords.level != home.level) continue
            if (guard.coords.chebyshevDistance(home) > ROOM_RADIUS) continue
            guard.hitpoints = guard.baseHitpointsLvl
            guard.resetMode()
            guard.telejump(collision, home)
        }
    }

    private companion object {
        const val KEY = "general_graardor"
        const val GRAARDOR = "godwars_bandos_avatar"
        /** Wiki: "General Graardor's attack speed is 6". */
        const val SPEED = 6
        /** Wiki: a third of his attacks in melee range are the slam. */
        const val SLAM_ONE_IN = 3
        /** Wiki: 15-35 to everyone in the room, equal chance. */
        const val SLAM_MIN = 15
        const val SLAM_MAX = 35
        /** Authored (not Wiki): the rocks land the tick after the slam. */
        const val SLAM_DELAY = 1
        /** Covers his chamber from any spot in it. */
        const val ROOM_RADIUS = 24
        /** The bodyguards and their Wiki spawns (GWD map, level 2). */
        val BODYGUARDS =
            mapOf(
                "godwars_sergeant_goblin1" to CoordGrid(2866, 5358, 2),
                "godwars_sergeant_goblin2" to CoordGrid(2872, 5352, 2),
                "godwars_sergeant_goblin3" to CoordGrid(2868, 5362, 2),
            )
    }
}

/** Test seam: players the slam has rolled against. */
public object GraardorFight {
    @Volatile public var slams: Int = 0
    /** Tests: true = always slam in reach, false = never; null = the Wiki third. */
    @Volatile public var forceSlam: Boolean? = null

    public fun reset() {
        slams = 0
        forceSlam = null
    }
}

internal object GraardorSeqs : SeqReferences() {
    val ranged = find("godwars_bandos_ranged")
}

/** General Graardor and his bodyguards in his chamber (Wiki spawns). */
object GraardorSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<GraardorSpawns>("spawns.toml")
    }
}
