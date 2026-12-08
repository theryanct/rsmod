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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vetion.VetionFight
import org.rsmod.content.bosses.vetion.VetionScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vet'ion and Calvar'ion (specs/vetion.toml, specs/calvarion.toml, hook vetion): at half health a hit summons two hellhounds that make
 * him immune; at 0 hp in his first form he rises as the enraged form at full health instead of dying.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VetionFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcRepo: NpcRepository)

    @Test
    fun GameTestState.`at half health his hellhounds come and make him immune`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = boss.baseHitpointsLvl / 2 - 1
            boss.queueHit(player, 1, HitType.Melee, 0)
            advance(ticks = 2)
            assertTrue(hounds(deps, boss).size == 2) { "hellhounds: ${hounds(deps, boss).size}; ${state(boss)}" }
            val hp = boss.hitpoints
            boss.queueHit(player, 1, HitType.Melee, 20)
            advance(ticks = 2)
            assertTrue(boss.hitpoints == hp) { "hit through his hellhounds ($hp -> ${boss.hitpoints})" }
        }

    @Test
    fun GameTestState.`his first death raises the enraged form at full health`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val rises = VetionFight.rises
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
            advanceUntil({ VetionFight.rises > rises }, timeoutTicks = 20) { "he never rose; ${state(boss)}" }
            assertTrue(deps.npcRepo.findAll(boss.coords).any { it === boss }) { "the first death removed him" }
            assertTrue(boss.visType.internalName == "vetion_2") { "form ${boss.visType.internalName}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`Calvar'ion summons his hellhounds and rises enraged`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp("vetion_single")
            boss.hitpoints = boss.baseHitpointsLvl / 2 - 1
            boss.queueHit(player, 1, HitType.Melee, 0)
            advance(ticks = 2)
            val hounds = hounds(deps, boss)
            assertTrue(hounds.size == 2) { "hellhounds: ${hounds.size}; ${state(boss)}" }
            assertTrue(hounds.all { it.type.internalName?.endsWith("_singles") == true }) {
                "Calvar'ion summoned ${hounds.map { it.type.internalName }}"
            }
            for (h in hounds) h.hitpoints = 0
            advance(ticks = 2)
            val rises = VetionFight.rises
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
            advanceUntil({ VetionFight.rises > rises }, timeoutTicks = 20) { "he never rose; ${state(boss)}" }
            assertTrue(boss.visType.internalName == "vetion_2_single") { "form ${boss.visType.internalName}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    private fun GameTestScope.hounds(deps: Deps, boss: Npc): List<Npc> {
        val out = ArrayList<Npc>()
        for (dx in -8..8) for (dz in -8..8) {
            out += deps.npcRepo.findAll(boss.coords.translate(dx, dz)).filter { it.type.internalName?.startsWith("vetion_hellhound") == true }
        }
        return out
    }

    private fun GameTestScope.setUp(name: String = "vetion"): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == name }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss hp=${boss.hitpoints} at ${boss.coords}"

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
        val SPOT = CoordGrid(6400, 6400)
        const val PLAYER_HP = 99
        const val GAP = 3
        const val FIGHT_TICKS = 40
        const val DODGE = 6
        const val LAND_WAIT = 8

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
                VetionScript::class,
            )
    }
}
