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
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.wildbears.WildBears
import org.rsmod.content.bosses.wildbears.WildBearsScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Callisto with the real combat scripts (Normal = exact Wiki stats), hook WildBearsScript (Wiki
 * "Callisto/Strategies"): his melee lands for at least 35 and Protect from Melee only halves it;
 * the knockback orb without Protect from Magic pushes the player back 3 tiles for 5 and stuns them;
 * below 66% he roars and lays bear traps that snare a player stepping on one.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildBearsFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val collision: CollisionFlagMap)

    @Test
    fun GameTestState.`callisto's melee goes half through protect from melee with a 35 minimum`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = false
            try {
                val bear = setUp()
                VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
                bear.opPlayer2(player, deps.ai)
                var hit = 0
                advanceUntil({
                    val lost = PLAYER_HP - player.hitpoints
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    if (lost > 0) hit = lost
                    hit > 0
                }, timeoutTicks = FIGHT_TICKS) { "Callisto never hit through Protect from Melee; ${state(bear)}" }
                check(hit in 17..27) { "a protected melee hit should be 35..55 halved (17..27), was $hit" }
            } finally {
                WildBears.forceOrb = null
            }
        }

    @Test
    fun GameTestState.`the orb knocks an unprayed player back three tiles and stuns them`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = true
            try {
                val bear = setUp()
                val start = player.coords
                bear.opPlayer2(player, deps.ai)
                advanceUntil({ player.coords != start }, timeoutTicks = FIGHT_TICKS) { "the orb never knocked the player back; ${state(bear)}" }
                check(player.coords == start.translate(KNOCKBACK_TILES, 0)) { "knocked to ${player.coords}, expected 3 east of $start" }
                check(player.isFrozen()) { "the knocked-back player is not stunned" }
            } finally {
                WildBears.forceOrb = null
            }
        }

    @Test
    fun GameTestState.`protect from magic stops the orb`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = true
            try {
                val bear = setUp()
                val start = player.coords
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
                bear.opPlayer2(player, deps.ai)
                repeat(ORB_WATCH_TICKS) {
                    advance(ticks = 1)
                    check(player.coords == start) { "the orb moved a player praying magic; ${state(bear)}" }
                }
            } finally {
                WildBears.forceOrb = null
            }
        }

    @Test
    fun GameTestState.`below 66 percent he roars and a bear trap snares the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = false
            try {
                // The traps fall inside his den (specs/callisto.toml arena): its zones exist here.
                for (x in DEN_SW.x..DEN_NE.x step 8) for (z in DEN_SW.z..DEN_NE.z step 8) allocZoneCollision(CoordGrid(x, z, 0))
                WildBears.lastTraps.clear()
                val bear = setUp()
                bear.hitpoints = bear.baseHitpointsLvl * 65 / 100
                VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
                bear.opPlayer2(player, deps.ai)
                advanceUntil({ WildBears.lastTraps.isNotEmpty() }, timeoutTicks = FIGHT_TICKS) { "Callisto never laid traps; ${state(bear)}" }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                player.teleport(WildBears.lastTraps.first())
                // The snare's hit (1-15) shows it fired; the freeze itself ends at once here because
                // this test's bear stands far from the den (freezes break out of source range).
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = TRAP_TICKS) { "the trap never snared the player at ${player.coords}" }
            } finally {
                WildBears.forceOrb = null
            }
        }

    /** "...a much weaker ranged attack until he can reach his target": in the open he walks in and his first hit is melee. */
    @Test
    fun GameTestState.`in the open callisto walks in to melee instead of shooting`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = false
            try {
                val bear = setUp(gap = GAP)
                bear.opPlayer2(player, deps.ai)
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) { "Callisto never hit; ${state(bear)}" }
                check(NpcAttackChoosers.meleeReach(bear, player)) { "his first hit came from afar; ${state(bear)}" }
            } finally {
                WildBears.forceOrb = null
            }
        }

    /** With his way blocked (a ditch between them, seen over) he can't reach the player, so he shoots. */
    @Test
    fun GameTestState.`with his way blocked callisto shoots from where he stands`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildBears.forceOrb = false
            try {
                val bear = setUp(gap = GAP)
                val ditch = player.coords.x - GAP / 2
                for (dz in -16..16) deps.collision.add(ditch, player.coords.z + dz, 0, CollisionFlag.BLOCK_WALK)
                val from = bear.coords
                bear.opPlayer2(player, deps.ai)
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) { "Callisto never hit; ${state(bear)}" }
                check(!NpcAttackChoosers.meleeReach(bear, player) && bear.coords.x < ditch) { "he hit from beside the player; ${state(bear)}" }
                check(bear.coords.x >= from.x) { "he walked away; ${state(bear)}" }
            } finally {
                WildBears.forceOrb = null
            }
        }

    private fun GameTestScope.setUp(gap: Int = 0): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "callisto" }
        val bear = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        bear.infoProtocol = ObservedNpcInfo
        // As if the den's entry spawned him (spawn_mode on_entry).
        BossArenas.adopt(bear)
        return bear
    }

    private fun GameTestScope.state(bear: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} frozen=${player.isFrozen()} " +
            "callisto hp=${bear.hitpoints} at ${bear.coords} interaction=${bear.interaction}"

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
        /** specs/callisto.toml arena corners. */
        val DEN_SW = CoordGrid(3348, 10312, 0)
        val DEN_NE = CoordGrid(3370, 10339, 0)
        const val PLAYER_HP = 99
        const val FIGHT_TICKS = 60
        /** Tiles between Callisto and the player, inside his reach of 10. */
        const val GAP = 6
        const val ORB_WATCH_TICKS = 15
        const val TRAP_TICKS = 5
        const val KNOCKBACK_TILES = 3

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
                WildBearsScript::class,
            )
    }
}
