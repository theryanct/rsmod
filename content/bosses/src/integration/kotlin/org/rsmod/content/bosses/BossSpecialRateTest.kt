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
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.fightcaves.FightCavesScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * rsmod-backlog#17 ("boss specials fire far too often"): seeded frequency tests for the bosses whose
 * special rate was changed to its Wiki value. Each runs the real combat scripts for hundreds of
 * attacks (the test injector's GameRandom is seeded) and counts attacks and specials through
 * [CombatHooks] (no test PluginScript). The Chaos Fanatic and Chaos Elemental rates were fixed in
 * #187 (92cf3a0ee) and are covered by their own fight tests.
 *
 * Wiki sources are the cached pages in ~/code/wiki-cache (no revision id kept there):
 * - "Torag the Corrupted" / "Karil the Tainted": "a 25% chance per [[successful hit]]". Main rolled
 *   on every attack, misses included (no `needs_damage`).
 * - "King Black Dragon/Strategies" (Mod Ash 4-5 Sep 2023): in melee range 1/3 melee, 1/3 fire, 1/3
 *   one of the three specials (each 1/9); a special's effect "50% chance upon a successful hit",
 *   "1 in 8" against antifire shields or Protect from Magic. Main: melee 2/3, fire 1/12, each
 *   special 1/12, the effect on every damaging special.
 * - "Tz-Kih" (cited in FightCavesScript, not cached): a prayer point per attack. Main drained one
 *   per tick in reach (the attack chooser runs every tick).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossSpecialRateTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`Torag's corruption is 25 percent per successful hit, never on a miss (main rolled 25 percent of all attacks)`() =
        barrowsRate("barrows_torag", "barrows_torag:corruption")

    @Test
    fun GameTestState.`Karil's tainted shot is 25 percent per successful hit, never on a miss (main rolled 25 percent of all attacks)`() =
        barrowsRate("barrows_karil", "barrows_karil:tainted_shot")

    /**
     * Wiki: 1/3 melee, 1/3 fire, 1/9 each special in melee range; an unprotected player's special
     * effect lands 1 in 2 per damaging special.
     */
    @Test
    fun GameTestState.`KBD in melee range is a third melee, a third fire, a ninth each special (main melee 2 in 3, fire 1 in 12)`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp("king_dragon", adjacent = true)
            val rec = Recorder(boss)
            fight(boss, rec, deps, KBD_ATTACKS)
            val melee = rec.count("acc:melee")
            val breaths = rec.events.filter { it.startsWith("special:king_black_dragon:") }
            val fire = breaths.count { it.startsWith("special:king_black_dragon:fire") }
            val each = SPECIALS.associateWith { s -> breaths.count { it.startsWith("special:king_black_dragon:$s") } }
            val effects = breaths.count { it.endsWith("effect=true") }
            val specials = each.values.sum()
            val attacks = melee + breaths.size
            fun summary() = "attacks=$attacks melee=$melee fire=$fire specials=$each effects=$effects; ${state(boss)}"
            assertTrue(attacks >= KBD_ATTACKS) { "too few attacks; ${summary()}" }
            val meleeShare = melee.toDouble() / attacks
            assertTrue(meleeShare in 0.27..0.40) {
                "melee share $meleeShare (Wiki 1/3; main 2/3); ${summary()}"
            }
            val fireShare = fire.toDouble() / breaths.size
            assertTrue(fireShare in 0.41..0.59) {
                "fire share of breaths $fireShare (Wiki 1/2; main 1/4); ${summary()}"
            }
            for ((name, n) in each) {
                val share = n.toDouble() / attacks
                assertTrue(share in 0.068..0.156) { "$name share $share (Wiki 1/9; main 1/12); ${summary()}" }
            }
            val effectShare = effects.toDouble() / specials
            assertTrue(effectShare in 0.35..0.64) {
                "unprotected effect share $effectShare (Wiki 1/2; main every damaging special); ${summary()}"
            }
        }

    /** Wiki: Protect from Magic cuts a special's effect to 1 in 8. */
    @Test
    fun GameTestState.`KBD special effects land 1 in 8 through Protect from Magic (main on every damaging special)`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp("king_dragon", adjacent = true)
            val rec = Recorder(boss)
            // Held on every tick: prayer drain must not switch it off mid-run.
            fight(boss, rec, deps, KBD_ATTACKS, beforeTick = {
                player.setCurrentLevel(stats.prayer, MAX_LEVEL)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            })
            val specials = rec.events.filter { e -> SPECIALS.any { e.startsWith("special:king_black_dragon:$it") } }
            val effects = specials.count { it.endsWith("effect=true") }
            val share = effects.toDouble() / specials.size.coerceAtLeast(1)
            assertTrue(specials.size >= MIN_SPECIALS) { "only ${specials.size} specials; ${rec.events.size} events" }
            assertTrue(share in 0.04..0.21) {
                "protected effect share $share over ${specials.size} specials (Wiki 1/8; main every damaging special)"
            }
        }

    /**
     * Wiki "Tz-Kih" (as cited in FightCavesScript; the page is not in the wiki cache): each attack
     * drains a prayer point. Main drained in the attack chooser, which runs every tick in reach.
     */
    @Test
    fun GameTestState.`Tz-Kih drains one prayer point per attack (main one per tick in reach, about 4 per attack)`() =
        runInjectedGameTest(Deps::class, FightModule, *KIH_SCRIPTS) { deps ->
            val boss = setUp(KIH, adjacent = true)
            val rec = Recorder(boss)
            var drained = 0
            fight(
                boss,
                rec,
                deps,
                KIH_ATTACKS,
                beforeTick = { player.setCurrentLevel(stats.prayer, MAX_LEVEL) },
                afterTick = { drained += MAX_LEVEL - player.prayerLvl },
            )
            val attacks = rec.count("acc:")
            assertTrue(attacks >= KIH_ATTACKS) { "too few attacks ($attacks); ${state(boss)}" }
            assertTrue(drained == attacks) {
                "drained $drained prayer over $attacks attacks (Wiki 1 per attack; main ~4 per attack); ${state(boss)}"
            }
        }

    private fun GameTestState.barrowsRate(npc: String, special: String) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(npc, adjacent = npc == "barrows_torag")
            val rec = Recorder(boss)
            BossSpecEngine.fired.clear()
            fight(boss, rec, deps, BARROWS_ATTACKS)
            var lastHit: Boolean? = null
            var hits = 0
            var misses = 0
            var fired = 0
            var afterMiss = 0
            for (e in rec.events) {
                when {
                    e.startsWith("acc:") -> {
                        val hit = e.endsWith(":hit")
                        lastHit = hit
                        if (hit) hits++ else misses++
                    }
                    e == "special:$special" -> {
                        fired++
                        if (lastHit == false) afterMiss++
                    }
                }
            }
            fun summary() = "attacks=${hits + misses} hits=$hits misses=$misses fired=$fired afterMiss=$afterMiss; ${state(boss)}"
            assertTrue(hits + misses >= BARROWS_ATTACKS) { "too few attacks; ${summary()}" }
            assertTrue(misses >= MIN_MISSES) { "too few misses to tell; ${summary()}" }
            assertTrue(afterMiss == 0) {
                "$special fired after $afterMiss misses (Wiki: per successful hit; main rolled 25% of all attacks); ${summary()}"
            }
            val share = fired.toDouble() / hits
            assertTrue(share in 0.13..0.36) { "$special per successful hit $share (Wiki 0.25); ${summary()}" }
        }

    /**
     * Runs the fight until [attacks] boss attacks were recorded, keeping both alive. [beforeTick]
     * runs before each tick (e.g. to hold a prayer on), [afterTick] after it.
     */
    private fun GameTestScope.fight(
        boss: Npc,
        rec: Recorder,
        deps: Deps,
        attacks: Int,
        beforeTick: () -> Unit = {},
        afterTick: () -> Unit = {},
    ) {
        CombatHooks.listener = rec
        try {
            var tick = 0
            while (rec.attacks() < attacks && tick < attacks * MAX_TICKS_PER_ATTACK) {
                if (tick % REENGAGE == 0) boss.opPlayer2(player, deps.ai)
                beforeTick()
                advance(ticks = 1)
                tick++
                afterTick()
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                boss.hitpoints = boss.baseHitpointsLvl
            }
        } finally {
            CombatHooks.listener = null
        }
    }

    /** Boss attacks (accuracy rolls and KBD breaths) and specials, in order. */
    private class Recorder(private val boss: Npc) : CombatListener {
        val events = ArrayList<String>()

        fun count(prefix: String): Int = events.count { it.startsWith(prefix) }

        fun attacks(): Int = count("acc:") + count("special:king_black_dragon:")

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) = Unit

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            if (source === boss) events += "acc:$style:${if (success) "hit" else "miss"}"
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            if (source !== boss) return
            events += if ("effect" in trigger) "special:$name:effect=${trigger["effect"]}" else "special:$name"
        }
    }

    private fun GameTestScope.setUp(npc: String, adjacent: Boolean): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        // High Defence so a good share of attacks miss (the Barrows rates are per successful hit).
        player.setBaseLevel(stats.defence, MAX_LEVEL)
        player.setCurrentLevel(stats.defence, MAX_LEVEL)
        // Base prayer 99 too, so a topped-up prayer is not a boost that decays back.
        player.setBaseLevel(stats.prayer, MAX_LEVEL)
        player.setCurrentLevel(stats.prayer, MAX_LEVEL)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == npc }
        val gap = if (adjacent) 0 else GAP
        val boss = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player at ${player.coords}; boss ${boss.type.internalName} at ${boss.coords}"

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
        const val PLAYER_HP = 99
        const val MAX_LEVEL = 99
        const val GAP = 3
        const val REENGAGE = 20
        const val MAX_TICKS_PER_ATTACK = 10
        const val BARROWS_ATTACKS = 400
        const val KBD_ATTACKS = 600
        const val MIN_MISSES = 40
        const val MIN_SPECIALS = 120
        val SPECIALS = listOf("toxic", "ice", "shock")
        const val KIH = "tzhaar_fightcave_swarm_1a"
        const val KIH_ATTACKS = 60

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
            )

        /** Tz-Kih's prayer drain lives in the Fight Cave script. */
        val KIH_SCRIPTS: Array<KClass<out PluginScript>> = SCRIPTS + PlayerDeathScript::class + FightCavesScript::class
    }
}
