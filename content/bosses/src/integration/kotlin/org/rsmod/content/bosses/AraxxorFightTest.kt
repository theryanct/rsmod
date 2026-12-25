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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statLevel
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.araxxor.AraxxorBrood
import org.rsmod.content.bosses.araxxor.AraxxorScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.hit.HitType
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Araxxor (specs/araxxor.toml) with the real combat scripts, the boss engine and the toolkit's moves, in his chamber's
 * coordinates on an empty test map: his Acid Drip leaves an acid pool under the player; Slayer 92 wounds him and 91
 * doesn't (Wiki: "requiring level 92 Slayer ... to kill"); the boss tunnel refuses a player without Priest in Peril
 * (Morytania) and lets one with it in; the chamber's tunnel leads out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AraxxorFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val varpTypes: VarpTypeList)

    @Test
    fun GameTestState.`his acid drip leaves an acid pool under the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "acid_drip"
            BossSpecEngine.fired.clear()
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "araxxor:acid_drip" in BossSpecEngine.fired }, timeoutTicks = 20) {
                    holdPlayer()
                    "no acid drip; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
            advanceUntil({ findLocs(SPOT).any { it.id == pool().id } }, timeoutTicks = POOL_TICKS) {
                holdPlayer()
                "no acid pool under the player; ${state(boss)}"
            }
        }

    @Test
    fun GameTestState.`nine eggs come with him, red green white clockwise from the south-east`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { holdPlayer(); "no attack; ${state(boss)}" }
            val eggs = AraxxorBrood.eggs(boss)
            val names = eggs.map { it.type.internalName }
            val order = listOf("araxxor_minion_egg_explode", "araxxor_minion_egg_venom", "araxxor_minion_egg_mirrorback")
            check(names == List(9) { order[it % 3] }) { "eggs: $names" }
            check(eggs.map { it.coords } == AraxxorScript.EGG_OFFSETS.map { (dx, dz) -> AraxxorScript.EGG_CENTRE.translate(dx, dz) }) {
                "egg tiles: ${eggs.map { it.coords }}"
            }
            check(eggs.all { it.hitpoints == AraxxorScript.EGG_HP }) { "egg hitpoints: ${eggs.map { it.hitpoints }}" }
            check(AraxxorBrood.araxytes(boss).isEmpty()) { "araxytes before any hatched: ${AraxxorBrood.araxytes(boss)}" }
        }

    /**
     * The eggs' tick table: the first hatches on his 3rd standard attack (its damage carried over), the next on his 9th;
     * an egg the player destroyed is skipped. Eggs never fight back.
     */
    @Test
    fun GameTestState.`eggs hatch on his 3rd and 9th standard attacks, damage carried over, a destroyed egg skipped`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { holdPlayer(); "no attack; ${state(boss)}" }
            val (red, green, white) = AraxxorBrood.eggs(boss).take(3)
            red.hitpoints = AraxxorScript.EGG_HP - EGG_DAMAGE
            green.queueHit(player, 0, HitType.Typeless, AraxxorScript.EGG_HP)
            advanceUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { holdPlayer(); "no hatch; ${state(boss)}" }
            check(AraxxorBrood.standardAttacks(boss) == 3) { "the first hatched on standard attack ${AraxxorBrood.standardAttacks(boss)}" }
            val first = AraxxorBrood.araxytes(boss).single()
            check(first.type.internalName == "araxxor_minion_explode") { "the south-east egg hatched ${first.type.internalName}" }
            check(first.hitpoints == AraxxorScript.ARAXYTE_HP - EGG_DAMAGE) { "its hitpoints: ${first.hitpoints}" }
            check(!green.isSlotAssigned) { "the destroyed egg is still there" }
            advanceUntil({ AraxxorBrood.araxytes(boss).any { it.type.internalName == "araxxor_minion_mirrorback" } }, timeoutTicks = ATTACK_TICKS * 8) {
                holdPlayer()
                "no mirrorback; ${state(boss)}"
            }
            check(AraxxorBrood.standardAttacks(boss) == 9) { "the second hatched on standard attack ${AraxxorBrood.standardAttacks(boss)}" }
            check(!white.isSlotAssigned) { "the white egg is still there after hatching" }
            check(AraxxorBrood.eggs(boss).size == 6) { "eggs left: ${AraxxorBrood.eggs(boss).size}" }
        }

    @Test
    fun GameTestState.`nothing he summoned is left after his death`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { holdPlayer(); "no hatch; ${state(boss)}" }
            val summoned = AraxxorBrood.summoned(boss)
            check(summoned.size == 9) { "summoned before his death: ${summoned.size}" }
            boss.hitpoints = 1
            boss.queueHit(player, 0, HitType.Typeless, 1)
            advanceUntil({ summoned.none { it.isSlotAssigned } }, timeoutTicks = DEATH_TICKS) {
                holdPlayer()
                "still out after his death: ${summoned.filter { it.isSlotAssigned }.map { it.type.internalName }}; ${state(boss)}"
            }
            check(AraxxorBrood.summoned(boss).isEmpty()) { "the fight still lists ${AraxxorBrood.summoned(boss)}" }
        }

    @Test
    fun GameTestState.`below 25 percent he enrages and cleaves`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val type = boss.type
            BossSpecEngine.fired.clear()
            boss.hitpoints = boss.baseHitpointsLvl * 24 / 100
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ "araxxor:cleave" in BossSpecEngine.fired }, timeoutTicks = ATTACK_TICKS * 2) { holdPlayer(); "no cleave; ${state(boss)}" }
            check(boss.baseDefenceLvl == type.defence + 35) { "defence ${boss.baseDefenceLvl}, his type's ${type.defence}" }
            check(boss.baseMagicLvl == type.magic + 28) { "magic ${boss.baseMagicLvl}, his type's ${type.magic}" }
            check(boss.baseRangedLvl == type.ranged + 31) { "ranged ${boss.baseRangedLvl}, his type's ${type.ranged}" }
            assertMessageSent("Skree!")
        }

    @Test
    fun GameTestState.`his ranged drains 9 percent Defence and his magic 9 percent Prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.setBaseLevel(stats.defence, 99)
            player.setCurrentLevel(stats.defence, 99)
            player.placeAt(SPOT.translate(-4, 0))
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ player.statLevel(stats.defence) < 99 && player.statLevel(stats.prayer) < 99 }, timeoutTicks = DRAIN_TICKS) {
                holdPlayer()
                "defence ${player.statLevel(stats.defence)} prayer ${player.statLevel(stats.prayer)}; ${state(boss)}"
            }
            // 9% of 99, rounded down: 8 a hit.
            check((99 - player.statLevel(stats.defence)) % 8 == 0) { "defence ${player.statLevel(stats.defence)}" }
            check((99 - player.statLevel(stats.prayer)) % 8 == 0) { "prayer ${player.statLevel(stats.prayer)}" }
        }

    @Test
    fun GameTestState.`his hits can venom`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            BossSpecEngine.alwaysTrigger = true
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ player.isVenomed }, timeoutTicks = ATTACK_TICKS * 6) { holdPlayer(); "not venomed; ${state(boss)}" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
        }

    @Test
    fun GameTestState.`Slayer 92 wounds him and 91 doesn't`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp()
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.opNpc2(boss)
            // slayer_req 92 on his npc type (cache enricher npcs.toml); checked as the first swing is due.
            // advance() clears the captured messages before each tick: gather them tick by tick.
            val full = boss.baseHitpointsLvl
            var told = false
            repeat(SLAYER_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                if (!told) told = runCatching { assertMessageSent(SLAYER_MESSAGE) }.isSuccess
            }
            check(boss.hitpoints == full) { "Slayer 91 wounded him; ${state(boss)}" }
            check(told) { "no Slayer message at 91 in $SLAYER_TICKS ticks; ${state(boss)}" }
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
            player.opNpc2(boss)
            var ticks = 0
            while (boss.hitpoints == full && ticks < KILL_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(boss.hitpoints < full) { "Slayer 92 never wounded him in $KILL_TICKS ticks; ${state(boss)}" }
        }

    /** The boss tunnel (its stand-in, placed on login) refuses a player without Priest in Peril; with it, in; out by the chamber's tunnel. */
    @Test
    fun GameTestState.`the boss tunnel needs priest in peril, and the chamber's tunnel leads out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            allocArena()
            for (at in listOf(BOSS_TUNNEL, CHAMBER_TUNNEL)) allocZoneCollision(at)
            placeMapLoc(BOSS_TUNNEL, locType("araxxor_boss_tunnel_multi"), LocShape.CentrepieceStraight, LocAngle.West)
            placeMapLoc(CHAMBER_TUNNEL, locType("araxxor_cave_outer_tunnel_multi_4"), LocShape.CentrepieceStraight, LocAngle.West)
            val priest = deps.varpTypes.values.first { it.internalName == "priestperil" }
            VarPlayerIntMapSetter.set(player, priest, PRIEST_IN_PERIL_DONE - 1)
            player.placeAt(EXIT_LAND)
            relog()
            advance(ticks = 2)
            val tunnel = placed(BOSS_TUNNEL, "araxxor_boss_tunnel_op")
            val out = placed(CHAMBER_TUNNEL, "araxxor_cave_outer_tunnel_op_4")
            advance(ticks = 8)
            player.opLoc1(tunnel)
            var refused = false
            repeat(OP_TICKS) {
                advance(ticks = 1)
                if (!refused) refused = runCatching { assertMessageSent(REFUSAL) }.isSuccess
            }
            check(!inside()) { "in without Priest in Peril: at ${player.coords}" }
            check(refused) { "no \"$REFUSAL\" without Priest in Peril" }
            VarPlayerIntMapSetter.set(player, priest, PRIEST_IN_PERIL_DONE)
            player.opLoc1(tunnel)
            advanceUntil({ inside() }, timeoutTicks = OP_TICKS) { "Squeeze-through didn't lead in with Priest in Peril: at ${player.coords}" }
            player.opLoc1(out)
            advanceUntil({ player.coords.x in 3657..3659 && player.coords.z in 9813..9815 }, timeoutTicks = OP_TICKS) {
                "the chamber's tunnel didn't lead out: at ${player.coords}"
            }
        }

    private fun GameTestScope.inside(): Boolean = player.coords.x in 3615..3647 && player.coords.z in 9795..9832

    private fun GameTestScope.locType(name: String) = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.placed(at: CoordGrid, name: String): BoundLocInfo {
        val type = locType(name)
        val loc = findLocs(at).firstOrNull { it.id == type.id }
        check(loc != null) { "no $name at $at after a login: ${findLocs(at).map { it.id }.toList()}" }
        return BoundLocInfo(loc, type)
    }

    private fun GameTestScope.pool() = locType("araxxor_acidpool")

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.allocArena() {
        for (dx in -24..32 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
    }

    private fun GameTestScope.setUp(): Npc {
        allocArena()
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if the tunnel spawned him (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; araxxor hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction} fired=${BossSpecEngine.fired} " +
            "pools within 8: ${(-8..8).flatMap { dx -> (-8..8).map { dz -> player.coords.translate(dx, dz) } }.filter { t -> findLocs(t).any { it.id == pool().id } }}"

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
        const val MAIN = "araxxor"
        /** His spawn (spec arena.spawn; 7x7, so 3630-3636 by 9813-9819) and the player's tile just west of him. */
        val SPAWN = CoordGrid(3630, 9813)
        val SPOT = CoordGrid(3629, 9813)
        /** specs/araxxor.toml: the boss tunnel, the chamber's tunnel (both 3x4 at angle 0) and the exit land. */
        val BOSS_TUNNEL = CoordGrid(3655, 9814)
        val CHAMBER_TUNNEL = CoordGrid(3648, 9814)
        val EXIT_LAND = CoordGrid(3658, 9814)
        /** priestperil: 60 is the quest done (quest journal). */
        const val PRIEST_IN_PERIL_DONE = 60
        const val REFUSAL = "You aren't ready to face Araxxor yet."
        const val PLAYER_HP = 99
        const val SLAYER_LEVEL = 92
        const val SLAYER_TICKS = 20
        const val SLAYER_MESSAGE = "You need a higher Slayer level to know how to wound this monster."
        const val KILL_TICKS = 60
        /** The pool forms 1 tick after the drip (spec), with room. */
        const val POOL_TICKS = 6
        const val OP_TICKS = 10
        /** One attack of his (speed 6), with room for the walk in. */
        const val ATTACK_TICKS = 12
        const val EGG_DAMAGE = 10
        const val DEATH_TICKS = 15
        const val DRAIN_TICKS = 150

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
                BossMovesScript::class,
                AraxxorScript::class,
            )
    }
}
