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
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hydra.AlchemicalHydraScript
import org.rsmod.content.bosses.hydra.HydraDropsScript
import org.rsmod.content.bosses.hydra.HydraSpecials
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Alchemical Hydra (specs/alchemical_hydra.toml, hydra/) with the real combat scripts and the boss engine, on an
 * empty test map at his chamber's coordinates (Wiki "Alchemical Hydra", "Alchemical Hydra/Strategies"):
 * - shielded (75% less) until the vent that beats his form sprays him; another vent empowers him instead;
 * - at 75% a head falls: the transition, then the electric form, shielded again;
 * - a solo kill through all four forms (only the enraged one dies), counted in the collection log;
 * - poison: pools on and around the player that hurt while stood on; lightning: currents that bind, gone on a phase
 *   change; fire: the bind, the walls and the tracking fire, then his attacks again;
 * - the ring pieces come eye, fang, heart, and the count is saved over a logout.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AlchemicalHydraFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val modifier: NpcHitModifier)

    @Test
    fun GameTestState.`shielded until the right vent sprays him and a wrong vent empowers him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // His 6x6 over the red vent (1371,10263): the one that beats his serpentine form.
            val hydra = setUp(CoordGrid(1369, 10261, 0))
            val fight = script().startFight(hydra)
            check(fight.shielded) { "not shielded at the start" }
            check(hitFor(deps, hydra, 40) == AlchemicalHydraScript.shieldedDamage(40)) { "shielded hit wasn't cut" }
            script().judgeVentsNow(hydra)
            check(!fight.shielded && !fight.empowered) { "the red vent left him shielded=${fight.shielded} empowered=${fight.empowered}" }
            check(hitFor(deps, hydra, 40) == 40) { "an unshielded hit was cut" }
        }

    @Test
    fun GameTestState.`a wrong vent empowers him and leaves his shield`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            // Over the green vent (1371,10272), the electric form's.
            val hydra = setUp(CoordGrid(1369, 10270, 0))
            val fight = script().startFight(hydra)
            script().judgeVentsNow(hydra)
            check(fight.shielded && fight.empowered) { "green vent: shielded=${fight.shielded} empowered=${fight.empowered}" }
            fight.attacks = 1
            check(AlchemicalHydraScript.next(fight).endsWith("_empowered")) { "next attack ${AlchemicalHydraScript.next(fight)}" }
        }

    @Test
    fun GameTestState.`at 75 percent a head falls and the electric form is shielded again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val fight = checkNotNull(script().fightOf(hydra))
            fight.shielded = false
            hydra.hitpoints = hydra.baseHitpointsLvl * 70 / 100
            advanceUntil({ fight.phase == 1 && !fight.changing }, timeoutTicks = CHANGE_WAIT) {
                holdPlayer()
                "no electric form: ${state(hydra)}"
            }
            check(hydra.visType.internalName == "hydraboss_4") { "form ${hydra.visType.internalName}" }
            check(fight.shielded) { "the electric form isn't shielded" }
        }

    @Test
    fun GameTestState.`a solo kill goes through all four forms`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val forms = linkedSetOf<String>()
            var ticks = 0
            while (player.collectionLog.kills["alchemical hydra"] != 1 && ticks < KILL_TICKS) {
                script().fightOf(hydra)?.shielded = false
                forms += hydra.visType.internalName
                if (ticks % 2 == 0 && hydra.hitpoints > 0) hydra.queueHit(player, 1, HitType.Melee, BLOW, deps.modifier)
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(player.collectionLog.kills["alchemical hydra"] == 1) { "no kill in $KILL_TICKS ticks; forms $forms; ${state(hydra)}" }
            for (form in listOf("hydraboss", "hydraboss_4", "hydraboss_3", "hydraboss_2")) {
                check(form in forms) { "never saw $form: $forms" }
            }
        }

    @Test
    fun GameTestState.`poison lands on and around the player and its pool hurts`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val hydra = setUp(SPAWN)
            script().startFight(hydra)
            val spot = CoordGrid(1360, 10258, 0)
            player.placeAt(spot)
            script().specials().run(hydra, player, HydraSpecials.POISON, 0)
            advanceUntil({ spot in script().specials().pools(hydra) }, timeoutTicks = HydraSpecials.POISON_LAND_DELAY + 2) {
                "no pool on the player's tile: ${script().specials().pools(hydra)}"
            }
            check(script().specials().pools(hydra).size in 2..HydraSpecials.BLOBS) { "pools ${script().specials().pools(hydra)}" }
            holdPlayer()
            val before = player.hitpoints
            advance(ticks = 3)
            check(player.hitpoints < before) { "standing on a pool hurt nothing" }
        }

    @Test
    fun GameTestState.`lightning currents bind the player and a phase change ends them`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val hydra = setUp(CoordGrid(1358, 10253, 0))
            script().startFight(hydra)
            player.placeAt(HydraSpecials.LIGHTNING_CENTRE)
            script().specials().run(hydra, player, HydraSpecials.LIGHTNING, 1)
            advanceUntil({ script().specials().currents(hydra) > 0 }, timeoutTicks = HydraSpecials.LIGHTNING_SPREAD_AFTER + 2) { "no currents" }
            var bound = false
            repeat(HydraSpecials.CURRENT_LIFETIME) {
                holdPlayer()
                player.placeAt(HydraSpecials.LIGHTNING_CENTRE)
                advance(ticks = 1)
                bound = bound || player.isFrozen()
            }
            check(bound) { "a current never bound the player" }
            script().specials().run(hydra, player, HydraSpecials.LIGHTNING, 1)
            advanceUntil({ script().specials().currents(hydra) > 0 }, timeoutTicks = HydraSpecials.LIGHTNING_SPREAD_AFTER + 2) { "no currents again" }
            script().specials().phaseChanged(hydra)
            check(script().specials().currents(hydra) == 0) { "currents outlived the phase change" }
        }

    @Test
    fun GameTestState.`the fire special binds, lights its fires and gives his attacks back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val hydra = setUp(HydraSpecials.CENTRE)
            script().startFight(hydra)
            player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
            script().specials().run(hydra, player, HydraSpecials.FIRE, 2)
            var bound = false
            var lit = false
            advanceUntil({ !script().specials().firing(hydra) }, timeoutTicks = FIRE_WAIT) {
                holdPlayer()
                bound = bound || player.isFrozen()
                lit = lit || script().specials().flames(hydra).isNotEmpty()
                "the special never ended: ${state(hydra)}"
            }
            check(bound) { "the player was never bound" }
            check(lit || script().specials().flames(hydra).isNotEmpty()) { "no fires" }
            check(hydra.actionDelay <= hydra.currentMapClock + 1) { "his attacks still held: ${hydra.actionDelay} at ${hydra.currentMapClock}" }
        }

    @Test
    fun GameTestState.`the ring pieces come eye fang heart and the count is saved over a logout`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val order = (1..4).map { HydraDropsScript.nextPiece(player).internalName }
            check(order == listOf("hydra_eye", "hydra_fang", "hydra_heart", "hydra_eye")) { "pieces $order" }
            val back = relog()
            check(HydraDropsScript.nextPiece(back).internalName == "hydra_fang") { "the count didn't survive the logout" }
        }

    /* Helpers */

    private fun GameTestScope.script(): AlchemicalHydraScript = checkNotNull(AlchemicalHydraScript.live) { "Hydra script not booted" }

    /** A player hit of [damage] (melee), landed: what he took; his hitpoints put back. */
    private fun GameTestScope.hitFor(deps: Deps, hydra: Npc, damage: Int): Int {
        val before = hydra.hitpoints
        hydra.queueHit(player, 1, HitType.Melee, damage, deps.modifier)
        advance(ticks = HIT_TICKS)
        val took = before - hydra.hitpoints
        hydra.hitpoints = hydra.baseHitpointsLvl
        return took
    }

    private fun GameTestScope.fightBack(deps: Deps, hydra: Npc) {
        player.placeAt(hydra.coords.translate(-4, 2))
        hydra.opPlayer2(player, deps.ai)
        player.opNpc2(hydra)
    }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.setUp(at: CoordGrid): Npc {
        for (dx in -16..24 step 8) for (dz in -16..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(CoordGrid(1358, 10258, 0))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val hydra = spawnNpc(at, npcTypes.values.first { it.internalName == AlchemicalHydraScript.MAIN })
        hydra.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        return hydra
    }

    private fun GameTestScope.state(hydra: Npc): String {
        val fight = script().fightOf(hydra)
        val him = "hydra ${hydra.visType.internalName} hp=${hydra.hitpoints} at ${hydra.coords}"
        val it = "phase=${fight?.phase} shielded=${fight?.shielded} changing=${fight?.changing} attacks=${fight?.attacks}"
        return "player hp=${player.hitpoints} at ${player.coords}; $him $it fired=${BossSpecEngine.fired.takeLast(5)}"
    }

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
        val SPAWN = CoordGrid(1364, 10265, 0)
        const val PLAYER_HP = 99
        const val HIT_TICKS = 2
        const val START_WAIT = 20
        /** The longest transition (2) and his first attack after (6), with room. */
        const val CHANGE_WAIT = 30
        /** The walk (up to 15), the bind and three breaths (9) and the 7 after. */
        const val FIRE_WAIT = 40
        /** 1100 hitpoints at 100 a blow every 2 ticks, four changes and his death between. */
        const val BLOW = 100
        const val KILL_TICKS = 200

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
                AlchemicalHydraScript::class,
                HydraDropsScript::class,
            )
    }
}
