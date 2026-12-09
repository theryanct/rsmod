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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Dagannoth Kings with the real combat scripts (Normal = exact Wiki stats): each attacks with
 * its own style only, so its protection prayer blocks every hit (Rex melee, Prime magic, Supreme
 * ranged), and without it the king lands hits.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DagannothKingsFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`Protect from Melee blocks Rex and he hits without it`() = king("dagcave_melee_boss", gap = 0) { varbits.protect_from_melee }

    @Test
    fun GameTestState.`Protect from Magic blocks Prime and he hits without it`() = king("dagcave_magic_boss", gap = 4) { varbits.protect_from_magic }

    @Test
    fun GameTestState.`Protect from Missiles blocks Supreme and he hits without it`() =
        king("dagcave_ranged_boss", gap = 4) { varbits.protect_from_missiles }

    private fun GameTestState.king(name: String, gap: Int, prayer: () -> VarBitType) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val king = setUp(name, gap)
            VarPlayerIntMapSetter.set(player, prayer(), 1)
            king.opPlayer2(player, deps.ai)
            advance(ticks = FIGHT_TICKS)
            assertTrue(player.hitpoints == PLAYER_HP) { "$name hit through his prayer; ${state(king)}" }
            VarPlayerIntMapSetter.set(player, prayer(), 0)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS * 3) { "$name never hit; ${state(king)}" }
        }

    private fun GameTestScope.setUp(name: String, gap: Int): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == name }
        val king = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        king.infoProtocol = ObservedNpcInfo
        // As if the tomb's entry spawned her (spawn_mode on_entry).
        BossArenas.adopt(king)
        return king
    }

    private fun GameTestScope.state(king: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} king hp=${king.hitpoints} at ${king.coords} " +
            "interaction=${king.interaction}"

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
        const val FIGHT_TICKS = 40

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
            )
    }
}
