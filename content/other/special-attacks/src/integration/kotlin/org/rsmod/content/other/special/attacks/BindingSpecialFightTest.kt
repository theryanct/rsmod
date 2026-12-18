package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.npc.freeze.freezeResistance
import org.rsmod.api.npc.freeze.freezeTicksLeft
import org.rsmod.api.npc.freeze.isFrozen
import org.rsmod.api.npc.freeze.isStunned
import org.rsmod.api.npc.freeze.stun
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.BindingSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.GodswordSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Freeze, stun and unbind specials in a real fight (the attack op, PvN combat, the spec registry;
 * Wiki "Abyssal tentacle", "Zamorak godsword", "Dragon spear", "Blue Moon spear", "Freeze").
 * Rolls are pinned through the test random: [MISS] fails any hit chance below 100%; a run of 1s
 * lands every hit (any chance above 0.01%) for 1 damage, whichever rolls come first.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BindingSpecialFightTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`binding tentacle freezes for 8 ticks even when it misses, and the npc still attacks`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "abyssal_tentacle")
            val hpBefore = npc.hitpoints
            random.next = MISS
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertEquals(FULL - 500, energy(state), "Binding Tentacle costs 50%")
            assertTrue(npc.isFrozen(), "a missed Binding Tentacle still freezes")
            assertTrue(npc.freezeTicksLeft() in 7..8, "8-tick freeze: ${npc.freezeTicksLeft()} left")
            advance(ticks = 1)
            assertEquals(hpBefore, npc.hitpoints, "the pinned miss dealt damage")
            // A freeze only stops walking: the adjacent npc keeps hitting (pinned to land 1).
            random.clearQueued()
            repeat(PINS) { random.next = 1 }
            val playerHp = player.hitpoints
            advanceUntil({ player.hitpoints < playerHp }, timeoutTicks = 8) { "a frozen npc stopped attacking" }
            assertTrue(npc.isFrozen(), "the hit should land inside the freeze")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`binding tentacle does not freeze a freeze-immune npc`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "abyssal_tentacle", npcName = "vampyre_snail")
            assertEquals(100, npc.freezeResistance, "Wiki Category:Monsters immune to freeze")
            random.next = MISS
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertFalse(npc.isFrozen(), "an immune npc was frozen")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`ice cleave does not freeze on a miss`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "zgs")
            random.next = MISS
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertFalse(npc.isFrozen(), "a missed Ice Cleave froze")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`ice cleave freezes for 32 ticks on a hit`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "zgs")
            repeat(PINS) { random.next = 1 }
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertTrue(npc.isFrozen(), "a landed Ice Cleave did not freeze")
            assertTrue(npc.freezeTicksLeft() in 31..32, "32-tick freeze: ${npc.freezeTicksLeft()} left")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`ice cleave on a 33 percent resistant npc freezes 21 ticks`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "zgs", npcName = "muspah")
            assertEquals(33, npc.freezeResistance, "Wiki Freeze: Phantom Muspah 33%")
            repeat(PINS) { random.next = 1 }
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertTrue(npc.freezeTicksLeft() in 20..21) {
                "32 * 67% = 21 ticks: ${npc.freezeTicksLeft()} left (frozenUntil=${npc.frozenUntil} " +
                    "immune=${npc.freezeImmuneUntil} clock=${npc.currentMapClock} hp=${npc.hitpoints} " +
                    "pending=${random.pending} type=${npc.visType.internalName})"
            }
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`shove stuns for 5 ticks and deals no damage`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "dragon_spear")
            val hpBefore = npc.hitpoints
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertEquals(FULL - 250, energy(state), "Shove costs 25%")
            assertTrue(npc.isStunned(), "Shove did not stun")
            assertTrue(npc.stunnedUntil - npc.currentMapClock in 4..5, "5-tick stun")
            // Shove deals no damage, and the next attack waits 5 ticks.
            advance(ticks = 1)
            assertEquals(hpBefore, npc.hitpoints, "Shove dealt damage")
        }
    }

    @Test
    fun GameTestState.`a stunned npc in a fight stops attacking until the stun ends`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "dragon_spear")
            varp(state, "sa_attack", 0)
            // Every roll lands for 1. Fight until the npc has hit the player: it is attacking.
            repeat(PINS) { random.next = 1 }
            val startHp = player.hitpoints
            player.opNpc2(npc)
            advanceUntil({ player.hitpoints < startHp }, timeoutTicks = 20) { "the npc never fought back" }
            // Longer than any attack delay up to 9 ticks: without the stun it would hit again.
            check(npc.stun(STUN_PROBE_TICKS)) { "stun refused" }
            val stunnedHp = player.hitpoints
            // The npc is stunned through tick 9; on tick 10 the stun has ended and it may hit.
            repeat(STUN_PROBE_TICKS - 1) {
                advance(ticks = 1)
                assertTrue(npc.isStunned(), "stun ended early (tick ${it + 1})")
                assertEquals(stunnedHp, player.hitpoints, "a stunned npc hit the player (tick ${it + 1})")
            }
            advance(ticks = 1)
            assertFalse(npc.isStunned())
            advanceUntil({ player.hitpoints < stunnedHp }, timeoutTicks = 10) { "the npc never attacked after the stun" }
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`shove on a large npc is refused with the too-large message and costs nothing`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "zamorak_spear", npcName = "icegiant")
            check(npc.size > 1) { "ice giant size ${npc.size}" }
            player.opNpc2(npc)
            val message = BindingSpecialAttacks.TOO_LARGE_MESSAGE
            advanceUntil({ message in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 6) {
                "no too-large message (energy ${energy(state)})"
            }
            assertEquals(FULL, energy(state), "no energy spent")
            assertFalse(npc.isStunned())
        }
    }

    @Test
    fun GameTestState.`shove does not stack on a stunned npc`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "zamorak_hasta")
            npc.stunnedUntil = Int.MAX_VALUE
            player.opNpc2(npc)
            advance(ticks = 6)
            assertEquals(FULL, energy(state), "a shove on a stunned npc spent energy")
        }
    }

    @Test
    fun GameTestState.`break shackles ends the binding, scales with it and gives strength xp`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "frostmoon_spear", blueMoonSet = true)
            // Lunge (Controlled): a normal hit would share xp over Attack, Strength and Defence.
            varp(state, "com_mode", 0)
            npc.currentMapClock = player.currentMapClock
            check(npc.freeze(ticks = 32)) { "setup freeze refused" }
            repeat(PINS) { random.next = 1 }
            player.opNpc2(npc)
            advanceUntil({ energy(state) < FULL }, timeoutTicks = 10) { "the special never fired" }
            assertEquals(FULL - 500, energy(state), "Break Shackles costs 50%")
            assertFalse(npc.isFrozen(), "the binding was not removed")
            assertTrue(player.statMap.getXP(stats.strength) > strengthXp) {
                "no Strength xp: str ${player.statMap.getXP(stats.strength)} vs $strengthXp, def " +
                    "${player.statMap.getXP(stats.defence)} vs $defenceXp, hp ${npc.hitpoints}, pending=${random.pending}"
            }
            assertEquals(defenceXp, player.statMap.getXP(stats.defence), "Defence xp from Break Shackles")
            assertEquals(attackXp, player.statMap.getXP(stats.attack), "Attack xp from Break Shackles")
            random.clearQueued()
        }
    }

    @Test
    fun GameTestState.`break shackles without the blue moon set does nothing`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, weapon = "frostmoon_spear", blueMoonSet = false)
            npc.currentMapClock = player.currentMapClock
            check(npc.freeze(ticks = 32)) { "setup freeze refused" }
            player.opNpc2(npc)
            advance(ticks = 6)
            assertEquals(FULL, energy(state), "spent energy without the set")
            assertTrue(npc.isFrozen(), "unbound without the set")
        }
    }

    @Test
    fun `break shackles adds 1_5 percent per tick, damage capped at 112_5 percent`() {
        val bonus = BindingSpecialAttacks.BREAK_SHACKLES
        assertEquals(1.0, bonus.accuracy(0))
        assertEquals(1.48, bonus.accuracy(32), 1e-9)
        assertEquals(1.48, bonus.damage(32), 1e-9)
        assertEquals(2.125, bonus.damage(75), 1e-9)
        assertEquals(2.125, bonus.damage(100), 1e-9)
        assertEquals(2.5, bonus.accuracy(100), 1e-9)
        val lms = BindingSpecialAttacks.BREAK_SHACKLES_LMS
        assertEquals(1.32, lms.accuracy(32), 1e-9)
        assertEquals(2.0, lms.damage(100), 1e-9)
    }

    private var strengthXp = 0
    private var defenceXp = 0
    private var attackXp = 0

    private fun GameTestScope.setUp(
        state: GameTestState,
        weapon: String,
        npcName: String = "man",
        blueMoonSet: Boolean = false,
    ): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(state, weapon))
        if (blueMoonSet) {
            player.worn[Wearpos.Hat.slot] = InvObj(obj(state, "frost_moon_helm"))
            player.worn[Wearpos.Torso.slot] = InvObj(obj(state, "frost_moon_chestplate"))
            player.worn[Wearpos.Legs.slot] = InvObj(obj(state, "frost_moon_tassets"))
        }
        varp(state, "sa_energy", FULL)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        strengthXp = player.statMap.getXP(stats.strength)
        defenceXp = player.statMap.getXP(stats.defence)
        attackXp = player.statMap.getXP(stats.attack)
        val type = state.cacheTypes.npcs.values.first { it.internalName == npcName }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        // Combat xp at 1x (AiSpawnScript, which sets it from the type, is not loaded here).
        npc.combatXpMultiplier = 1000
        return npc
    }

    private fun obj(state: GameTestState, name: String) = state.cacheTypes.objs.values.first { it.internalName == name }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            val maps = Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
            maps.addBinding().to(BindingSpecialAttacks::class.java)
            maps.addBinding().to(GodswordSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val FULL = 1000
        const val MISS = 9999
        const val PINS = 40
        const val STUN_PROBE_TICKS = 10

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.combat.scripts.NvPCombatScript"),
                script("org.rsmod.api.combat.scripts.NpcRetaliateScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
