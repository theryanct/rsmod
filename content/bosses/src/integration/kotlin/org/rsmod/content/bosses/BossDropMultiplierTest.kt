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
import org.rsmod.api.death.NpcDropRolls
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDropMultiplier
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.bryophyta.BryophytaScript
import org.rsmod.content.bosses.giantmole.GiantMoleScript
import org.rsmod.content.bosses.kq.KalphiteQueenScript
import org.rsmod.content.bosses.obor.OborScript
import org.rsmod.content.bosses.sarachnis.SarachnisScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The boss drop multiplier on every released boss (Ryan 12-06): at 5x a kill rolls the boss's Wiki
 * drop table 5 times (NpcDropRolls through BossToolkit's bossOf), so its always-drop lands 5
 * times. KQ: only the airborne (final) death drops, and its consumables roll once per table roll.
 * Bosses with no always-drop (KQ, Sarachnis) assert the roll count and that loot landed.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossDropMultiplierTest {
    class Deps @Inject constructor(val objRepo: ObjRepository)

    private fun GameTestState.killAt5x(npcName: String, always: String?) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setBossAutoPrayer(false)
            player.setBossDropMultiplier(MULT)
            // "Noted combat drops" is on by default and would stack the always-drop as one cert pile.
            player.setFeature(Feature.NotedDrops, false)
            advance(ticks = 2)
            val type = npcTypes.values.first { it.internalName == npcName }
            val boss = spawnNpc(player.coords.translate(-type.size - 1, 0), type)
            boss.infoProtocol = ObservedNpcInfo
            BossArenas.adopt(boss)
            advance(ticks = 1)
            assertTrue(NpcDropRolls.rollsFor(boss, player) == MULT) {
                "$npcName: ${NpcDropRolls.rollsFor(boss, player)} rolls at ${MULT}x (not in bossOf?)"
            }
            killOff(boss)
            val area = (-8..8).flatMap { dx -> (-8..8).map { dz -> SPOT.translate(dx, dz) } }
            val names = area.flatMap { deps.objRepo.findAll(it).toList() }.map { objTypes[it].internalName ?: "?" }
            if (always != null) {
                val n = names.count { it == always }
                assertTrue(n == MULT) { "$npcName at ${MULT}x: $n x $always on the ground, not $MULT ($names)" }
            } else {
                assertTrue(names.size >= MULT) { "$npcName at ${MULT}x: only ${names.size} drops ($names)" }
            }
        }

    /** Big typeless hits until the npc is gone (KQ: through her crawling -> airborne form swap). */
    private fun GameTestScope.killOff(boss: Npc) {
        var ticks = 0
        while (npcRepo.findAll(boss.coords).any { it === boss } && ticks < 60) {
            player.setCurrentLevel(stats.hitpoints, 99)
            if (boss.hitpoints > 0) {
                boss.heroPoints(player, boss.hitpoints)
                boss.queueHit(player, 1, HitType.Typeless, boss.hitpoints)
            }
            advance(ticks = 1)
            ticks++
        }
        advance(ticks = 8)
    }

    @Test fun GameTestState.`giant mole`() = killAt5x("mole_giant", "big_bones")

    @Test fun GameTestState.`brutus`() = killAt5x("cowboss", "bull_bones")

    @Test fun GameTestState.`obor`() = killAt5x("hillgiant_boss", "giant_bones")

    @Test fun GameTestState.`bryophyta`() = killAt5x("gb_mossgiant", "giant_bones")

    @Test fun GameTestState.`king black dragon`() = killAt5x("king_dragon", "dragon_bones")

    @Test fun GameTestState.`kalphite queen (final death only)`() = killAt5x("kalphite_queen", null)

    @Test fun GameTestState.`sarachnis`() = killAt5x("sarachnis", null)

    @Test fun GameTestState.`dagannoth rex`() = killAt5x("dagcave_melee_boss", "dagannoth_king_bones")

    @Test fun GameTestState.`dagannoth prime`() = killAt5x("dagcave_magic_boss", "dagannoth_king_bones")

    @Test fun GameTestState.`dagannoth supreme`() = killAt5x("dagcave_ranged_boss", "dagannoth_king_bones")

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
        const val MULT = 5
        val SPOT = CoordGrid(6400, 6400)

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
                BossArenaScript::class,
                KalphiteQueenScript::class,
                GiantMoleScript::class,
                OborScript::class,
                BryophytaScript::class,
                SarachnisScript::class,
            )
    }
}
