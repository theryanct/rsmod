package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.area.checker.AreaChecker
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.mapMultiway
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.kraken.KrakenFight
import org.rsmod.content.bosses.kraken.KrakenScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Kraken's room with the real combat scripts: the big whirlpool ignores a disturbance until all
 * four tentacles are up, a disturbed small whirlpool rises as an Enormous Tentacle, ranged hits the
 * Kraken for a seventh, its magic goes through Protect from Magic, and a kill sends it back under.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KrakenFightTest {
    class Deps @Inject constructor(val npcs: NpcList, val areas: AreaChecker)

    @Test
    fun GameTestState.`the big whirlpool ignores a disturbance until all four tentacles are up`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            val room = setUp()
            val hp = room.big.hitpoints
            room.big.queueHit(player, 1, HitType.Typeless, 20)
            advance(ticks = 3)
            assertTrue(room.big.transmog == null) { "the Kraken rose with no tentacles up: ${state(room)}" }
            assertTrue(room.big.hitpoints == hp) { "the hit landed on the dormant whirlpool ($hp -> ${room.big.hitpoints})" }
        }

    @Test
    fun GameTestState.`a disturbed small whirlpool rises as an Enormous Tentacle`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            val room = setUp()
            val small = room.small.first()
            small.queueHit(player, 1, HitType.Typeless, 1)
            advanceUntil({ small.transmog != null }, timeoutTicks = HIT_TICKS) { "no tentacle rose: ${state(room)}" }
            assertTrue(small.visType.internalName == "slayer_kraken_boss_tentacle") { "rose as ${small.visType.internalName}" }
            assertTrue(small.hitpoints == small.baseHitpointsLvl) { "not at full health: ${small.hitpoints}/${small.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`with four tentacles up the Kraken emerges and ranged hits it for a seventh`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            val room = setUp()
            raiseAll(room)
            assertTrue(room.big.visType.internalName == "slayer_kraken_boss") { "rose as ${room.big.visType.internalName}" }
            val hp = room.big.hitpoints
            room.big.queueHit(player, 1, HitType.Ranged, 70)
            advanceUntil({ room.big.hitpoints < hp }, timeoutTicks = HIT_TICKS) { "the ranged hit never landed: ${state(room)}" }
            assertTrue(room.big.hitpoints == hp - 10) { "70 ranged should land as 10: $hp -> ${room.big.hitpoints}" }
        }

    @Test
    fun GameTestState.`its magic goes through Protect from Magic`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val room = setUp()
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            raiseAll(room)
            // Diag (CI 48187765575: mode=Wander, interaction=null): the big one's mode per tick.
            val modes = mutableListOf<String>()
            advanceUntil({ modes += "${room.big.mode}/${room.big.interaction != null}"; player.hitpoints < 99 }, timeoutTicks = ATTACK_TICKS) {
                "no damage through Protect from Magic: attacks=${KrakenFight.attacks} ${state(room)}; " +
                    "multiway big=${room.big.mapMultiway(deps.areas)} player pvn=${player.isInPvnCombat()} " +
                    "aggressiveNpc=${player.aggressiveNpc} bigUid=${room.big.uid}; modes=${modes.distinct()} first=${modes.take(4)}"
            }
            assertTrue(KrakenFight.attacks > 0) { "damage but no Kraken attack: ${state(room)}" }
        }

    @Test
    fun GameTestState.`a kill sends the Kraken back under while the tentacles fight on`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            val room = setUp()
            raiseAll(room)
            room.big.heroPoints(player, room.big.hitpoints)
            room.big.queueHit(player, 1, HitType.Typeless, room.big.hitpoints)
            advanceUntil({ room.big.transmog == null }, timeoutTicks = KILL_TICKS) { "the Kraken never went under: ${state(room)}" }
            assertTrue(room.small.all { it.transmog != null }) { "the tentacles went under with it: ${state(room)}" }
        }

    private class Room(val big: Npc, val small: List<Npc>)

    private fun GameTestScope.raiseAll(room: Room) {
        for (small in room.small) small.queueHit(player, 1, HitType.Typeless, 1)
        advanceUntil({ room.small.all { it.transmog != null } }, timeoutTicks = HIT_TICKS) { "tentacles: ${state(room)}" }
        room.big.queueHit(player, 1, HitType.Typeless, 1)
        advanceUntil({ room.big.transmog != null }, timeoutTicks = HIT_TICKS) { "the Kraken never rose: ${state(room)}" }
    }

    private fun GameTestScope.setUp(): Room {
        KrakenFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(KrakenScript.ROOM_CENTRE.translate(dx, dz))
        player.placeAt(PLAYER_AT)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.magic, stats.ranged, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 2)
        val bigType = npcTypes.values.first { it.internalName == KrakenScript.WHIRLPOOL }
        val smallType = npcTypes.values.first { it.internalName == KrakenScript.TENTACLE_WHIRLPOOL }
        val big = spawnNpc(BIG_AT, bigType)
        BossArenas.adopt(big)
        val small = SMALL_AT.map { spawnNpc(it, smallType) }
        for (npc in small + big) npc.infoProtocol = ObservedNpcInfo
        return Room(big, small)
    }

    private fun GameTestScope.state(room: Room): String =
        "player hp=${player.hitpoints} at ${player.coords}; big ${room.big.visType.internalName} hp=${room.big.hitpoints} " +
            "at ${room.big.coords} interaction=${room.big.interaction}; small=${room.small.map { "${it.visType.internalName}:${it.hitpoints}" }} " +
            "emerged=${KrakenFight.emerged} attacks=${KrakenFight.attacks}; " +
            "diag big=${diag(room.big)} small0=${diag(room.small.first())}"

    /** Why an npc isn't fighting: its mode, ranges and chase flag (CI 48183868769: attacks=0). */
    private fun diag(npc: Npc): String =
        "mode=${npc.mode} busy=${npc.isBusy} visRange=${npc.visType.attackRange} baseRange=${npc.type.attackRange} " +
            "maxRange=${npc.type.maxRange} chase=${npc.visType.giveChase} spawn=${npc.spawnCoords} at=${npc.coords}"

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
        /** On the bridge, south of the pools. */
        val PLAYER_AT = CoordGrid(2280, 10030, 0)
        val BIG_AT = CoordGrid(2278, 10034, 0)
        val SMALL_AT =
            listOf(CoordGrid(2275, 10034, 0), CoordGrid(2284, 10034, 0), CoordGrid(2275, 10037, 0), CoordGrid(2284, 10037, 0))
        const val HIT_TICKS = 10
        const val ATTACK_TICKS = 80
        const val KILL_TICKS = 30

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
                KrakenScript::class,
            )
    }
}
