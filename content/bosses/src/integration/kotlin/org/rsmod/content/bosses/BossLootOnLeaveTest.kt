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
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * An on_entry boss's arena and his death (toolkit BossArena, api/death NpcDeath), with Obor (specs/obor.toml: on_entry,
 * reset on_enter_if_empty, on_leave, on_death, on_logout). His kill counts and his drops spawn only once his death
 * sequence is over; the arena's inside check (every 4 ticks) resets an empty arena, and for an on_entry boss that
 * deletes him. A player who leaves the moment he falls must still get the kill and the loot; leaving a living boss
 * still takes him away; and a player back in during his death finds one boss afterwards, not two or none.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossLootOnLeaveTest {
    class Deps @Inject constructor(val npcs: NpcList, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`leaving as he falls still counts his kill and drops his loot`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val at = boss.coords
            val kills = player.collectionLog.kills[KC] ?: 0
            lethal(boss)
            player.teleport(OUTSIDE)
            repeat(DEATH_WAIT) { advance(ticks = 1) }
            check(KillLog.killed.any { it === boss }) { "his death never ended: hp ${boss.hitpoints}, in the world ${boss.isSlotAssigned}" }
            check(player.collectionLog.kills[KC] == kills + 1) { "the kill didn't count: ${player.collectionLog.kills[KC]}" }
            // NpcDeath (NpcDropReach): a boss's loot the hero can't walk to goes on the hero's own tile; they left, so it
            // lies under them outside.
            val under = deps.objRepo.findAll(player.coords).mapNotNull { objTypes[it].internalName }.toList()
            check(under.isNotEmpty()) { "no loot under the player at ${player.coords}; round where he fell ($at): ${floorNear(deps, at)}" }
            check(bossesAlive(deps).isEmpty()) { "he is still out with the room empty: ${bossesAlive(deps).map { it.coords }}" }
        }

    /** A teleport far off (beyond the map squares a player keeps awake) on the killing blow's tick. */
    @Test
    fun GameTestState.`teleported far off on the killing tick, the kill counts and pays once`() = teleportAway(afterTicks = 0)

    /** The same, a few ticks into his death animation. */
    @Test
    fun GameTestState.`teleported far off during his death, the kill counts and pays once`() = teleportAway(afterTicks = 3)

    private fun GameTestState.teleportAway(afterTicks: Int) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            allocZoneCollision(FAR_AWAY)
            val kills = player.collectionLog.kills[KC] ?: 0
            KillLog.paid.clear()
            lethal(boss)
            repeat(afterTicks) { advance(ticks = 1) }
            check(boss.hitpoints <= 0 && KillLog.killed.none { it === boss }) { "his death was over before the teleport" }
            player.teleport(FAR_AWAY)
            repeat(DEATH_WAIT) { advance(ticks = 1) }
            check(KillLog.killed.any { it === boss }) { "his death never ended: hp ${boss.hitpoints}, in the world ${boss.isSlotAssigned}" }
            check(player.collectionLog.kills[KC] == kills + 1) { "the kill didn't count: ${player.collectionLog.kills[KC]}" }
            check(KillLog.paid.count { it === boss } == 1) { "his drops came ${KillLog.paid.count { it === boss }} times" }
            // NpcDeath (NpcDropReach): no route from the hero to where he fell, so the loot is under the hero.
            val under = deps.objRepo.findAll(player.coords).mapNotNull { objTypes[it].internalName }.toList()
            check(under.isNotEmpty()) { "no loot under the player at ${player.coords}; round where he fell: ${floorNear(deps, boss.coords)}" }
        }

    @Test
    fun GameTestState.`leaving a living boss still takes him away`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            player.teleport(OUTSIDE)
            advanceUntil({ !boss.isSlotAssigned }, timeoutTicks = RESET_WAIT) { "he stayed after the player left: at ${boss.coords}" }
        }

    @Test
    fun GameTestState.`back in during his death, one boss is out afterwards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            lethal(boss)
            player.teleport(OUTSIDE)
            // The arena's inside check runs and finds the room empty.
            repeat(INSIDE_CHECK) { advance(ticks = 1) }
            player.placeAt(STAND)
            BossArenas.enter(player, KEY)
            player.placeAt(STAND)
            repeat(DEATH_WAIT) { advance(ticks = 1) }
            val out = bossesAlive(deps)
            check(out.size == 1) { "after his death with the player back in: ${out.size} bosses out (${out.map { it.coords }})" }
            check(KillLog.killed.any { it === boss }) { "his death never ended" }
        }

    /**
     * Back in during his death without the entry (as into an open field): the boss is kept for them, and when they leave
     * again he still goes; the next entry brings a fresh one, not "already out".
     */
    @Test
    fun GameTestState.`walked back in without the entry, leaving again still takes him away`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            lethal(boss)
            player.teleport(OUTSIDE)
            repeat(INSIDE_CHECK) { advance(ticks = 1) }
            player.placeAt(STAND)
            advanceUntil({ KillLog.killed.any { it === boss } }, timeoutTicks = DEATH_WAIT) { "his death never ended" }
            repeat(INSIDE_CHECK) { advance(ticks = 1) }
            player.teleport(OUTSIDE)
            repeat(DEATH_WAIT) { advance(ticks = 1) }
            check(!boss.isSlotAssigned) { "he stayed out after the last player left: hp ${boss.hitpoints} at ${boss.coords}" }
            player.placeAt(STAND)
            BossArenas.enter(player, KEY)
            player.placeAt(STAND)
            val fresh = bossesAlive(deps)
            check(fresh.size == 1 && fresh.single() !== boss) { "the next entry: ${fresh.size} out, the old one ${fresh.any { it === boss }}" }
        }

    /* Helpers */

    private fun GameTestScope.enter(deps: Deps): Npc {
        for (dx in -16..16 step 8) for (dz in -24..40 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        allocZoneCollision(OUTSIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
        player.placeAt(STAND)
        BossArenas.enter(player, KEY)
        player.placeAt(STAND)
        val boss = checkNotNull(bossesAlive(deps).singleOrNull()) { "want one $MAIN out, found ${bossesAlive(deps).map { it.coords }}" }
        boss.infoProtocol = ObservedNpcInfo
        boss.actionDelay = Int.MAX_VALUE
        advance(ticks = 1)
        return boss
    }

    /** The player's blow that takes his last hitpoint; it lands next tick and his death starts. */
    private fun GameTestScope.lethal(boss: Npc) {
        boss.heroPoints(player, boss.hitpoints)
        boss.queueHit(player, 1, HitType.Magic, boss.hitpoints)
        advanceUntil({ boss.hitpoints <= 0 }, timeoutTicks = HIT_WAIT) { "the blow never landed: hp ${boss.hitpoints}" }
    }

    private fun bossesAlive(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }

    private fun GameTestScope.floorNear(deps: Deps, at: CoordGrid): List<String> {
        val names = ArrayList<String>()
        for (dx in -3..6) for (dz in -3..6) for (obj in deps.objRepo.findAll(at.translate(dx, dz))) objTypes[obj].internalName?.let(names::add)
        return names
    }

    /** Records each npc killed (NpcKilledEvent comes as the drops spawn, after the death seq). */
    class KillLog : PluginScript() {
        override fun ScriptContext.startup() {
            killed.clear()
            onEvent<NpcKilledEvent> { killed += npc }
            onEvent<NpcDropsEvent> { paid += npc }
        }

        companion object {
            val killed = ArrayList<Npc>()
            /** Each npc whose drops were rolled and paid out (NpcDropsEvent). */
            val paid = ArrayList<Npc>()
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
        const val KEY = "obor"
        const val KC = "obor"
        const val MAIN = "hillgiant_boss"
        /** specs/obor.toml [arena]: his spawn, the entry's land (inside) and the exit's land (outside). */
        val SPAWN = CoordGrid(3091, 9799, 0)
        val STAND = CoordGrid(3091, 9813, 0)
        val OUTSIDE = CoordGrid(3096, 9833, 0)
        /** Far off: more than a map square from his (Lumbridge's square, region sleep keeps only nearby ones awake). */
        val FAR_AWAY = CoordGrid(3222, 3218, 0)
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val HIT_WAIT = 5
        /** The arena's inside check runs every 4 ticks: a margin past it. */
        const val INSIDE_CHECK = 6
        /** His death sequence (at most 17 ticks, the death-anim lint) and the arena's checks after it. */
        const val DEATH_WAIT = 30
        const val RESET_WAIT = 12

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
                // Writes the kill count (collection log kills).
                CollectionLogScript::class,
                KillLog::class,
            )
    }
}
