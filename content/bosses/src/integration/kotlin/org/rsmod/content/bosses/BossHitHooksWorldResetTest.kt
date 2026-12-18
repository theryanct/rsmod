package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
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
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * BossHitHooks' map is process-wide: a hook registered in one game-test world must not run in a
 * later one that never loaded its script. The Giant Mole's burrow (BossSpecEngineScript) is the
 * case: GiantMoleFightTest loads the toolkit without the spec engine.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossHitHooksWorldResetTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`a boss hit hook from an earlier test world does not run in the next one`() {
        var withEngine = 0
        runInjectedGameTest(Deps::class, FightModule, *TOOLKIT, BossSpecEngineScript::class) { _ ->
            withEngine = burrowsWhenHit()
        }
        // The control: these hits do start a burrow when this world loaded the engine.
        assertEquals(1, withEngine, "the hits started no burrow with the spec engine loaded: the check means nothing")

        var withoutEngine = 0
        runInjectedGameTest(Deps::class, FightModule, *TOOLKIT) { _ -> withoutEngine = burrowsWhenHit() }
        assertEquals(0, withoutEngine, "an earlier world's burrow hook ran in a world without the spec engine")
    }

    /** Lands one 0-damage player hit on a mole at 20% health; how many burrows the engine started. */
    private fun GameTestScope.burrowsWhenHit(): Int {
        BossSpecEngine.fired.clear()
        BossSpecEngine.alwaysTrigger = true
        try {
            for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setBossAutoPrayer(false)
            advance(ticks = 2)
            val type = npcTypes.values.first { it.internalName == "mole_giant" }
            val mole = spawnNpc(player.coords.translate(-type.size, 0), type)
            mole.infoProtocol = ObservedNpcInfo
            BossArenas.adopt(mole)
            mole.hitpoints = mole.baseHitpointsLvl * 20 / 100
            mole.queueHit(player, 1, HitType.Melee, 0)
            // The hit lands after one tick; her dig anim is longer, so she hasn't moved yet.
            advance(ticks = 2)
            return BossSpecEngine.fired.count { it == "giant_mole:burrow" }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.fired.clear()
        }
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
        /** Off the real map: the test allocates empty, walkable zones. */
        val SPOT = CoordGrid(6400, 6400)

        /** The combat scripts are internal to api:combat:combat-scripts; load them by name. */
        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val TOOLKIT: Array<KClass<out PluginScript>> =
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
            )
    }
}
