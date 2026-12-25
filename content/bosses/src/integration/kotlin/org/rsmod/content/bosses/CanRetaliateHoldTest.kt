package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.npc.canRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Npc.canRetaliate() reads the attack delay by subtraction: `actionDelay + 8` overflowed for a hold of Int.MAX_VALUE,
 * so a player's hit on a held boss read as long past, reset his delay and he swung at once. With the Chaos Fanatic
 * and the real combat scripts: the hold survives real player attacks, and an ordinary boss retaliates as before.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CanRetaliateHoldTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`a hold of Int MAX_VALUE survives a real player attack`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = setUp()
            boss.opPlayer2(player, deps.ai)
            advance(ticks = 2)
            boss.actionDelay = Int.MAX_VALUE
            attacks.clear()
            repeat(WATCH_TICKS) { tick ->
                if (tick % CLICK_TICKS == 0) player.opNpc2(boss)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(boss.hitpoints < boss.baseHitpointsLvl) { "the player's attacks never hit him" }
            check(attacks.isEmpty()) { "he attacked through his hold: ${attacks.size}" }
            check(boss.actionDelay == Int.MAX_VALUE) { "his hold was reset to ${boss.actionDelay}" }
        }

    @Test
    fun GameTestState.`an ordinary boss still retaliates as before`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = setUp()
            // The old sum and the new difference agree on every ordinary delay around now, fighting.
            boss.opPlayer2(player, deps.ai)
            advance(ticks = 2)
            val now = boss.currentMapClock
            for (delay in now - 20..now + 20) {
                boss.actionDelay = delay
                val old = delay + ACTIVE_COMBAT_DELAY < now || boss.canRetaliateByMode()
                check(boss.canRetaliate() == old) { "canRetaliate at delay ${delay - now} from now: ${boss.canRetaliate()}, was $old" }
            }
            // A boss left alone answers the player's attack.
            val idle = setUp(SPOT_IDLE)
            attacks.clear()
            repeat(WATCH_TICKS) { tick ->
                if (tick % CLICK_TICKS == 0) player.opNpc2(idle)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(attacks.any { it.npc === idle }) { "he never retaliated" }
        }

    /** canRetaliate's second half: not already attacking a player. */
    private fun Npc.canRetaliateByMode(): Boolean =
        mode != NpcMode.OpPlayer2 &&
            mode != NpcMode.ApPlayer2 &&
            mode != NpcMode.PlayerEscape

    /** Every attack of a fanatic's (NvPCombat's NpcAttackHitEvent). */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == "chaos_fanatic") attacks += this }
        }
    }

    private fun GameTestScope.setUp(spot: CoordGrid = SPOT): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(spot.translate(dx, dz))
        player.placeAt(spot)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        for (stat in listOf(stats.attack, stats.strength)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "chaos_fanatic" }
        val boss = spawnNpc(player.coords.translate(-type.size, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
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
        val SPOT = CoordGrid(6400, 6400)
        val SPOT_IDLE = CoordGrid(6464, 6400)
        const val PLAYER_HP = 99
        const val WATCH_TICKS = 20
        const val CLICK_TICKS = 4
        /** constants.combat_activecombat_delay. */
        const val ACTIVE_COMBAT_DELAY = 8
        val attacks = mutableListOf<NpcAttackHitEvent>()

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
            )
    }
}
