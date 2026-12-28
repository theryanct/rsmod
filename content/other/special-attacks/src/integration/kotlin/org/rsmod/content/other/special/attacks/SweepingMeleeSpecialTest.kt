@file:OptIn(InternalApi::class)

package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.area.checker.AreaChecker
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.mapMultiway
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.melee.SweepingMeleeSpecialAttacks
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * SweepingMeleeSpecialAttacks in a real fight, counting the hits each special queues (through the
 * CombatHooks listener): Sweep hits a large target twice and a 1x1 once; Powerstab also hits an
 * adjacent npc in multi-combat (none further away), and only the target in single combat. Every
 * special spends its cache energy.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SweepingMeleeSpecialTest {
    class Deps @Inject constructor(val areas: AreaChecker, val index: AreaIndex)

    @Test
    fun GameTestState.`sweep hits a large target twice and a 1x1 target once`() {
        val state = this
        val large =
            cacheTypes.npcs.values.first {
                it.size == 2 && it.hasOp(InteractionOp.Op2) && it.op.getOrNull(1) == "Attack"
            }
        for (weapon in HALBERDS) {
            for ((type, hits) in listOf(npcType(state, "man") to 1, large to 2)) {
                runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
                    val npc = setUp(state, weapon, SINGLE, type)
                    val counted = countHits { fireSpecial(state, npc, weapon, 300) }
                    assertEquals(hits, counted[npc] ?: 0, "$weapon on ${type.internalName} (size ${type.size})")
                }
            }
        }
    }

    @Test
    fun GameTestState.`powerstab also hits an adjacent npc in multi-combat`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // The map's area index marks multiway zones at boot; the test map has none, so mark this one.
            deps.index.registerAll(ZoneKey.from(MULTI), listOf(areas.multiway.id.toShort()).iterator())
            val npc = setUp(state, "dragon_2h_sword", MULTI, npcType(state, "man"))
            assertTrue(player.mapMultiway(deps.areas), "$MULTI is not multi-combat")
            val beside = spawnBystander(state, player.coords.translate(1, 0))
            val far = spawnBystander(state, player.coords.translate(3, 0))
            val counted = countHits { fireSpecial(state, npc, "dragon_2h_sword", 600) }
            assertEquals(1, counted[npc] ?: 0, "target")
            assertEquals(1, counted[beside] ?: 0, "npc within 1 square")
            assertEquals(0, counted[far] ?: 0, "npc 3 squares away")
        }
    }

    /** NpcOwners: an adjacent npc another player owns (the Warriors' Guild armour) is not an extra target. */
    @Test
    fun GameTestState.`powerstab skips an adjacent npc someone else owns`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            deps.index.registerAll(ZoneKey.from(MULTI), listOf(areas.multiway.id.toShort()).iterator())
            val npc = setUp(state, "dragon_2h_sword", MULTI, npcType(state, "man"))
            val owned = spawnBystander(state, player.coords.translate(1, 0))
            val other = registerPlayer(player.coords.translate(4, 4))
            NpcOwners.claim(owned, other, "Not yours.")
            try {
                val counted = countHits { fireSpecial(state, npc, "dragon_2h_sword", 600) }
                assertEquals(1, counted[npc] ?: 0, "target")
                assertEquals(0, counted[owned] ?: 0, "someone else's npc within 1 square")
            } finally {
                NpcOwners.release(owned)
            }
        }
    }

    @Test
    fun GameTestState.`powerstab hits only the target in single combat`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val npc = setUp(state, "dragon_2h_sword", SINGLE, npcType(state, "man"))
            assertFalse(player.mapMultiway(deps.areas), "$SINGLE is multi-combat")
            val beside = spawnBystander(state, player.coords.translate(1, 0))
            val counted = countHits { fireSpecial(state, npc, "dragon_2h_sword", 600) }
            assertEquals(1, counted[npc] ?: 0, "target")
            assertEquals(0, counted[beside] ?: 0, "npc within 1 square")
        }
    }

    /** Attacks [npc] with the special armed; asserts it fired and spent [cost] (the cache's). */
    private fun GameTestScope.fireSpecial(state: GameTestState, npc: Npc, weapon: String, cost: Int) {
        val energyEnum = state.cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        val obj = state.cacheTypes.objs.values.first { it.internalName == weapon }
        assertEquals(cost, energyEnum.primitiveMap[obj.id] as? Int, "$weapon cache energy")
        player.opNpc2(npc)
        advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "$weapon: no special fired" }
        assertEquals(1000 - cost, energy(state), "$weapon: energy spent")
    }

    /** Hits queued on npcs while [block] runs, per npc. */
    private inline fun countHits(block: () -> Unit): Map<PathingEntity, Int> {
        val counts = mutableMapOf<PathingEntity, Int>()
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    if (target !is Player) counts.merge(target, 1, Int::plus)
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

    private fun npcType(state: GameTestState, name: String): UnpackedNpcType =
        state.cacheTypes.npcs.values.first { it.internalName == name }

    private fun GameTestScope.setUp(
        state: GameTestState,
        weapon: String,
        at: CoordGrid,
        type: UnpackedNpcType,
    ): Npc {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(at.translate(dx, dz))
        player.placeAt(at)
        for (stat in listOf(stats.attack, stats.strength, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(state.cacheTypes.objs.values.first { it.internalName == weapon })
        varp(state, "sa_energy", 1000)
        varp(state, "sa_attack", 1)
        advance(ticks = 10)
        val npc = spawnNpc(player.coords.translate(-type.size, 0), type)
        observe(npc)
        return npc
    }

    private fun GameTestScope.spawnBystander(state: GameTestState, at: CoordGrid): Npc =
        spawnNpc(at, npcType(state, "man")).also { observe(it) }

    private fun observe(npc: Npc) {
        npc.infoProtocol = ObservedNpcInfo
        npc.baseHitpointsLvl = 200
        npc.hitpoints = 200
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
            install(org.rsmod.api.specials.SpecialAttackModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(SweepingMeleeSpecialAttacks::class.java)
        }
    }

    private companion object {
        val SINGLE = CoordGrid(6400, 6400)

        /**
         * A tile whose zone the multi-combat test registers as multiway: below x 6400, where the area
         * checker would remap instance coords to their template.
         */
        val MULTI = CoordGrid(3264, 3264)

        val HALBERDS = listOf("dragon_halberd", "crystal_halberd", "crystal_halberd_2500")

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
