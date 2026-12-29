@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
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
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * Skotizo's hook with the real combat scripts: the awakened altars (25% each, all four stop every
 * weapon but Arclight/Emberlight), a charged Arclight disabling an altar in one hit, the three demon
 * spawns at a third of his health, and his guaranteed ancient shards.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SkotizoFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val npcs: NpcList, val index: AreaIndex)

    @Test
    fun GameTestState.`four awake altars stop every weapon but Arclight`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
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
            val boss = setUp(deps)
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
            val boss = setUp(deps)
            boss.hitpoints = boss.baseHitpointsLvl * 30 / 100
            player.opNpc2(boss)
            val spawns = { deps.npcs.filter { it.type.internalName == "cata_boss_minion" && it.hitpoints > 0 } }
            advanceUntil({ spawns().isNotEmpty() }, timeoutTicks = START_TICKS) { "no demon spawns: ${state(deps, boss)}" }
            assertTrue(spawns().size == 3) { "expected 3 demon spawns: ${spawns().size}" }
        }

    @Test
    fun GameTestState.`a kill drops 1-5 ancient shards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(deps)
            boss.hitpoints = 1
            // He stays on 1 (no natural regen: a new npc's regenClock is 0) and the player on full hitpoints: his magic,
            // which Protect from Melee doesn't stop, would wear them down over SHARD_KILL_TICKS (99 to 59 in 60 ticks,
            // focused 52413458016).
            boss.regenClock = Int.MAX_VALUE
            val spot = boss.coords
            // The player's swings on him, as the game rolls them: the run shows the hit rate against SHARD_KILL_TICKS's.
            val swings = Swings(player, boss)
            val old = CombatHooks.listener
            CombatHooks.listener = swings
            var ticks = 0
            try {
                player.opNpc2(boss)
                while (shardsAt(deps, spot) == 0 && ticks < SHARD_KILL_TICKS) {
                    advance()
                    ticks++
                    player.setCurrentLevel(stats.hitpoints, 99)
                }
            } finally {
                CombatHooks.listener = old
            }
            println("SHARD-KILL after $ticks ticks: $swings")
            check(shardsAt(deps, spot) > 0) { "no shards at $spot after $ticks ticks ($swings): ${state(deps, boss)}" }
            assertTrue(shardsAt(deps, spot) in 1..5) { "shards: ${shardsAt(deps, spot)}" }
        }

    /**
     * His fight tick runs beside queued hits (a pending queue): as a self-requeued queue it re-ran
     * inside one tick forever and hung the server (CI 48169149068, Zulrah's identical tick).
     */
    @Test
    fun GameTestState.`a fight to the kill with hits queued keeps ticking and drops shards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(deps)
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

    private fun GameTestScope.setUp(deps: Deps): Npc {
        SkotizoFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // The live map marks his lair multi-combat (multiway.json "Skotizo": x 2240-2303, z 5632-5695, level 0, whole
        // zones); the test map has no areas. Without it the single-combat rule refuses an altar to a player he is
        // hitting ("I'm already under attack."): red once his spec_attacks hit (r69c 52469883314, probe 52472239513).
        for (x in LAIR_X step 8) for (z in LAIR_Z step 8) {
            deps.index.registerAll(ZoneKey.from(CoordGrid(x, z, SPAWN.level)), listOf(areas.multiway.id.toShort()).iterator())
        }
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

    /** The player's accuracy rolls on [boss] and the hits they queue on him (after his own modifiers). */
    private class Swings(val player: Player, val boss: Npc) : CombatListener {
        var rolled = 0
        var landed = 0
        val damage = ArrayList<Int>()

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            if (source !== player || target !== boss) return
            rolled++
            if (success) landed++
        }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === boss && !hit.isFromNpc) damage += hit.damage
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}

        override fun toString(): String = "$rolled swings, $landed passed his defence, hits queued $damage"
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
        val SPAWN = CoordGrid(2271, 5661, 0)
        /** multiway.json "Skotizo" (one rectangle). */
        val LAIR_X = 2240..2303
        val LAIR_Z = 5632..5695
        const val START_TICKS = 40
        const val HIT_TICKS = 30
        const val KILL_TICKS = 60
        /**
         * The player's punches (99 attack, no weapon, 4 ticks) on him at 1 hitpoint. Attack roll (99 + 8 + 3) x 64 = 7040
         * against his defence roll (200 + 9) x (80 crush + 64) = 30096 (skotizo.toml stats.normal): a hit 7040 /
         * (2 x 30097) = 11.7% of swings, and 11 of its 12 damage rolls (0-11) are at least 1, so each swing kills him 10.7%
         * of the time: about 9 swings, 37 ticks, on average. 400 ticks are 100 swings: 0.893^100, about 1 in 80,000, run
         * out without a kill. The old 60 (about 14 swings) ran out one time in five; it held only by the old random
         * sequence, which his spec attacks' weight rolls now move.
         */
        const val SHARD_KILL_TICKS = 400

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
