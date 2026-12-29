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
import org.rsmod.api.player.stat.prayerLvl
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
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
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
 * K'ril Tsutsaroth (specs/kril_tsutsaroth.toml) in his chamber, with the real combat scripts and the boss engine, in the
 * chamber's coordinates on an empty test map, one player beside him (he is kept from dying). Wiki "K'ril Tsutsaroth":
 * "2/3 for melee and 1/3 for magic", the special "an incidence of 2/27 in total", "35-49 inclusive", "draining half of
 * the player's current prayer points, rounded down" (Mod Ash, cited); "K'ril Tsutsaroth/Strategies": only "if his
 * target is using Protect from Melee", "always dealing 35-49".
 *
 * His bodyguards and his reset with them are GodWarsSharedKeysTest's keys; his kills and respawn are GraardorFightTest's
 * for the same arena keys.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KrilFightTest {
    class Deps @Inject constructor(val index: AreaIndex, val npcRepo: NpcRepository, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`three players kill him three times, and each time he drops infernal ashes and comes back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            val others = SIDES.drop(1).map { at -> registerPlayer(at).also { ready(it, at) } }
            val fighters = listOf(player) + others
            advance(ticks = CLOCK_WARMUP)
            // Wiki "K'ril Tsutsaroth" drops: Infernal ashes, "Always"; infobox respawn 150.
            repeat(KILLS) { kill ->
                println("KRIL-" + with(GodWarsKills) { killOnce(deps.objRepo, boss, fighters, kill + 1, SPAWN, ROOM_X, ROOM_Z, "infernal_ashes", RESPAWN) })
            }
        }

    @Test
    fun GameTestState.`against Protect from Melee one attack in about thirteen is his smash, through the prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val seen = fight(deps, protect = true, attacks = PRAYED_ATTACKS)
            // 2/27 of 405: 30 expected; 12-55 is over four standard deviations (5.3) each way.
            check(seen.smashes.size in 12..55) { "${seen.smashes.size} smashes in ${seen.attacks} attacks: $seen" }
            check(seen.smashes.all { it in 35..49 }) { "a smash out of 35-49: ${seen.smashes}" }
            // From 80 prayer points: half drained (40); his Protect from Melee may take one more in that tick.
            check(seen.prayerAfterSmash.all { it in 39..40 }) { "prayer after a smash, from 80: ${seen.prayerAfterSmash}" }
            // 1/3 of 405: 135 expected; 100-170 is over four standard deviations (9.5) each way.
            check(seen.magic in 100..170) { "${seen.magic} magic attacks in ${seen.attacks}: $seen" }
        }

    @Test
    fun GameTestState.`without Protect from Melee he never smashes, and two attacks in three are melee`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val seen = fight(deps, protect = false, attacks = PLAIN_ATTACKS)
            check(seen.smashes.isEmpty()) { "smashes without the prayer: ${seen.smashes}" }
            // 1/3 of 270: 90 expected; 60-120 is over three and a half standard deviations (7.7) each way.
            check(seen.magic in 60..120) { "${seen.magic} magic attacks in ${seen.attacks}: $seen" }
        }

    /** One player beside him, hitpoints and 80 prayer points back each tick, until he has attacked [attacks] times. */
    private fun GameTestScope.fight(deps: Deps, protect: Boolean, attacks: Int): Seen {
        val boss = setUp(deps)
        val seen = Seen(player)
        val previous = CombatHooks.listener
        CombatHooks.listener = seen
        try {
            var ticks = 0
            while (seen.attacks < attacks) {
                check(ticks < attacks * SPEED + WARMUP) { "only ${seen.attacks} attacks in $ticks ticks: $seen" }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                player.setCurrentLevel(stats.prayer, PRAYER)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, if (protect) 1 else 0)
                boss.hitpoints = boss.baseHitpointsLvl
                if (ticks % REENGAGE == 0) player.opNpc2(boss)
                val smashes = seen.smashTicks
                advance(ticks = 1)
                ticks++
                if (seen.smashTicks > smashes) seen.prayerAfterSmash += player.prayerLvl
            }
        } finally {
            CombatHooks.listener = previous
        }
        return seen
    }

    private fun GameTestScope.setUp(deps: Deps): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // His chamber is multi-combat on the live map; the test map has no areas.
        val zones = HashSet<ZoneKey>()
        for (x in ROOM_X step 8) for (z in ROOM_Z step 8) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        ready(player, BESIDE)
        // Past the fresh clock's 8 ticks in which a player counts as in combat (as the other boss fight tests wait).
        advance(ticks = CLOCK_WARMUP)
        val boss = Npc(npcTypes.values.first { it.internalName == KRIL }, SPAWN)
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

    /** His attacks at [who]: each is one hit queued; the smash and the magic are his specials (`smash`, `shock_wave`). */
    private class Seen(private val who: Player) : CombatListener {
        var attacks = 0
        var magic = 0
        var smashTicks = 0
        val smashes = ArrayList<Int>()
        val prayerAfterSmash = ArrayList<Int>()
        private var smashing = false

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            // His attacks only: a poison hit (typeless) is none.
            if (target !== who || !hit.isFromNpc || (hit.type != HitType.Melee && hit.type != HitType.Magic)) return
            attacks++
            if (hit.type == HitType.Magic) magic++
            if (smashing && hit.type == HitType.Melee) {
                smashes += hit.damage
                smashing = false
            }
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            if (name == "$KRIL_SPEC:smash") {
                smashing = true
                smashTicks++
            }
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun toString(): String = "attacks $attacks, magic $magic, smashes $smashes, prayer after them $prayerAfterSmash"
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
        const val KRIL = "godwars_zamorak_avatar"
        const val KRIL_SPEC = "kril_tsutsaroth"
        const val PRAYED_ATTACKS = 405
        const val PLAIN_ATTACKS = 270
        /** His attack speed (Wiki infobox 6). */
        const val SPEED = 6
        /** Ticks to his first attack, with room to spare. */
        const val WARMUP = 60
        const val PLAYER_HP = 99
        const val PRAYER = 80
        const val REENGAGE = 4
        /** Past isInPvpCombat's 8 ticks from clock 0 (CorporealBeastFightTest waits 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** His Wiki pin, his south-west tile (spec arena.spawn), on level 2. */
        val SPAWN = CoordGrid(2925, 5322, 2)
        /** West of him (he is 5 by 5), in his chamber (x 2918-2936, z 5318-5331). */
        val BESIDE = CoordGrid(2924, 5324, 2)
        /** Beside him: west ([BESIDE]), east and south, in his chamber. */
        val SIDES = listOf(BESIDE, CoordGrid(2930, 5324, 2), CoordGrid(2927, 5321, 2))
        const val KILLS = 3
        /** Wiki infobox "respawn = 150", from his death's end (spec respawn_ticks). */
        const val RESPAWN = 150
        val ROOM_X = 2918..2936
        val ROOM_Z = 5318..5331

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
