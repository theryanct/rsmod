package org.rsmod.content.bosses.thermy

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.hit.modifier.NoopPlayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Thermonuclear smoke devil (Wiki "Thermonuclear smoke devil", "/Strategies", "Smoke Devil
 * Dungeon"): a world boss in its cave off the Smoke Devil Dungeon (north-west of the entrance; the
 * dungeon's own entrance is a generated transport).
 *
 * - The boss crevice: Use (into the cave) and Peek (the players inside); the cave's exit crevice.
 * - No Slayer task needed (Ryan's per-visit rule; the 93 Slayer level stays, from slayer_req); kills
 *   still count for a smoke devil task (slayer.tsv's smoke devils category lists the boss).
 * - Its attack: magical ranged (a magical-ranged accuracy roll) with 100% prayer penetration, max 8
 *   every 2 ticks (Wiki infobox).
 * - Not here yet (BACKLOG): the dungeon's smoke damage without a face mask, and the boss walking
 *   through other npcs.
 */
public class ThermyScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val accuracy: AccuracyFormulae,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(ThermyLocs.crevice) { telejump(CAVE_INSIDE) }
        onOpLoc2(ThermyLocs.crevice) { peek() }
        onOpLoc1(ThermyLocs.crevice_exit) { telejump(CAVE_OUTSIDE) }
        NpcAttackChoosers.register(BOSS) { _, _ ->
            NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> smoke(boss, player) }
        }
    }

    private fun ProtectedAccess.peek() {
        val count = BossArenas.specs.firstOrNull { it.key == KEY }?.let { spec -> players.count { spec.contains(it.coords) } } ?: 0
        // Authored (not Wiki): the Wiki gives no line for the peek.
        mes(if (count == 1) "There is 1 adventurer in the cave." else "There are $count adventurers in the cave.")
    }

    private fun smoke(boss: Npc, player: Player) {
        boss.anim(boss.visType.param(params.attack_anim))
        player.spotanim(ThermySpots.smoke_impact)
        val damage = if (accuracy.rollMagicalRangedAccuracy(boss, player, random)) random.of(0, MAX_HIT) else 0
        player.queueHit(boss, 0, HitType.Ranged, damage, modifier = NoopPlayerHitModifier)
        ThermyFight.attacks++
    }

    public companion object {
        public const val KEY: String = "thermonuclear_smoke_devil"
        public const val BOSS: String = "smoke_devil_boss"
        public const val MAX_HIT: Int = 8
        public const val ATTACK_SPEED: Int = 2

        /** East of the boss crevice (2378,9452), in the dungeon. */
        public val CAVE_OUTSIDE: CoordGrid = CoordGrid(2379, 9452, 0)
        /** In the cave, west of its exit crevice (2377,9452). */
        public val CAVE_INSIDE: CoordGrid = CoordGrid(2376, 9452, 0)
    }
}

/** Test counters. */
public object ThermyFight {
    @Volatile public var attacks: Int = 0

    public fun reset() {
        attacks = 0
    }
}

public object ThermySpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<ThermySpawns>("spawns.toml")
    }
}

internal object ThermyLocs : LocReferences() {
    val crevice = find("slayer_cave_smokedevil_boss_entrance")
    val crevice_exit = find("slayer_cave_smokedevil_boss_exit")
}

internal object ThermySpots : SpotanimReferences() {
    val smoke_impact = find("smoke_devil_smoke_player_spotanim")
}
