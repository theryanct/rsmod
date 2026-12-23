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
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.cerberus.CerberusScript
import org.rsmod.content.bosses.cerberus.CerberusVarBits
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Cerberus (specs/cerberus.toml, cerberus/Cerberus.kt) with the real combat scripts and the boss engine, in her west
 * room's coordinates on an empty test map: her triple attack opens the fight; below 400 her three souls come out and
 * attack once each (Protect from Magic turns the magic one into a 30-point drain); below 200 her lava burns 15 on its
 * tile (less with an antifire potion); Slayer 91 to wound her; her kill counts.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CerberusFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcs: NpcList)

    @Test
    fun GameTestState.`her first attack is the triple attack`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            BossSpecEngine.fired.clear()
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ BossSpecEngine.fired.isNotEmpty() }, timeoutTicks = 20) {
                holdPlayer()
                "she never attacked with a special; ${state(boss)}"
            }
            check(BossSpecEngine.fired.first() == "cerberus:triple") { "her first special: ${BossSpecEngine.fired}" }
        }

    @Test
    fun GameTestState.`below 400 three souls attack once each and Protect from Magic turns one into a drain`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = SOULS_HP
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "souls"
            try {
                boss.opPlayer2(player, deps.ai)
                var prayerBefore = 0
                var ticks = 0
                while (souls(deps).size < 3 && ticks++ < SOUL_WAIT) {
                    holdPlayer()
                    prayerBefore = player.prayerLvl
                    advance(ticks = 1)
                }
                check(souls(deps).size == 3) { "souls out: ${souls(deps).size}; ${state(boss)}" }
                BossSpecEngine.forceSpecial = null
                ticks = 0
                while (souls(deps).isNotEmpty() && ticks++ < SOUL_WAIT) {
                    holdPlayer()
                    advance(ticks = 1)
                }
                check(souls(deps).isEmpty()) { "souls still out after $SOUL_WAIT ticks: ${souls(deps).size}" }
                val drained = prayerBefore - player.prayerLvl
                // The magic soul's 30, and the prayer's own drain over these ticks (a few points).
                check(drained in 30 until 40) { "prayer drained $drained, not one blocked soul's 30" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
        }

    @Test
    fun GameTestState.`below 200 her lava burns 15 on its tile, less with an antifire potion`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            check(lavaLosses(deps, boss, antifire = false).contains(CerberusScript.LAVA_DAMAGE)) { "no 15 from her lava" }
        }

    @Test
    fun GameTestState.`an antifire potion halves her lava`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val losses = lavaLosses(deps, boss, antifire = true)
            val reduced = CerberusScript.LAVA_DAMAGE * CerberusScript.LAVA_ANTIFIRE_PERCENT / 100
            check(reduced in losses) { "no $reduced from her lava with an antifire potion: $losses" }
            // The spawn's own hit is never reduced (#1452).
            check(CerberusScript.LAVA_SPAWN_DAMAGE in losses) { "no unreduced ${CerberusScript.LAVA_SPAWN_DAMAGE} as the pool spawned: $losses" }
        }

    @Test
    fun GameTestState.`Slayer 91 wounds her and 90 doesn't`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp()
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.placeAt(boss.coords.translate(-1, 0))
            player.opNpc2(boss)
            // Her npc types carry slayer_req 91 (cache enricher npcs.toml: attacking, sitting, resetting). The
            // check runs when the player's first swing is due, not on the click: wait for it.
            // advance() clears the captured messages before each tick: gather them tick by tick.
            val full = boss.baseHitpointsLvl
            var told = false
            repeat(SLAYER_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                // assertMessageSent reads only this tick's capture (no rsprot type needed here).
                if (!told) told = runCatching { assertMessageSent(SLAYER_MESSAGE) }.isSuccess
            }
            check(boss.hitpoints == full) { "Slayer 90 wounded her; ${state(boss)}" }
            check(told) { "no Slayer message at 90 in $SLAYER_TICKS ticks; ${state(boss)}" }
            // At 91 the same attack wounds her.
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
            player.opNpc2(boss)
            var ticks = 0
            while (boss.hitpoints == full && ticks < KILL_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(boss.hitpoints < full) { "Slayer 91 never wounded her in $KILL_TICKS ticks; ${state(boss)}" }
        }

    /**
     * The winch lands a player at her room's south end (1240,1227: the spec's entry land), 23 tiles from her spawn. Her
     * leash (max range 7 + reach 10 from her spawn, the cache's default 7) was 17: there she dropped the player and never
     * attacked. Every tile of her room (x 1226-1253, z 1225-1257) is in her leash now.
     */
    @Test
    fun GameTestState.`she attacks a player on her room's entry tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.placeAt(ENTRY)
            boss.opPlayer2(player, deps.ai)
            var hurt = false
            var ticks = 0
            while (!hurt && ticks < FAR_WAIT) {
                advance(ticks = 1)
                hurt = player.hitpoints < PLAYER_HP
                holdPlayer()
                if (player.coords != ENTRY) player.placeAt(ENTRY)
                ticks++
            }
            check(hurt) { "no hit on the entry tile in $FAR_WAIT ticks; ${state(boss)}" }
            val type = npcTypes.values.first { it.internalName == CerberusScript.MAIN }
            val leash = type.maxRange + type.attackRange
            for (corner in ROOM_CORNERS) {
                check(SPAWN.chebyshevDistance(corner) <= leash) { "$corner is ${SPAWN.chebyshevDistance(corner)} from her spawn, her leash $leash" }
            }
        }

    @Test
    fun GameTestState.`killing her counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { _ ->
            val boss = setUp()
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.placeAt(boss.coords.translate(-1, 0))
            player.opNpc2(boss)
            var ticks = 0
            while (player.collectionLog.kills["cerberus"] != 1 && ticks < KILL_TICKS) {
                if (boss.hitpoints > 1) boss.hitpoints = 1
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(player.collectionLog.kills["cerberus"] == 1) { "kill count not +1: ${player.collectionLog.kills}; ${state(boss)}" }
        }

    /** Each tick's hitpoints lost while she spits lava on the player (held still on his tile, kept at full). */
    private fun GameTestScope.lavaLosses(deps: Deps, boss: Npc, antifire: Boolean): List<Int> {
        boss.hitpoints = LAVA_HP
        if (antifire) VarPlayerIntMapSetter.set(player, CerberusVarBits.antifire, ANTIFIRE_TIME)
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = "lava"
        BossSpecEngine.fired.clear()
        val losses = ArrayList<Int>()
        try {
            boss.opPlayer2(player, deps.ai)
            val spot = player.coords
            advanceUntil({ "cerberus:lava" in BossSpecEngine.fired }, timeoutTicks = 30) {
                "she never spat lava; ${state(boss)}"
            }
            BossSpecEngine.forceSpecial = null
            repeat(LAVA_WATCH) {
                player.placeAt(spot)
                holdPlayer()
                advance(ticks = 1)
                losses += PLAYER_HP - player.hitpoints
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
        return losses
    }

    private fun souls(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName?.startsWith("cerberus_spectre_") == true && it.hitpoints > 0 }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -32..32 step 8) for (dz in -32..32 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == CerberusScript.MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if her room's entry spawned her (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} at ${player.coords}; cerberus hp=${boss.hitpoints} " +
            "at ${boss.coords} interaction=${boss.interaction} fired=${BossSpecEngine.fired}"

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

    /**
     * Each winch's Peek and the Key Master's Listen (Wiki: it "conveys the same information") say who is in her room
     * (op coverage: a cache option with no handler fails boot).
     */
    @Test
    fun GameTestState.`a winch's peek and the key master's listen count the players in her room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(WINCH.translate(dx, dz))
            val empty = BossArenas.peekMessage(0)
            val winch = findLocTypes { it.internalName == "hellhound_winch" }.first()
            check(winch.op.indexOfFirst { it.equals("Peek", ignoreCase = true) } == 1) { "the winch's Peek moved: ${winch.op.toList()}" }
            // As the real map has it (a 2x2 centrepiece, angle east); the player stands east of its footprint.
            val loc = placeMapLoc(WINCH, winch, LocShape.CentrepieceStraight, LocAngle.East)
            player.placeAt(WINCH.translate(2, 0))
            advance(ticks = PEEK_WARMUP)
            player.opLoc2(loc)
            assertTrue(saysWithin(empty, PEEK_TICKS)) { "the winch's Peek didn't say '$empty': at ${player.coords}; ${waited.joinToString(" | ")}" }
            val type = npcTypes.values.first { it.internalName == "keeper_of_keys" }
            check(type.op.indexOfFirst { it.equals("Listen", ignoreCase = true) } == 2) { "the Key Master's Listen moved: ${type.op.toList()}" }
            val keeper = spawnNpc(player.coords.translate(0, 1), type)
            player.opNpc3(keeper)
            assertTrue(saysWithin(empty, PEEK_TICKS)) { "the Key Master's Listen didn't say '$empty': at ${player.coords}; ${waited.joinToString(" | ")}" }
        }

    /** Each tick's messages, route and interaction while waiting for a line (for the failure message). */
    private val waited = ArrayList<String>()

    /** True if [message] is sent within [ticks] (advance() clears the captured messages each tick). */
    private fun GameTestScope.saysWithin(message: String, ticks: Int): Boolean {
        waited.clear()
        repeat(ticks) { t ->
            advance(ticks = 1)
            val sent = runCatching { assertMessageSent(message) }
            if (sent.isSuccess) return true
            waited += "t$t: ${sent.exceptionOrNull()?.message?.substringAfter("(messages=")} route=${player.routeDestination.toList()} " +
                "interaction=${player.interaction}"
        }
        return false
    }

    private companion object {
        /** Her spawn (Wiki pin) and a player tile in her room, in her reach for magic and ranged. */
        val SPAWN = CoordGrid(1238, 1250)
        val SPOT = CoordGrid(1240, 1242)
        /** The winch's landing in her room (spec entry land). */
        val ENTRY = CoordGrid(1240, 1227)
        /** Her room (spec arena area) corners. */
        val ROOM_CORNERS = listOf(CoordGrid(1226, 1225), CoordGrid(1253, 1225), CoordGrid(1226, 1257), CoordGrid(1253, 1257))
        /** Her walk in from her spawn and her first attack, with room. */
        const val FAR_WAIT = 40
        const val PLAYER_HP = 99
        const val SLAYER_LEVEL = 91
        const val SLAYER_TICKS = 20
        const val SLAYER_MESSAGE = "You need a higher Slayer level to know how to wound this monster."
        const val SOULS_HP = 390
        const val LAVA_HP = 190
        const val SOUL_WAIT = 30
        const val LAVA_WATCH = 14
        const val KILL_TICKS = 60
        const val ANTIFIRE_TIME = 20
        /** The hub's west Iron Winch (real map); Peek is its op2. */
        val WINCH = CoordGrid(1291, 1254)
        const val PEEK_WARMUP = 10
        const val PEEK_TICKS = 8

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
                CerberusScript::class,
            )
    }
}
