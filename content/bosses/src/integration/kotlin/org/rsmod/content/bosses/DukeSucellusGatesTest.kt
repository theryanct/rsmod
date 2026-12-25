package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Duke Sucellus's gates (dt2_ghorrock_gate_boss 49138, the cache's: a wall on the south edge of 3039,6433) in every
 * state of his fight, so nobody is ever shut in or out (manager 2026-12-23): they lead out while he is alive and
 * fighting, after his death, and back in afterwards to one fresh Duke; a logout mid-fight saves the player outside
 * (spec safe_logout) and the gates lead back in; a death mid-fight leaves the arena empty and him reset, and the gates
 * lead back in. His exit gate dt2_ghorrock_gate_boss_exit 49139 has nothing to bind: the cache places none (the spec's
 * exit is via_entry, the same gates). On an empty test map, his arena's zones allocated.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DukeSucellusGatesTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcs: NpcList)

    @Test
    fun GameTestState.`his gates lead out in the middle of the fight and back in to one fresh duke`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val gates = enter(deps)
            val boss = fight(deps)
            walkOut(gates) { "mid-fight; duke hp ${boss.hitpoints}" }
            openFromOutside(gates)
            fresh(deps)
            walkOut(gates) { "after coming back in" }
        }

    @Test
    fun GameTestState.`after his death his gates lead out and back in to one fresh duke`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val gates = enter(deps)
            val boss = fight(deps)
            player.placeAt(BESIDE)
            player.setBaseLevel(stats.attack, 99)
            player.setCurrentLevel(stats.attack, 99)
            player.setBaseLevel(stats.strength, 99)
            player.setCurrentLevel(stats.strength, 99)
            boss.hitpoints = 1
            player.opNpc2(boss)
            advanceUntil({ dukes(deps).none { it.hitpoints > 0 } }, timeoutTicks = FIGHT_TICKS) {
                player.setCurrentLevel(stats.hitpoints, HELD_HP)
                "he never died: hp ${boss.hitpoints}, player at ${player.coords}"
            }
            advance(ticks = 15)
            walkOut(gates) { "after his death" }
            openFromOutside(gates)
            fresh(deps)
        }

    @Test
    fun GameTestState.`a logout mid-fight saves the player outside and his gates lead back in`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val gates = enter(deps)
            fight(deps)
            relog()
            advance(ticks = 2)
            check(player.coords == EXIT_LAND) { "logged back in at ${player.coords}, not outside at $EXIT_LAND" }
            openFromOutside(gates)
            fresh(deps)
            walkOut(gates) { "after the relog" }
        }

    @Test
    fun GameTestState.`a death mid-fight leaves him reset and his gates lead back in`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, PlayerDeathScript::class) { deps ->
            val gates = enter(deps)
            val boss = fight(deps)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 400)
            advanceUntil({ !inArena(player.coords) }, timeoutTicks = DEATH_TICKS) { "still in his arena at ${player.coords}" }
            advance(ticks = 5)
            // The arena emptied (reset on_death): no Duke is left with his damage.
            val hurt = dukes(deps).filter { it.hitpoints < it.baseHitpointsLvl }
            check(hurt.isEmpty()) { "he kept his damage: ${hurt.map { it.hitpoints }} (was ${boss.hitpoints})" }
            player.placeAt(EXIT_LAND)
            player.setCurrentLevel(stats.hitpoints, HELD_HP)
            advance(ticks = 2)
            openFromOutside(gates)
            fresh(deps)
            walkOut(gates) { "after dying and coming back" }
        }

    /** The gates placed as the cache has them; the player opens them from the corridor and lands inside. */
    private fun GameTestScope.enter(deps: Deps): BoundLocInfo {
        for (dx in -24..24 step 8) for (dz in -32..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, HELD_HP)
        val type = findLocTypes { it.internalName == GATE }.first()
        check(type.op[0].equals("Open", ignoreCase = true)) { "the gates' op1 is ${type.op[0]}" }
        val gates = placeMapLoc(GATES, type, LocShape.WallStraight, LocAngle.South)
        player.placeAt(EXIT_LAND)
        advance(ticks = 10)
        openFromOutside(gates)
        fresh(deps)
        return gates
    }

    /** He fights the player beside him until he has hit them once; the player is held at [HELD_HP]. */
    private fun GameTestScope.fight(deps: Deps): Npc {
        val boss = dukes(deps).single()
        boss.infoProtocol = ObservedNpcInfo
        player.placeAt(BESIDE)
        boss.opPlayer2(player, deps.ai)
        advanceUntil({ player.hitpoints < HELD_HP }, timeoutTicks = FIGHT_TICKS) { "he never hit the player; at ${boss.coords} hp ${boss.hitpoints}" }
        check(inArena(player.coords)) { "the fight is outside his arena: ${player.coords}" }
        return boss
    }

    private fun GameTestScope.openFromOutside(gates: BoundLocInfo) {
        player.placeAt(EXIT_LAND)
        player.opLoc1(gates)
        advanceUntil({ player.coords == ENTRY_LAND }, timeoutTicks = OP_TICKS) { "Open from outside didn't lead in: at ${player.coords}" }
    }

    /** From wherever the player is in the arena, they walk to the gates' tile and open them; they land outside. */
    private fun GameTestScope.walkOut(gates: BoundLocInfo, what: () -> String) {
        player.opLoc1(gates)
        advanceUntil({ player.coords == EXIT_LAND }, timeoutTicks = WALK_OUT_TICKS) {
            player.setCurrentLevel(stats.hitpoints, HELD_HP)
            "${what()}: the gates didn't lead out, at ${player.coords} interaction=${player.interaction}"
        }
    }

    /** One Duke, at full hitpoints. */
    private fun GameTestScope.fresh(deps: Deps) {
        advance(ticks = 2)
        val all = dukes(deps)
        check(all.size == 1) { "${all.size} dukes: ${all.map { "${it.coords} hp ${it.hitpoints}" }}" }
        check(all[0].hitpoints == all[0].baseHitpointsLvl) { "he came back at ${all[0].hitpoints} of ${all[0].baseHitpointsLvl}" }
    }

    private fun dukes(deps: Deps): List<Npc> = deps.npcs.filter { it.type.internalName == MAIN }.toList()

    private fun inArena(at: CoordGrid): Boolean = at.x in 3029..3049 && at.z in 6433..6458 && at.level == 0

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val MAIN = "duke_sucellus_awake"
        const val GATE = "dt2_ghorrock_gate_boss"
        /** His spawn (spec arena.spawn) and the one open tile beside him (DukeSucellusFightTest). */
        val SPAWN = CoordGrid(3036, 6452)
        val BESIDE = CoordGrid(3039, 6451)
        /** His gates (real map) and their lands (spec entry.land, exit.land = safe_logout). */
        val GATES = CoordGrid(3039, 6433)
        val ENTRY_LAND = CoordGrid(3039, 6435)
        val EXIT_LAND = CoordGrid(3039, 6431)
        const val HELD_HP = 250
        const val OP_TICKS = 10
        const val FIGHT_TICKS = 40
        /** From beside him to the gates: about 18 tiles, run off. */
        const val WALK_OUT_TICKS = 30
        const val DEATH_TICKS = 20

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossMovesScript::class,
                BossArenaScript::class,
            )
    }
}
