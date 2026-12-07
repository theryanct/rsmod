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
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Giant Mole burrow (Ryan 12-06): below half health she re-dug almost at once, over and over, and
 * no dig animation showed (the surface seq replaced it on the same tick). Now: the dig seq plays
 * where she stands, she stays there for it, then moves and surfaces; no re-dig for 10 ticks after.
 * Every landed hit rolls (alwaysTrigger), so without the cooldown she would dig on every hit.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantMoleBurrowTest {
    class Deps @Inject constructor(val seqTypes: org.rsmod.game.type.seq.SeqTypeList)

    @Test
    fun GameTestState.`at 20 percent she digs with her dig seq first and not again within the cooldown`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            BossSpecEngine.fired.clear()
            BossSpecEngine.alwaysTrigger = true
            try {
                val spec = BossSpecLoader.loadAll().first { it.key == "giant_mole" }
                val burrow = spec.specials.first { it.name == "burrow" }
                for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                for (s in burrow.params["spots"] as List<*>) {
                    val c = (s as List<*>).map { (it as Number).toInt() }
                    allocZoneCollision(CoordGrid(c[0], c[1], c.getOrElse(2) { 0 }))
                }
                player.placeAt(SPOT)
                player.setBossAutoPrayer(false)
                advance(ticks = 2)
                val type = npcTypes.values.first { it.internalName == "mole_giant" }
                val mole = spawnNpc(player.coords.translate(-type.size, 0), type)
                mole.infoProtocol = ObservedNpcInfo
                BossArenas.adopt(mole)
                mole.hitpoints = mole.baseHitpointsLvl * 20 / 100
                val down = deps.seqTypes.values.first { it.internalName == "mole_burrow_down" }
                val up = deps.seqTypes.values.first { it.internalName == "mole_burrow_up" }
                val digTicks = ArrayList<Int>()
                val log = ArrayList<String>()
                var sawDownInPlace = false
                var sawUpMoved = false
                var digs = 0
                BossSpecEngine.relocationAnims.clear()
                for (tick in 0 until 80) {
                    player.setCurrentLevel(stats.hitpoints, 99)
                    // She surfaces at one of her real burrow spots, far from SPOT: follow her (as a
                    // player would), or the queued hits never land (CI 47855266545: 1 dig, then
                    // 18 hits queued at her new spot and none resolved).
                    if (player.coords.chebyshevDistance(mole.coords) > type.size + 1) {
                        player.placeAt(mole.coords.translate(-1, 0))
                    }
                    // A 0-damage melee hit from the player every tick: each one rolls her burrow.
                    mole.queueHit(player, 1, HitType.Melee, 0)
                    val before = mole.coords
                    advance(ticks = 1)
                    val fired = BossSpecEngine.fired.count { it == "giant_mole:burrow" }
                    if (fired > digs) { digs = fired; digTicks += tick }
                    // The engine records each dig/surface anim where she stood (her pending sequence is
                    // cleared by the end of the tick: CI 47906580579 read 65535 every tick).
                    val played = BossSpecEngine.relocationAnims.toList()
                    BossSpecEngine.relocationAnims.clear()
                    for (anim in played) {
                        if (anim.seq == down.internalName && anim.at == before) sawDownInPlace = true
                        if (anim.seq == up.internalName && anim.at != before) sawUpMoved = true
                        log += "t$tick ${anim.seq} at=${anim.at} (was $before)"
                    }
                    if (tick < 24) log += "t$tick fired=$fired hp=${mole.hitpoints} at=${mole.coords}"
                }
                assertTrue(digs >= 2) { "she dug $digs times in 80 ticks of hits (expected 2+); $log" }
                val gaps = digTicks.zipWithNext { a, b -> b - a }
                val min = down.tickDuration.coerceAtLeast(1) + COOLDOWN
                assertTrue(gaps.all { it >= min }) { "digs at $digTicks: a gap under $min ticks (dig + cooldown)" }
                assertTrue(sawDownInPlace) { "the dig seq never played where she stood: $log" }
                assertTrue(sawUpMoved) { "the surface seq never played at her new spot: $log" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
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
        const val COOLDOWN = 10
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
