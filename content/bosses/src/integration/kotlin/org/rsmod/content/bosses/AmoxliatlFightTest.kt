package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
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
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Amoxliatl (specs/amoxliatl.toml) with the real combat scripts, the boss engine and the toolkit's moves (BossMovesScript),
 * in her chamber's coordinates on an empty test map: her standard attack leaves an icy pool under the player; Icicle
 * Crash turns prayers off and Protect from Magic put back on stops the icicle; Unstable Ice blocks left alone shatter,
 * heal her and freeze the floor round them; on the pathway to her platform only Icicle Crash comes. The Ruins' door
 * leads in, her ice barriers (placed: the game has them only in its instance) lead out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AmoxliatlFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcs: NpcList, val queues: WorldQueueList)

    @Test
    fun GameTestState.`her standard attack leaves an icy pool under the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(SPOT)
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ iceAt(SPOT) }, timeoutTicks = POOL_TICKS) {
                holdPlayer()
                "no icy pool under the player; ${state(boss)}"
            }
        }

    /**
     * BossMoves' pool tick queued its next tick from inside the world queue's walk; with another queue after it (a
     * cleave, any later move) the walk came to that next tick in the same cycle and the pool hurt twice. Here a queue of
     * the test's own stands after it every cycle: one pool hit a cycle, no more (BossLastingTicksTest: two at once).
     */
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`an icy pool hurts once a tick, also with another world queue after its tick`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(SPOT)
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ iceAt(SPOT) }, timeoutTicks = POOL_TICKS) {
                holdPlayer()
                "no icy pool under the player; ${state(boss)}"
            }
            // She waits from now on: only the pool hurts the player.
            BossAttackLimits.limit(boss, emptySet())
            val perCycle = HashMap<Int, Int>()
            val previous = CombatHooks.listener
            CombatHooks.listener =
                object : CombatListener {
                    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                        if (target === player && hit.isFromNpc && hit.hitmark.npcSlot == boss.slotId && hit.type == HitType.Typeless) {
                            perCycle.merge(mapClock.cycle, 1, Int::plus)
                        }
                    }

                    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

                    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

                    override fun attackDelay(player: Player, cycles: Int) {}

                    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
                }
            try {
                repeat(POOL_CHECK_TICKS) {
                    holdPlayer()
                    deps.queues.add(1) {}
                    advance(ticks = 1)
                }
            } finally {
                CombatHooks.listener = previous
            }
            check(perCycle.isNotEmpty()) { "the pool never hurt the player; ${state(boss)}" }
            check(perCycle.values.all { it == 1 }) { "pool hits by cycle: $perCycle" }
        }

    @Test
    fun GameTestState.`icicle crash turns prayers off, and protect from magic put back on stops the icicle`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(SPOT)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            forced(deps, boss, "icicle_crash")
            check(player.vars[varbits.protect_from_magic] == 0) { "Protect from Magic still on after Icicle Crash" }
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            repeat(ICICLE_TICKS) {
                advance(ticks = 1)
                check(player.hitpoints == PLAYER_HP) { "the icicle went through Protect from Magic: hp ${player.hitpoints}; ${state(boss)}" }
            }
        }

    @Test
    fun GameTestState.`unstable ice left alone shatters, heals her and freezes the floor`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(SPOT)
            boss.hitpoints = HURT_HP
            forced(deps, boss, "unstable_ice")
            advanceUntil({ blocks(deps).isNotEmpty() }, timeoutTicks = 5) { "no ice block; ${state(boss)}" }
            val spots = blocks(deps).map { it.coords }
            val count = spots.size
            check(count in 1..4) { "$count blocks" }
            // Off her pools, so only the blocks heal her.
            repeat(SHATTER_TICKS) {
                holdPlayer()
                advance(ticks = 1)
            }
            check(blocks(deps).isEmpty()) { "blocks still there after ${SHATTER_TICKS} ticks: ${blocks(deps).map { it.coords }}" }
            // 16-25 a block (Wiki); the unarmed level-1 player's punches back take a few.
            check(boss.hitpoints >= HURT_HP + 16 * count - PUNCHES) { "healed ${boss.hitpoints - HURT_HP} for $count blocks (16-25 each)" }
            val frozen = spots.flatMap { s -> (-1..1).flatMap { dx -> (-1..1).map { dz -> s.translate(dx, dz) } } }
            check(frozen.any { iceAt(it) }) { "no icy pool round a shattered block" }
        }

    @Test
    fun GameTestState.`on the pathway to her platform only icicle crash comes`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(PATHWAY)
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.fired.clear()
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ BossSpecEngine.fired.any { it == ICICLE || it == UNSTABLE } }, timeoutTicks = 20) {
                    holdPlayer()
                    player.placeAt(PATHWAY)
                    "no special on the pathway; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
            check(UNSTABLE !in BossSpecEngine.fired && blocks(deps).isEmpty()) { "Unstable Ice on the pathway: ${BossSpecEngine.fired}" }
        }

    /** The Ruins' door (its Pass-through form) leads in; her ice barrier (placed on login) leads out. */
    @Test
    fun GameTestState.`the door leads in and her ice barrier out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            allocArena()
            allocZoneCollision(DOOR)
            val doorType = findLocTypes { it.internalName == "vmq3_ruins_door_unlocked" }.first()
            val door = placeMapLoc(DOOR, doorType, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(DOOR.translate(-1, 0))
            relog()
            advance(ticks = 2)
            val barrierType = findLocTypes { it.internalName == "amoxliatl_exit" }.first()
            val placed = findLocs(BARRIER).firstOrNull { it.id == barrierType.id && it.coords == BARRIER }
            check(placed != null) { "no ice barrier at $BARRIER after a login: ${findLocs(BARRIER).map { it.id }.toList()}" }
            val barrier = BoundLocInfo(placed, barrierType)
            advance(ticks = 8)
            opLabel(door, doorType.op.toList(), "Pass-through")
            advanceUntil({ player.coords.x in 1348..1376 && player.coords.z in 4494..4528 }, timeoutTicks = OP_TICKS) {
                "Pass-through didn't lead in: at ${player.coords}"
            }
            player.placeAt(BARRIER.translate(-1, 0))
            advance(ticks = 2)
            opLabel(barrier, barrierType.op.toList(), "Exit")
            advanceUntil({ player.coords.x in 1601..1603 && player.coords.z in 9629..9631 }, timeoutTicks = OP_TICKS) {
                "Exit didn't lead out: at ${player.coords}"
            }
        }

    /** Forces [special] as her next attack and waits for it. */
    private fun GameTestScope.forced(deps: Deps, boss: Npc, special: String) {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = special
        BossSpecEngine.fired.clear()
        try {
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ "amoxliatl:$special" in BossSpecEngine.fired }, timeoutTicks = 20) {
                holdPlayer()
                "no $special; ${state(boss)}"
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
    }

    private fun GameTestScope.ice() = findLocTypes { it.internalName == "amoxliatl_ice" }.first()

    private fun blocks(deps: Deps): List<Npc> = deps.npcs.filter { it.type.internalName == "amoxliatl_ice_block" }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.allocArena() {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
    }

    private fun GameTestScope.setUp(at: CoordGrid): Npc {
        allocArena()
        player.placeAt(at)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if the door spawned her (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.opLabel(loc: BoundLocInfo, ops: List<String?>, label: String) {
        when (ops.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("no '$label' in $ops")
        }
    }

    /** An icy pool on [tile] itself (findLocs gives the whole zone's locs). */
    private fun GameTestScope.iceAt(tile: CoordGrid): Boolean = findLocs(tile).any { it.id == ice().id && it.coords == tile }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; amoxliatl hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction} fired=${BossSpecEngine.fired} " +
            "icy pools within 8: ${(-8..8).flatMap { dx -> (-8..8).map { dz -> player.coords.translate(dx, dz) } }.filter { iceAt(it) }}"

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
        const val MAIN = "amoxliatl"
        const val ICICLE = "amoxliatl:icicle_crash"
        const val UNSTABLE = "amoxliatl:unstable_ice"
        /** Her spawn (spec arena.spawn) and a player tile four west of her (she is 3x3). */
        val SPAWN = CoordGrid(1362, 4510)
        val SPOT = CoordGrid(1358, 4510)
        /** On the pathway to her platform (spec not_in), and her middle ice barrier (spec stand_ins). */
        val PATHWAY = CoordGrid(1374, 4511)
        val BARRIER = CoordGrid(1377, 4511)
        /** The Ruins' large door (real map). */
        val DOOR = CoordGrid(1601, 9630)
        const val PLAYER_HP = 99
        const val HURT_HP = 200
        /** At most what an unarmed level-1 player deals back over [SHATTER_TICKS]. */
        const val PUNCHES = 10
        /** Her attack (8 ticks), the pool 3 ticks after, with room. */
        const val POOL_TICKS = 16
        /** Ticks the player stands on the pool for the once-a-tick check (her pools last longer). */
        const val POOL_CHECK_TICKS = 5
        /** The icicle lands 5 ticks after (spec), with room. */
        const val ICICLE_TICKS = 7
        /** The blocks shatter after 15 ticks (Wiki), with room. */
        const val SHATTER_TICKS = 18
        const val OP_TICKS = 10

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
            )
    }
}
