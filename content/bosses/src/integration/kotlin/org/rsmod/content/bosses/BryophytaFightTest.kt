package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.NpcAttackChoosers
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
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.bryophyta.BryophytaScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Bryophyta with the real combat scripts (Normal = exact Wiki stats). She never moves and casts from
 * range (Protect from Magic blocks it fully); hurt below 75% she summons growthlings, which shield
 * her; a kill drops her Wiki table (big bones always) and counts the KC.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BryophytaFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val ai: AiPlayerInteractions, val npcs: NpcList)

    @Test
    fun GameTestState.`from range she casts, never moves, and Protect from Magic blocks it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val bryo = setUp(gap = 5)
            val home = bryo.coords
            bryo.opPlayer2(player, deps.ai)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) { "Bryophyta never hit from range; ${state(bryo)}" }
            assertTrue(!NpcAttackChoosers.meleeReach(bryo, player)) { "she reached melee; ${state(bryo)}" }
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            advance(ticks = 2)
            val hp = player.hitpoints
            advance(ticks = FIGHT_TICKS)
            assertTrue(player.hitpoints == hp) { "magic got through Protect from Magic ($hp -> ${player.hitpoints}); ${state(bryo)}" }
            assertTrue(bryo.coords == home) { "she moved from $home; ${state(bryo)}" }
        }

    @Test
    fun GameTestState.`below three quarters she summons growthlings that shield her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val bryo = setUp(gap = 0)
            for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            bryo.hitpoints = bryo.baseHitpointsLvl * 70 / 100
            player.opNpc2(bryo)
            val growthlings = { deps.npcs.filter { it.type.internalName == "gb_growthling" && it.hitpoints > 0 } }
            advanceUntil({ growthlings().isNotEmpty() }, timeoutTicks = SUMMON_TICKS) { "no growthlings; ${state(bryo)}" }
            assertTrue(growthlings().size == 3) { "expected 3 growthlings: ${growthlings().size}" }
            val hp = bryo.hitpoints
            advance(ticks = 12)
            if (growthlings().isNotEmpty()) assertTrue(bryo.hitpoints >= hp) { "she took damage behind her growthlings ($hp -> ${bryo.hitpoints})" }
        }

    @Test
    fun GameTestState.`killing her drops her Wiki table and counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val bryo = setUp(gap = 0)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            bryo.hitpoints = 1
            val spot = bryo.coords
            player.opNpc2(bryo)
            advanceUntil({ "giant_bones" in droppedAt(deps, spot) }, timeoutTicks = KILL_TICKS) {
                "no Bryophyta loot at $spot: ${droppedAt(deps, spot)}; ${state(bryo)}"
            }
            assertTrue(player.collectionLog.kills["bryophyta"] == 1) { "Bryophyta kill count not +1: ${player.collectionLog.kills}" }
        }

    private fun GameTestScope.setUp(gap: Int): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "gb_mossgiant" }
        val bryo = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        bryo.infoProtocol = ObservedNpcInfo
        // As if her lair's entry spawned her (spawn_mode on_entry).
        BossArenas.adopt(bryo)
        return bryo
    }

    private fun GameTestScope.droppedAt(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -1..3) for (dz in -1..3) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) {
                objTypes[obj].internalName?.removePrefix("cert_")?.let(names::add)
            }
        }
        return names
    }

    private fun GameTestScope.state(bryo: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} magic=${player.vars[varbits.protect_from_magic]} " +
            "bryophyta hp=${bryo.hitpoints} at ${bryo.coords} interaction=${bryo.interaction}"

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
        const val KILL_TICKS = 60
        const val SUMMON_TICKS = 150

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
                BryophytaScript::class,
            )
    }
}
