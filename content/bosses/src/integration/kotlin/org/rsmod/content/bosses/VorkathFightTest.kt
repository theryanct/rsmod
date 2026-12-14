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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vorkath (specs/vorkath.toml, hook vorkath): he sleeps until a player who has finished Dragon Slayer
 * II pokes him, wakes as the full-health awake form, and sleeps again (full health) when he dies.
 * The zombified-spawn and acid phases are not covered here.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VorkathFightTest {
    class Deps @Inject constructor(val varbits: VarBitTypeList)

    @Test
    fun GameTestState.`a player who has not finished Dragon Slayer II cannot wake him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp()
            poke(boss)
            advance(ticks = 6)
            assertTrue(boss.visType.internalName == SLEEPING) { "woke without DS2: ${boss.visType.internalName}" }
        }

    @Test
    fun GameTestState.`poking him after Dragon Slayer II wakes him at full health`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            finishDs2(deps)
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`his death puts him back to sleep at full health`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            finishDs2(deps)
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
            advanceUntil({ boss.visType.internalName == SLEEPING }, timeoutTicks = 40) { "he never slept again; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    private fun GameTestScope.finishDs2(deps: Deps) {
        val quest = deps.varbits.values.first { it.internalName == "ds2" }
        VarPlayerIntMapSetter.set(player, quest, DS2_COMPLETE)
    }

    /** The sleeping Vorkath's one op, whichever slot the cache puts it in. */
    private fun GameTestScope.poke(boss: Npc) {
        when (boss.type.op.indexOfFirst { !it.isNullOrBlank() } + 1) {
            1 -> player.opNpc1(boss)
            2 -> player.opNpc2(boss)
            3 -> player.opNpc3(boss)
            4 -> player.opNpc4(boss)
            5 -> player.opNpc5(boss)
            else -> error("vorkath_sleeping has no op")
        }
    }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == SLEEPING }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss ${boss.visType.internalName} hp=${boss.hitpoints} at ${boss.coords}"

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
        const val SLEEPING = "vorkath_sleeping"
        const val AWAKE = "vorkath"
        const val DS2_COMPLETE = 215
        const val PLAYER_HP = 99
        const val GAP = 3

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
                VorkathScript::class,
            )
    }
}
