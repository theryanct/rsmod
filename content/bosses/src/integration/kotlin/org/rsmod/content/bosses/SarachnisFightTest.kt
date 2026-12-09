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
import org.rsmod.api.player.feet
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.sarachnis.SarachnisScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Sarachnis with the real combat scripts (Normal = exact Wiki stats). Her fifth attack is the
 * sticky web: the target is bound (6 ticks) unless wearing aranea boots. A kill drops her Wiki
 * table (dragon bones are not guaranteed, so the test checks the KC) and counts the KC.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SarachnisFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`her fifth attack webs the target in place`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val sara = setUp(gap = 0)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            sara.opPlayer2(player, deps.ai)
            advanceUntil({ player.isFrozen() }, timeoutTicks = WEB_TICKS) { "Sarachnis never webbed the player; ${state(sara)}" }
        }

    /**
     * The web cadence counts attacks, not ticks (NvPCombatScript asks the chooser every tick): four
     * swings 4 ticks apart come first, so nothing binds within 12 ticks of her first swing; a
     * per-tick count webbed by tick 5.
     */
    @Test
    fun GameTestState.`the web waits for four real attacks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val sara = setUp(gap = 0)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            sara.opPlayer2(player, deps.ai)
            repeat(EARLY_TICKS) { tick ->
                advance(ticks = 1)
                assertTrue(!player.isFrozen()) { "webbed at tick ${tick + 1}, before four attacks; ${state(sara)}" }
            }
            advanceUntil({ player.isFrozen() }, timeoutTicks = WEB_TICKS) { "Sarachnis never webbed the player; ${state(sara)}" }
        }

    @Test
    fun GameTestState.`aranea boots negate the web`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val sara = setUp(gap = 0)
            player.feet = InvObj(objTypes.values.first { it.internalName == "aranea_boots" }, 1)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            sara.opPlayer2(player, deps.ai)
            var frozen = false
            repeat(WEB_TICKS) {
                advance(ticks = 1)
                if (player.isFrozen()) frozen = true
            }
            assertTrue(!frozen) { "the web bound a player in aranea boots; ${state(sara)}" }
        }

    @Test
    fun GameTestState.`killing her counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { _ ->
            val sara = setUp(gap = 0)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.opNpc2(sara)
            // Her healing strikes outpace an unarmed player: hold her at 1 hp and the player at full
            // each tick, so the first landed hit kills (the kill count is under test, not the fight).
            var ticks = 0
            while (player.collectionLog.kills["sarachnis"] != 1 && ticks < HOLD_TICKS) {
                if (sara.hitpoints > 1) sara.hitpoints = 1
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                ticks++
            }
            check(player.collectionLog.kills["sarachnis"] == 1) {
                "Sarachnis kill count not +1: ${player.collectionLog.kills}; ${state(sara)}"
            }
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
        val type = npcTypes.values.first { it.internalName == "sarachnis" }
        val sara = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        sara.infoProtocol = ObservedNpcInfo
        // As if the tomb's entry spawned her (spawn_mode on_entry).
        BossArenas.adopt(sara)
        return sara
    }

    private fun GameTestScope.state(sara: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} frozen=${player.isFrozen()} " +
            "sarachnis hp=${sara.hitpoints} at ${sara.coords} interaction=${sara.interaction}"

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
        const val HOLD_TICKS = 300
        const val WEB_TICKS = 40
        /** Three attack cycles (speed 4): the fifth attack (the web) cannot land before this. */
        const val EARLY_TICKS = 12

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
                SarachnisScript::class,
            )
    }
}
