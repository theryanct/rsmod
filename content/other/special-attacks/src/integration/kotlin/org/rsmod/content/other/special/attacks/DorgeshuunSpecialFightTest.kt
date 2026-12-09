package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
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
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.poison.WeaponPoison
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Backstab in a real fight (the attack op, PvN combat, the spec registry): a fresh target is hit
 * even when accuracy alone can't land (Attack 1 against Defence 500) and 75% energy is spent; before
 * Death to the Dorgeshuun the spec spends nothing and says why.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DorgeshuunSpecialFightTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`backstab hits an unsuspecting target and costs 75 percent`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, dttdDone = true)
            val hpBefore = npc.hitpoints
            // Pin the damage roll (a guaranteed hit can still roll 0): no accuracy roll is made
            // for an unsuspecting target, so the spec's first roll is the damage.
            repeat(8) { random.next = PINNED_DAMAGE }
            player.opNpc2(npc)
            val trace = ArrayList<String>()
            advanceUntil({ trace += "hp=${npc.hitpoints} e=${energy(state)}"; npc.hitpoints < hpBefore }, timeoutTicks = 10) {
                "Backstab never hit (hp ${npc.hitpoints}/$hpBefore, energy ${energy(state)}): $trace"
            }
            random.clearQueued()
            assertEquals(hpBefore - PINNED_DAMAGE, npc.hitpoints, "the pinned damage; per tick: $trace")
            assertEquals(250, energy(state), "100% -> 25%")
            assertEquals(DEFENCE - PINNED_DAMAGE, npc.defenceLvl, "Defence drained by the damage")
        }
    }

    @Test
    fun GameTestState.`a locked backstab spends no energy and says why`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, dttdDone = false)
            player.opNpc2(npc)
            // Captured messages only last a tick (advance clears them): watch each tick.
            val locked = DorgeshuunSpecialAttacks.LOCKED_MESSAGE
            advanceUntil({ locked in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 5) {
                "no locked message (energy ${energy(state)})"
            }
            advance(ticks = 2)
            assertEquals(1000, energy(state), "no energy spent")
        }
    }

    @Test
    fun GameTestState.`a backstab with the poisoned dagger poisons through its hit`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, WeaponPoison::class) { _ ->
            WeaponPoison.forceRoll = true
            try {
                val npc = setUp(state, dttdDone = true, dagger = "dttd_bone_dagger_p")
                val hpBefore = npc.hitpoints
                repeat(8) { random.next = PINNED_DAMAGE }
                player.opNpc2(npc)
                advanceUntil({ npc.hitpoints < hpBefore }, timeoutTicks = 10) { "Backstab never hit" }
                random.clearQueued()
                // The first hit is the spec (energy spent); it poisons like any damaging (p) hit: 4.
                assertEquals(250, energy(state), "the hit was Backstab")
                assertEquals(WeaponPoison.startSeverity(1, melee = true), WeaponPoison.severityOf(npc), "poisoned by Backstab")
            } finally {
                WeaponPoison.forceRoll = false
            }
        }
    }

    private fun GameTestScope.setUp(state: GameTestState, dttdDone: Boolean, dagger: String = "dttd_bone_dagger"): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setFeature(Feature.QuestGates, true)
        player.setBaseLevel(stats.attack, 1)
        player.setCurrentLevel(stats.attack, 1)
        for (stat in listOf(stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == dagger })
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        VarPlayerIntMapSetter.set(
            player,
            state.cacheTypes.varbits.types.values.first { it.internalName == "dttd_main" },
            if (dttdDone) DorgeshuunSpecialAttacks.DTTD_COMPLETE else 0,
        )
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = DEFENCE
        npc.defenceLvl = DEFENCE
        // Base too: hitpoints above base decay back toward it (a man's base is 7).
        npc.baseHitpointsLvl = 100
        npc.hitpoints = 100
        return npc
    }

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
            // Singleton spec registry + weapons (energy loads at SpecialAttackScript startup).
            install(org.rsmod.api.specials.SpecialAttackModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(DorgeshuunSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val DEFENCE = 500
        const val PINNED_DAMAGE = 5

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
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
