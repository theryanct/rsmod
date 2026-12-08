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
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.gwd.GraardorFight
import org.rsmod.content.bosses.gwd.GraardorScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * General Graardor's hook with the real combat scripts (Wiki General Graardor/Strategies): the slam
 * hits players in his chamber with ranged damage and Protect from Missiles blocks it, and his
 * bodyguards go for the player who hit him.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GraardorFightTest {
    class Deps @Inject constructor(val npcs: NpcList)

    @Test
    fun GameTestState.`his slam hits the player in his chamber`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp()
            GraardorFight.forceSlam = true
            player.opNpc2(boss)
            advanceUntil({ player.hitpoints < 99 }, timeoutTicks = HIT_TICKS) { "no slam damage: ${state(boss)}" }
            check(GraardorFight.slams >= 1) { "damage without a slam: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`Protect from Missiles blocks the slam`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            val boss = setUp()
            GraardorFight.forceSlam = true
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 0)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            player.opNpc2(boss)
            advanceUntil({ GraardorFight.slams >= 3 }, timeoutTicks = HIT_TICKS) { "fewer than 3 slams: ${state(boss)}" }
            advance(ticks = 2)
            check(player.hitpoints == 99) { "a slam went through Protect from Missiles: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`his bodyguards go for the player who hit him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp()
            GraardorFight.forceSlam = false
            val type = npcTypes.values.first { it.internalName == "godwars_sergeant_goblin1" }
            val guard = spawnNpc(STRONGSTACK, type)
            guard.infoProtocol = ObservedNpcInfo
            player.opNpc2(boss)
            advanceUntil({ (guard.interaction as? InteractionPlayer)?.target === player }, timeoutTicks = HIT_TICKS) {
                "Strongstack never went for the attacker: guard ${guard.coords} ${guard.interaction}; ${state(boss)}"
            }
        }

    private fun GameTestScope.setUp(): Npc {
        GraardorFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(SPAWN.translate(-1, 1))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        // Defence 1: his slam lands. Protect from Melee: only the slam does damage.
        player.setBaseLevel(stats.defence, 1)
        player.setCurrentLevel(stats.defence, 1)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "godwars_bandos_avatar" }
        val boss = spawnNpc(SPAWN, type)
        boss.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}, boss hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction}, slams=${GraardorFight.slams}"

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
        /** Wiki spawns in his chamber (GWD level 2). */
        val SPAWN = CoordGrid(2872, 5358, 2)
        val STRONGSTACK = CoordGrid(2866, 5358, 2)
        const val HIT_TICKS = 60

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
                GraardorScript::class,
            )
    }
}
