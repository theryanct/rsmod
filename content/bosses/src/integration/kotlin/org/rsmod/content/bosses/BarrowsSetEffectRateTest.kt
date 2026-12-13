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
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki, Karil the Tainted: "25% chance per successful hit to lower the player's Agility by 20%".
 * The old spec rolled the 25% on every attack, accuracy misses included (the 12-13 boss-rate
 * audit). Over [ATTACKS] attacks the set effect never fires on a missed attack and fires on about
 * a quarter of the ones that passed accuracy. (Torag, Ahrim and Guthan share the same trigger.)
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsSetEffectRateTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    /** Every attack the brother makes (NvPCombat's NpcAttackHitEvent). */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == "barrows_karil") attacks += this }
        }
    }

    @Test
    fun GameTestState.`Karil's agility drain fires on about 25 percent of accurate hits and never on a miss`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = setUp()
            attacks.clear()
            BossSpecEngine.fired.clear()
            boss.opPlayer2(player, deps.ai)
            var accurate = 0
            var missed = 0
            var firedOnAccurate = 0
            var firedOnMiss = 0
            var tick = 0
            while (accurate + missed < ATTACKS && tick < ATTACKS * 8) {
                if (tick % REENGAGE == 0) player.opNpc2(boss)
                val attacksBefore = attacks.size
                val firedBefore = BossSpecEngine.fired.size
                advance(ticks = 1)
                tick++
                val newAttacks = attacks.subList(attacksBefore, attacks.size)
                val fires =
                    BossSpecEngine.fired.subList(firedBefore, BossSpecEngine.fired.size).count {
                        it.startsWith("barrows_karil:")
                    }
                for (a in newAttacks) if (a.accurate) accurate++ else missed++
                // One attack per tick at most (his speed is 5): the tick's fires belong to that attack.
                if (newAttacks.isNotEmpty()) {
                    if (newAttacks.last().accurate) firedOnAccurate += fires else firedOnMiss += fires
                }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                boss.hitpoints = boss.baseHitpointsLvl
            }
            val summary =
                "accurate=$accurate missed=$missed firedOnAccurate=$firedOnAccurate firedOnMiss=$firedOnMiss ticks=$tick"
            assertTrue(accurate >= MIN_ACCURATE && missed >= MIN_MISSES) { "too few attacks to judge: $summary" }
            assertTrue(firedOnMiss == 0) { "the set effect fired on a missed attack: $summary" }
            val rate = firedOnAccurate * 100.0 / accurate
            assertTrue(rate in 17.0..33.0) { "set effect rate on accurate hits = $rate% (Wiki 25%); $summary" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "barrows_karil" }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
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
        const val PLAYER_HP = 99
        const val GAP = 3
        const val ATTACKS = 1500
        const val REENGAGE = 20
        const val MIN_ACCURATE = 200
        const val MIN_MISSES = 5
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
