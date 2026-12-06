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
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Generated from every spec in content/bosses/specs: the player fights the boss with the real attack
 * op and combat scripts, and each of the spec's on-hit specials fires (chance forced through the
 * engine's test seam, the boss's HP put inside the special's window). Per-boss fight tests
 * (GiantMoleFightTest) cover damage, protect prayer and loot.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossSpecFightTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`every spec's specials fire in a real fight`() {
        for (spec in BossSpecLoader.loadAll()) {
            for (special in spec.specials.filter { "on_hit_chance" in it.trigger || "after_attacks" in it.trigger }) {
                runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                    BossSpecEngine.fired.clear()
                    BossSpecEngine.alwaysTrigger = true
                    BossSpecEngine.forceSpecial = special.name
                    try {
                        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                        // Where burrow/teleport specials move the boss: walkable, allocated zones.
                        for (s in (special.params["spots"] as? List<*>).orEmpty()) {
                            val c = (s as List<*>).map { (it as Number).toInt() }
                            allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
                        }
                        player.placeAt(SPOT)
                        player.setBossAutoPrayer(false)
                        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
                            player.setBaseLevel(stat, 99)
                            player.setCurrentLevel(stat, 99)
                        }
                        advance(ticks = 10)
                        val type = npcTypes.values.first { it.internalName == spec.npc.main }
                        val boss = spawnNpc(player.coords.translate(-type.size, 0), type)
                        boss.infoProtocol = ObservedNpcInfo
                        // As if the arena spawned it (on_entry bosses only fight as bosses then).
                        BossArenas.adopt(boss)
                        val window = special.trigger["hp_between"] as? List<*>
                        if (window != null) {
                            val hi = (window[1] as Number).toInt()
                            boss.hitpoints = boss.baseHitpointsLvl * (hi - 1) / 100
                        }
                        player.opNpc2(boss)
                        val tag = "${spec.key}:${special.name}"
                        advanceUntil({ tag in BossSpecEngine.fired }, timeoutTicks = 40) {
                            "special $tag never fired; boss hp=${boss.hitpoints}/${boss.baseHitpointsLvl} " +
                                "at ${boss.coords}, fired=${BossSpecEngine.fired}"
                        }
                        // Damaging specials (charge, slam) must hit the player standing in them.
                        val damage = special.params["damage"] as? List<*>
                        if (damage != null) {
                            val min = (damage[0] as Number).toInt()
                            val before = PLAYER_HP
                            advanceUntil({ before - player.hitpoints >= min }, timeoutTicks = 20) {
                                "special $tag never hit the player for $min+ (hp ${player.hitpoints}); boss at ${boss.coords}"
                            }
                        }
                    } finally {
                        BossSpecEngine.alwaysTrigger = false
                        BossSpecEngine.forceSpecial = null
                    }
                }
            }
        }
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
