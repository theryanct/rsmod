package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.DragonLongswordSpecialAttack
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
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Backlog #1226 for a special attack: the Dragon longsword's Cleave pays xp on the damage its
 * queued hit deals after the target's hit modifiers (Wiki "Combat": "4 experience per damage in
 * ranged and melee combat styles"; "1.33 experience per damage done" in Hitpoints). Every roll is
 * pinned to [ROLL]; the man's flat armour either absorbs the whole hit or takes [ARMOUR] off it.
 * Fine xp is xp x 10, floored per stat.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpecialAttackXpTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`a dragon longsword special flat armour absorbs gives no xp`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, flatArmour = ROLL + 10)
            val (queued, gained) = firstSpec(state, npc)
            assertEquals(listOf(0), queued, "the rolled $ROLL absorbed")
            assertEquals(xp(), gained, "fine xp for an absorbed Cleave")
        }
    }

    @Test
    fun GameTestState.`a dragon longsword special cut by flat armour gives xp for the damage dealt`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, flatArmour = ARMOUR)
            val (queued, gained) = firstSpec(state, npc)
            assertEquals(listOf(ROLL - ARMOUR), queued, "the rolled $ROLL less $ARMOUR flat armour")
            // Accurate (Chop, the first style): Attack 4/dmg = 120 fine; Hitpoints 3 x 1.33 = 39.9 -> 39.
            assertEquals(xp(attack = 120, hitpoints = 39), gained, "fine xp for ${ROLL - ARMOUR} damage")
        }
    }

    /** Attacks [npc] with the special on and ticks until the first hit is queued on it. */
    private fun GameTestScope.firstSpec(state: GameTestState, npc: Npc): Pair<List<Int>, Map<String, Int>> {
        val before = fineXp()
        val log = HitLog(npc)
        val previous = CombatHooks.listener
        CombatHooks.listener = log
        try {
            repeat(PINS) { random.next = ROLL }
            player.opNpc2(npc)
            var ticks = 0
            while (log.queued.isEmpty() && ticks++ < MAX_TICKS) advance(ticks = 1)
        } finally {
            CombatHooks.listener = previous
            random.clearQueued()
        }
        assertEquals(750, energy(state), "the first hit was Cleave (25% spent)")
        val after = fineXp()
        return log.queued.toList() to after.mapValues { (name, fine) -> fine - before.getValue(name) }
    }

    private fun GameTestScope.setUp(state: GameTestState, flatArmour: Int): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == "dragon_longsword" })
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = NPC_HP
        npc.hitpoints = NPC_HP
        npc.regenClock = Int.MAX_VALUE
        // AiSpawnScript (not loaded here) sets this at spawn; pinned so xp is damage-only.
        npc.combatXpMultiplier = 1000
        npc.vars[varns.flat_armour] = flatArmour
        return npc
    }

    private fun GameTestScope.fineXp(): Map<String, Int> =
        mapOf(
            "attack" to player.statMap.getFineXP(stats.attack),
            "strength" to player.statMap.getFineXP(stats.strength),
            "defence" to player.statMap.getFineXP(stats.defence),
            "hitpoints" to player.statMap.getFineXP(stats.hitpoints),
        )

    private fun xp(attack: Int = 0, hitpoints: Int = 0): Map<String, Int> =
        mapOf("attack" to attack, "strength" to 0, "defence" to 0, "hitpoints" to hitpoints)

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    /** Hits queued on [target], after its hit modifiers. */
    private class HitLog(private val target: Npc) : CombatListener {
        val queued = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === this.target) queued += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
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
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(DragonLongswordSpecialAttack::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)

        /** Every roll: accuracy lands (hit chance > 5 / 10000) and Cleave rolls 5. */
        const val ROLL = 5
        const val ARMOUR = 2
        const val NPC_HP = 500
        const val PINS = 32
        const val MAX_TICKS = 10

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
