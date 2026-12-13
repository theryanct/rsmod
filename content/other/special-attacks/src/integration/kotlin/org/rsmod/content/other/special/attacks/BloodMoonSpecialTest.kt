package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.BloodMoonMeleeSpecialAttacks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * BloodMoonMeleeSpecialAttacks: the Wiki's numbers pinned without a fight, then each special in a
 * real fight (hits counted through the CombatHooks listener): Brutal Swing queues one hit and spends
 * 50%; Blood Infusion needs the blood moon set, costs the wielder 25% of their Hitpoints, queues two
 * hits one tick apart and spends 25%.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BloodMoonSpecialTest {
    class Deps @Inject constructor()

    @Test
    fun `brutal swing deals 70-110 percent up to 130-170 percent by rolls landed`() {
        assertNull(BloodMoonMeleeSpecialAttacks.brutalSwingRange(100, 0))
        assertEquals(70..110, BloodMoonMeleeSpecialAttacks.brutalSwingRange(100, 1))
        assertEquals(90..130, BloodMoonMeleeSpecialAttacks.brutalSwingRange(100, 2))
        assertEquals(110..150, BloodMoonMeleeSpecialAttacks.brutalSwingRange(100, 3))
        assertEquals(130..170, BloodMoonMeleeSpecialAttacks.brutalSwingRange(100, 4))
    }

    @Test
    fun `blood infusion splits the boosted max and costs a quarter of current hitpoints`() {
        // The Wiki's examples: 41 splits 20 + 21; a 38 max becomes floor(38 x 1.25) = 47, 23 + 24.
        assertEquals(20 to 21, BloodMoonMeleeSpecialAttacks.macuahuitlSplit(41))
        assertEquals(23 to 24, BloodMoonMeleeSpecialAttacks.macuahuitlSplit(47))
        assertEquals(24, BloodMoonMeleeSpecialAttacks.bloodInfusionCost(99))
        assertEquals(0, BloodMoonMeleeSpecialAttacks.bloodInfusionCost(3))
        assertEquals(1, BloodMoonMeleeSpecialAttacks.bloodInfusionCost(4))
    }

    @Test
    fun GameTestState.`brutal swing fires one hit for its cache energy`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "crimson_kisten")
            val hits = recordHits { fireSpecial(state, npc, "crimson_kisten", 500) }
            assertEquals(1, hits[npc]?.size ?: 0, "hits on the target")
        }
    }

    @Test
    fun GameTestState.`blood infusion needs the blood moon set`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "dual_macuahuitl")
            val hits =
                recordHits {
                    player.opNpc2(npc)
                    advance(ticks = 5)
                }
            assertEquals(1000, energy(state), "no energy spent without the set")
            assertEquals(0, hits[npc]?.size ?: 0, "no hit on the target (no fall-through to a normal attack)")
            assertEquals(0, hits[player]?.size ?: 0, "no Hitpoints cost")
            assertEquals(99, player.stat(stats.hitpoints), "Hitpoints unchanged")
        }
    }

    @Test
    fun GameTestState.`blood infusion costs hitpoints and hits twice a tick apart`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val npc = setUp(state, "dual_macuahuitl")
            for ((slot, name) in SET) player.worn[slot.slot] = InvObj(obj(state, name))
            val hits = recordHits { fireSpecial(state, npc, "dual_macuahuitl", 250) }
            assertEquals(listOf(1, 2), hits[npc].orEmpty().map { it.second }, "hit delays on the target")
            val self = hits[player].orEmpty().map { it.first }.filter { it.type == HitType.Typeless }
            assertEquals(listOf(24), self.map { it.damage }, "25% of 99 Hitpoints")
        }
    }

    /** Attacks [npc] with the special armed; asserts it fired and spent [cost] (the cache's). */
    private fun GameTestScope.fireSpecial(state: GameTestState, npc: Npc, weapon: String, cost: Int) {
        val energyEnum = state.cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        assertEquals(cost, energyEnum.primitiveMap[obj(state, weapon).id] as? Int, "$weapon cache energy")
        player.opNpc2(npc)
        advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "$weapon: no special fired" }
        assertEquals(1000 - cost, energy(state), "$weapon: energy spent")
    }

    private fun obj(state: GameTestState, name: String) = state.cacheTypes.objs.values.first { it.internalName == name }

    private fun GameTestScope.setUp(state: GameTestState, weapon: String): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(obj(state, weapon))
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
        return npc
    }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    /** Hits queued while [block] runs, with their delays, per target (npcs and the player). */
    private inline fun recordHits(block: () -> Unit): Map<PathingEntity, List<Pair<Hit, Int>>> {
        val counts = mutableMapOf<PathingEntity, MutableList<Pair<Hit, Int>>>()
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    counts.getOrPut(target) { mutableListOf() } += hit to delay
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) =
                    Unit

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

                override fun attackDelay(player: Player, cycles: Int) = Unit

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
            }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
        return counts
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
                .to(BloodMoonMeleeSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(3264, 3200)

        val SET =
            listOf(
                Wearpos.Hat to "blood_moon_helm",
                Wearpos.Torso to "blood_moon_chestplate",
                Wearpos.Legs to "blood_moon_tassets",
            )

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
