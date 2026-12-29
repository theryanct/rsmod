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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.skotizo.SkotizoFight
import org.rsmod.content.bosses.skotizo.SkotizoScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Skotizo's hook with the real combat scripts: the awakened altars (25% each, all four stop every
 * weapon but Arclight/Emberlight), a charged Arclight disabling an altar in one hit, the three demon
 * spawns at a third of his health, and his guaranteed ancient shards.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkotizoFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val npcs: NpcList)

    @Test
    fun GameTestState.`four awake altars stop every weapon but Arclight`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            SkotizoFight.forceAwaken = true
            player.opNpc2(boss)
            advanceUntil({ openAltars(deps).size == 4 }, timeoutTicks = START_TICKS) { "altars never woke: ${state(deps, boss)}" }
            SkotizoFight.forceAwaken = false
            val hp = boss.hitpoints
            advance(ticks = 12)
            assertTrue(boss.hitpoints == hp) { "he took damage through four altars ($hp -> ${boss.hitpoints}); ${state(deps, boss)}" }
        }

    @Test
    fun GameTestState.`a charged Arclight disables an altar in one hit, and it stays down a minute`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            SkotizoFight.forceAwaken = true
            player.opNpc2(boss)
            advanceUntil({ openAltars(deps).size == 4 }, timeoutTicks = START_TICKS) { "altars never woke: ${state(deps, boss)}" }
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("arclight"))
            val south = openAltars(deps).minBy { it.coords.z }
            player.placeAt(south.coords.translate(0, 1))
            player.opNpc2(south)
            advanceUntil({ SkotizoFight.disabled == 1 }, timeoutTicks = HIT_TICKS) { "the Arclight hit never disabled the altar: ${state(deps, boss)}" }
            assertTrue(SkotizoFight.awakened == 4) { "a disabled altar woke again at once (forceAwaken on): ${SkotizoFight.awakened}" }
        }

    @Test
    fun GameTestState.`at a third of his health he raises three demon spawns`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = boss.baseHitpointsLvl * 30 / 100
            player.opNpc2(boss)
            val spawns = { deps.npcs.filter { it.type.internalName == "cata_boss_minion" && it.hitpoints > 0 } }
            advanceUntil({ spawns().isNotEmpty() }, timeoutTicks = START_TICKS) { "no demon spawns: ${state(deps, boss)}" }
            assertTrue(spawns().size == 3) { "expected 3 demon spawns: ${spawns().size}" }
        }

    @Test
    fun GameTestState.`a kill drops 1-5 ancient shards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp()
            boss.hitpoints = 1
            val spot = boss.coords
            player.opNpc2(boss)
            advanceUntil({ shardsAt(deps, spot) > 0 }, timeoutTicks = KILL_TICKS) { "no shards at $spot: ${state(deps, boss)}" }
            assertTrue(shardsAt(deps, spot) in 1..5) { "shards: ${shardsAt(deps, spot)}" }
        }

    /**
     * His fight tick runs beside queued hits (a pending queue): as a self-requeued queue it re-ran
     * inside one tick forever and hung the server (CI 48169149068, Zulrah's identical tick).
     */
    @Test
    fun GameTestState.`a fight to the kill with hits queued keeps ticking and drops shards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp()
            val spot = boss.coords
            player.opNpc2(boss)
            advanceUntil({ SkotizoFight.started > 0 }, timeoutTicks = START_TICKS) { "no fight: ${state(deps, boss)}" }
            // Hits in flight, as from a ranged weapon: they sit in his queue while the fight ticks.
            boss.hitpoints = 40
            // Scripted hits record no hero points: credit the kill, or it drops nothing.
            boss.heroPoints(player, 40)
            for (delay in 2..6) boss.queueHit(player, delay, HitType.Ranged, 10)
            advanceUntil({ shardsAt(deps, spot) > 0 }, timeoutTicks = KILL_TICKS) { "no shards at $spot: ${state(deps, boss)}" }
        }

    private fun GameTestScope.setUp(): Npc {
        SkotizoFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(SPAWN.translate(2, -2))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        // He melees in reach: Protect from Melee keeps the player alive through the checks.
        VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "cata_boss" }
        val boss = spawnNpc(SPAWN.translate(-type.size, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        // As if the altar's entry spawned him (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun openAltars(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName?.startsWith("cata_boss_altar_open") == true && it.hitpoints > 0 }

    private fun GameTestScope.shardsAt(deps: Deps, spot: CoordGrid): Int {
        var n = 0
        for (dx in -1..5) for (dz in -1..5) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) if (objTypes[obj].internalName == "cata_shard") n += obj.count
        }
        return n
    }

    private fun GameTestScope.state(deps: Deps, boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}, boss hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction}, player interaction=${player.interaction}, altars=${openAltars(deps).map { it.coords }}, started=${SkotizoFight.started} " +
            "awakened=${SkotizoFight.awakened} disabled=${SkotizoFight.disabled}"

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
        val SPAWN = CoordGrid(2271, 5661, 0)
        const val START_TICKS = 40
        const val HIT_TICKS = 30
        /** The player's punches against his defence: the old 60 held only with the old random sequence. */
        const val KILL_TICKS = 150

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
                // His attacks (spec_attacks), as on the live server.
                BossSpecEngineScript::class,
                SkotizoScript::class,
            )
    }
}
