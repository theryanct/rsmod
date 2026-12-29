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
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.obj.Obj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * Commander Zilyana (specs/commander_zilyana.toml) in her shared chamber, with the real combat scripts and the boss engine,
 * in the chamber's coordinates on an empty test map. Wiki "Commander Zilyana": melee (crush) up to 27 and magic "only ...
 * at melee distance, which has a minimum hit of 10 should it successfully hit the player" (10-20), every 2 ticks.
 * "Commander Zilyana/Strategies": "Pray Protect from Magic while killing Zilyana if using ranged ... the only damage you
 * should take is from the range or mage minion" (her bodyguards, not spawned here: their reset with her is
 * GodWarsSharedKeysTest's); "Zilyana can only attack when in melee distance of a player".
 * - Without a prayer: about half her attacks are magic (equal weights, ours), each 0 or 10-20; her melee up to 27.
 * - With Protect from Magic: her magic does nothing; her melee still hits (the prayer stops magic only).
 * - Three players beside her kill her [KILLS] times: each kill leaves her always-drop (Wiki: Bones, "Always"), and she is
 *   back on her spawn tile at full hitpoints after her respawn time (Wiki infobox: 150 ticks).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZilyanaFightTest {
    class Deps
    @Inject
    constructor(val index: AreaIndex, val npcs: NpcList, val npcRepo: NpcRepository, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`without a prayer half her attacks are magic of 10 to 20 and her melee hits up to 27`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val seen = fight(deps, protect = false)
            println("ZILYANA-PLAIN $seen")
            // 1/2 of 200: 100 expected; 70-130 is over four standard deviations (7.1) each way.
            check(seen.magic.size in 70..130) { "${seen.magic.size} magic attacks in ${seen.attacks}: $seen" }
            check(seen.magic.all { it == 0 || it in 10..20 }) { "a magic hit out of 0 or 10-20: ${seen.magic}" }
            check(seen.magic.any { it > 0 }) { "her magic never hit: $seen" }
            check(seen.melee.all { it in 0..27 }) { "a melee hit over 27: ${seen.melee}" }
            check(seen.melee.any { it > 0 }) { "her melee never hit: $seen" }
        }

    @Test
    fun GameTestState.`protect from magic stops her magic but not her melee`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val seen = fight(deps, protect = true)
            println("ZILYANA-PRAYED $seen")
            check(seen.magic.size in 70..130) { "${seen.magic.size} magic attacks in ${seen.attacks}: $seen" }
            check(seen.magic.all { it == 0 }) { "her magic through Protect from Magic: ${seen.magic}" }
            check(seen.melee.any { it > 0 }) { "her melee never hit: $seen" }
        }

    @Test
    fun GameTestState.`three players kill her five times, and each time she drops bones and comes back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            val fighters = listOf(player) + SIDES.drop(1).map { registerPlayer(it) }
            for ((p, at) in fighters.zip(SIDES)) ready(p, at)
            advance(ticks = CLOCK_WARMUP)
            repeat(KILLS) { kill -> killOnce(deps, boss, fighters, kill + 1) }
        }

    /** One player beside her, hitpoints and prayer back each tick, her hitpoints too, until she has attacked [ATTACKS] times. */
    private fun GameTestScope.fight(deps: Deps, protect: Boolean): Seen {
        ready(player, BESIDE)
        advance(ticks = CLOCK_WARMUP)
        val boss = setUp(deps)
        val seen = Seen(player)
        val previous = CombatHooks.listener
        CombatHooks.listener = seen
        try {
            var ticks = 0
            while (seen.attacks < ATTACKS) {
                check(ticks < ATTACKS * SPEED + WARMUP) { "only ${seen.attacks} attacks in $ticks ticks: $seen" }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                player.setCurrentLevel(stats.prayer, PLAYER_HP)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, if (protect) 1 else 0)
                boss.hitpoints = boss.baseHitpointsLvl
                if (ticks % REENGAGE == 0) player.opNpc2(boss)
                advance(ticks = 1)
                ticks++
            }
        } finally {
            CombatHooks.listener = previous
        }
        return seen
    }

    /** One kill: the three attack until she falls, her death plays out, then the bones and her respawn are checked. */
    private fun GameTestScope.killOnce(deps: Deps, boss: Npc, fighters: List<Player>, kill: Int) {
        check(boss.isVisible && boss.hitpoints == boss.baseHitpointsLvl) { "kill $kill: she starts with ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        val before = bones(deps)
        var ticks = 0
        while (boss.isVisible && boss.hitpoints > 0) {
            check(ticks < KILL_TIMEOUT) { "kill $kill: not dead after $ticks ticks, ${boss.hitpoints} left" }
            for (p in fighters) {
                // Food: back to full each tick (27 every 2 ticks can't take 99 in one tick).
                p.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (ticks % REENGAGE == 0) p.opNpc2(boss)
            }
            advance(ticks = 1)
            ticks++
        }
        check(boss.hitpoints <= 0) { "kill $kill: the fight ended with her alive (${boss.hitpoints})" }
        advanceUntil({ !boss.isVisible }, timeoutTicks = DEATH_TICKS) { "kill $kill: her death didn't end" }
        val after = bones(deps)
        check(after.any { (obj, n) -> n > (before[obj] ?: 0) }) { "kill $kill: no new bones in her chamber (${after.values}, ${before.values} before)" }
        var gone = 0
        while (!boss.isVisible) {
            check(gone <= RESPAWN + SLACK) { "kill $kill: not back $gone ticks after her death" }
            advance(ticks = 1)
            gone++
        }
        check(gone >= RESPAWN) { "kill $kill: back after $gone ticks, under $RESPAWN" }
        check(boss.coords == SPAWN) { "kill $kill: back at ${boss.coords}, not her spawn $SPAWN" }
        println("ZILYANA-KILL $kill: $ticks ticks, back after $gone ticks")
    }

    /** Bones on the floor of her chamber, noted or not. */
    private fun GameTestScope.bones(deps: Deps): Map<Obj, Int> =
        // Test players have "Noted combat drops" on (PlayerFeatures.NotedDrops, default on), so NpcDeath places the
        // noted form (focused 52386206269: cert_bones on his tile).
        // A pile that wasn't there before the kill, or one with more in it: noted drops stack, and a drop lasts
        // lootdrop_duration (200 ticks), so kill 1's pile goes while kill 2 is fought (focused 52395257064: 1, 1 before).
        ROOM_X.flatMap { x ->
            ROOM_Z.flatMap { z -> deps.objRepo.findAll(CoordGrid(x, z, SPAWN.level)).filter { objTypes[it].internalName in BONES } }
        }.associateWith { it.count }

    private fun GameTestScope.setUp(deps: Deps): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // Her chamber is multi-combat on the live map; the test map has no areas.
        val zones = HashSet<ZoneKey>()
        for (x in ROOM_X step 8) for (z in ROOM_Z step 8) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        val boss = Npc(npcTypes.values.first { it.internalName == ZILYANA }, SPAWN)
        // A world spawn: she respawns (NpcRepository.add with no end).
        deps.npcRepo.add(boss, Int.MAX_VALUE)
        advance(ticks = 1)
        return boss
    }

    private fun GameTestScope.ready(p: Player, at: CoordGrid) {
        p.placeAt(at)
        p.setBossDifficulty(BossDifficulty.Normal)
        p.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.prayer)) {
            p.setBaseLevel(stat, PLAYER_HP)
            p.setCurrentLevel(stat, PLAYER_HP)
        }
        p.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "abyssal_whip" })
    }

    /** Her attacks at [who], each one hit queued: melee (crush) or magic (her `magic_strike`). */
    private class Seen(private val who: Player) : CombatListener {
        val melee = ArrayList<Int>()
        val magic = ArrayList<Int>()
        val attacks: Int
            get() = melee.size + magic.size

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== who || !hit.isFromNpc) return
            when (hit.type) {
                HitType.Melee -> melee += hit.damage
                HitType.Magic -> magic += hit.damage
                else -> Unit
            }
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun toString(): String =
            "attacks $attacks: melee ${melee.size} (${melee.count { it > 0 }} hit, highest ${melee.maxOrNull()}, " +
                "${melee.sum()} damage), magic ${magic.size} (${magic.count { it > 0 }} hit, " +
                "${magic.filter { it > 0 }.minOrNull()}-${magic.maxOrNull()}, ${magic.sum()} damage)"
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
        const val ZILYANA = "godwars_saradomin_avatar"
        val BONES = setOf("bones", "cert_bones")
        const val ATTACKS = 200
        const val KILLS = 5
        /** Her attack speed (Wiki infobox 2). */
        const val SPEED = 2
        /** Ticks to her first attack, with room to spare. */
        const val WARMUP = 60
        /** Wiki infobox "respawn = 150", from her death's end (spec respawn_ticks). */
        const val RESPAWN = 150
        /** Not sourced: as GraardorFightTest's, the ticks between her hiding and the respawn's showing. */
        const val SLACK = 2
        const val PLAYER_HP = 99
        const val REENGAGE = 4
        const val KILL_TIMEOUT = 1500
        const val DEATH_TICKS = 20
        /** Past isInPvpCombat's 8 ticks from clock 0 (CorporealBeastFightTest waits 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** Her Wiki pin, her south-west tile (spec arena.spawn), on level 0. */
        val SPAWN = CoordGrid(2897, 5269, 0)
        /** West of her (she is 2 by 2). */
        val BESIDE = CoordGrid(2896, 5269, 0)
        /** Beside her: west, east and south, all in her chamber (x 2889-2907, z 5258-5275). */
        val SIDES = listOf(BESIDE, CoordGrid(2899, 5269, 0), CoordGrid(2897, 5268, 0))
        val ROOM_X = 2889..2907
        val ROOM_Z = 5258..5275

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
            )
    }
}
