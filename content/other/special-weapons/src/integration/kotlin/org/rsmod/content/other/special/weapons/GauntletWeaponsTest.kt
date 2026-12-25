package org.rsmod.content.other.special.weapons

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Gauntlet's weapons (GauntletWeapons) in a real fight: PvN combat with the weapon registry, every attack seen
 * through the CombatHooks listener.
 * - Wiki "Crystal staff (basic)", "(attuned)", "(perfected)" (and their corrupted twins, the same objs here): "a max hit
 *   of 23 / 31 / 39, regardless of level", "4 ticks (2.4s)"; no runes.
 * - Wiki "Crystal bow (perfected)": speed 5 (its first style), no ammunition.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GauntletWeaponsTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`each staff rolls its own max hit at any magic level`() {
        val state = this
        for ((staff, expected) in STAVES) {
            val maxes =
                MAGIC_LEVELS.map { level ->
                    var max = -1
                    runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                        val npc = setUp(state, staff, stats.magic, level)
                        val log = fight(npc) { it.maxHits.isNotEmpty() }
                        max = log.maxHits.first()
                        assertTrue(log.maxHits.all { it == max }, "$staff at Magic $level: every cast the same max ${log.maxHits}")
                    }
                    max
                }
            assertEquals(MAGIC_LEVELS.map { expected }, maxes, "$staff max hit at Magic $MAGIC_LEVELS")
        }
    }

    @Test
    fun GameTestState.`two staff casts are four ticks apart and use no runes`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val (staff, _) = STAVES.last()
            val npc = setUp(state, staff, stats.magic, 99)
            val runes = RUNES.map { obj(state, it) }
            runes.forEachIndexed { slot, type -> player.inv[slot] = InvObj(type, count = 100) }
            val log = fight(npc) { it.attackClocks.size >= 2 }
            val (first, second) = log.attackClocks
            assertEquals(STAFF_SPEED, second - first, "ticks between casts ${log.attackClocks}")
            assertTrue(log.delays.all { it == STAFF_SPEED }, "every attack delay is $STAFF_SPEED: ${log.delays}")
            assertTrue(log.queued.isNotEmpty(), "the casts queued hits on him")
            for (type in runes) {
                val left = player.inv.objs.filterNotNull().filter { it.id == type.id }.sumOf { it.count }
                assertEquals(100, left, "${type.internalName} left")
            }
        }
    }

    @Test
    fun GameTestState.`the bow with an empty quiver hurts him five ticks between shots`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, BOW, stats.ranged, 99)
            assertEquals(null, player.worn[Wearpos.Quiver.slot], "the quiver is empty")
            val start = npc.hitpoints
            val log = fight(npc) { it.attackClocks.size >= 2 && npc.hitpoints < start }
            val (first, second) = log.attackClocks
            assertEquals(BOW_SPEED, second - first, "ticks between shots ${log.attackClocks}")
            assertTrue(log.delays.all { it == BOW_SPEED }, "every attack delay is $BOW_SPEED: ${log.delays}")
            assertTrue(npc.hitpoints < start, "the bow hurt him: ${npc.hitpoints} of $start")
        }
    }

    /** Attacks [npc] and ticks until [done] holds (or [MAX_TICKS] pass, which fails). */
    private fun GameTestScope.fight(npc: Npc, done: (FightLog) -> Boolean): FightLog {
        val log = FightLog(npc)
        val previous = CombatHooks.listener
        CombatHooks.listener = log
        try {
            player.opNpc2(npc)
            var ticks = 0
            while (!done(log)) {
                check(ticks++ < MAX_TICKS) { "not done in $MAX_TICKS ticks: $log" }
                player.setCurrentLevel(stats.hitpoints, 99)
                advance(ticks = 1)
            }
        } finally {
            CombatHooks.listener = previous
        }
        return log
    }

    private fun GameTestScope.setUp(state: GameTestState, weapon: String, stat: StatType, level: Int): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (s in listOf(stats.hitpoints, stats.defence, stat)) {
            player.setBaseLevel(s, if (s == stat) level else 99)
            player.setCurrentLevel(s, if (s == stat) level else 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(state, weapon))
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size - 2, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = 1
        npc.defenceLvl = 1
        npc.baseHitpointsLvl = NPC_HP
        npc.hitpoints = NPC_HP
        npc.regenClock = Int.MAX_VALUE
        return npc
    }

    private fun obj(state: GameTestState, name: String) = state.cacheTypes.objs.values.first { it.internalName == name }

    /** What one fight showed: the player's attack delays (and the clock each was set on), max hits, queued hits. */
    private class FightLog(private val target: Npc) : CombatListener {
        val delays = ArrayList<Int>()
        val attackClocks = ArrayList<Int>()
        val maxHits = ArrayList<Int>()
        val queued = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === this.target) queued += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            if (source is Player && target === this.target) maxHits += max
        }

        override fun attackDelay(player: Player, cycles: Int) {
            delays += cycles
            // PvN sets the weapon's default first, the staff its own after: one attack, one clock.
            if (attackClocks.lastOrNull() != player.currentMapClock) attackClocks += player.currentMapClock
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit

        override fun toString(): String = "delays=$delays clocks=$attackClocks maxHits=$maxHits queued=$queued"
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            install(WeaponModule())
            Multibinder.newSetBinder(binder(), WeaponMap::class.java).addBinding().to(GauntletWeapons::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val NPC_HP = 5000
        const val MAX_TICKS = 60
        /** Wiki: "4 ticks (2.4s)" for each staff. */
        const val STAFF_SPEED = 4
        /** Wiki "Crystal bow (perfected)": speed = 5. */
        const val BOW_SPEED = 5
        const val BOW = "gauntlet_ranged_t3"
        /** Wiki: "a max hit of 23 / 31 / 39, regardless of level" (basic, attuned, perfected). */
        val STAVES = listOf("gauntlet_magic_t1" to 23, "gauntlet_magic_t2" to 31, "gauntlet_magic_t3" to 39)
        val MAGIC_LEVELS = listOf(50, 99)
        val RUNES = listOf("airrune", "mindrune")

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                script("org.rsmod.api.weapons.scripts.WeaponScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
