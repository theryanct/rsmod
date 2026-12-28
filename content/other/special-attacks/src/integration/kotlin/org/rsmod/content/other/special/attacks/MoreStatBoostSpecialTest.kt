package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.special.attacks.boost.MoreStatBoostSpecialAttacks
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript

/**
 * The instant specials in MoreStatBoostSpecialAttacks, activated through the special attack
 * registry (as the combat tab's special bar does): each obj is an Instant special that activates
 * and changes the Wiki's stats.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MoreStatBoostSpecialTest {
    class Deps @Inject constructor(val specials: SpecialAttackRegistry)

    @Test
    fun `rampage drains a tenth of each stat and boosts strength by ten plus a quarter`() {
        assertEquals(9, MoreStatBoostSpecialAttacks.rampageDrain(99))
        assertEquals(11, MoreStatBoostSpecialAttacks.rampageDrain(118))
        // Wiki: the most Rampage can give is +21 (44 drained with boosted stats).
        assertEquals(21, MoreStatBoostSpecialAttacks.rampageBoost(44))
        assertEquals(19, MoreStatBoostSpecialAttacks.rampageBoost(36))
    }

    @Test
    fun GameTestState.`every instant special activates and changes the wiki's stats`() {
        val state = this
        for ((weapon, expected) in WEAPONS) {
            runInjectedGameTest(Deps::class, Module, *SCRIPTS) { deps ->
                val all = listOf(
                    stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic,
                    stats.woodcutting, stats.fishing, stats.mining,
                )
                for (stat in all) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                val obj = state.cacheTypes.objs.values.first { it.internalName == weapon }
                player.worn[Wearpos.RightHand.slot] = InvObj(obj)
                val special = deps.specials[InvObj(obj)]
                assertTrue(special is SpecialAttack.Instant, "$weapon: not an instant special")
                var activated = false
                player.withProtectedAccess {
                    activated = with((special as SpecialAttack.Instant).special) { activate() }
                }
                advance(ticks = 1)
                assertTrue(activated, "$weapon: activated")
                for (stat in all) {
                    val want = expected[stat] ?: 99
                    assertEquals(want, player.stat(stat), "$weapon: ${stat.internalName}")
                }
            }
        }
    }

    /**
     * Backlog #1126: boosts from an already-boosted stat. Rampage's Strength boost doesn't stack on
     * one already at base + 19 (it stays 118); Sanctuary takes Defence 105 to 107, not 113.
     */
    @Test
    fun GameTestState.`boost specials don't stack on an already boosted stat`() {
        boostFrom("dragon_battleaxe", stats.strength, current = 118, want = 118)
        boostFrom("excalibur", stats.defence, current = 105, want = 107)
    }

    /** [weapon]'s special with every stat at base 99 and [stat] at [current]: [stat] ends at [want]. */
    private fun GameTestState.boostFrom(weapon: String, stat: StatType, current: Int, want: Int) {
        val state = this
        runInjectedGameTest(Deps::class, Module, *SCRIPTS) { deps ->
            for (s in listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)) {
                player.setBaseLevel(s, 99)
                player.setCurrentLevel(s, 99)
            }
            player.setCurrentLevel(stat, current)
            val obj = state.cacheTypes.objs.values.first { it.internalName == weapon }
            player.worn[Wearpos.RightHand.slot] = InvObj(obj)
            val special = deps.specials[InvObj(obj)] as SpecialAttack.Instant
            var activated = false
            player.withProtectedAccess { activated = with(special.special) { activate() } }
            advance(ticks = 1)
            assertTrue(activated, "$weapon: activated")
            assertEquals(want, player.stat(stat), "$weapon: ${stat.internalName} from $current")
        }
    }

    private object Module : AbstractModule() {
        override fun configure() {
            install(org.rsmod.api.specials.SpecialAttackModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(MoreStatBoostSpecialAttacks::class.java)
        }
    }

    private companion object {
        val CHOP: Map<StatType, Int> = mapOf(stats.woodcutting to 102)
        val FISH: Map<StatType, Int> = mapOf(stats.fishing to 102)
        val MINE: Map<StatType, Int> = mapOf(stats.mining to 102)

        /** From 99 everywhere: Rampage drains 9 from each of four stats (36), Strength +19. */
        val RAMPAGE: Map<StatType, Int> =
            mapOf(stats.attack to 90, stats.defence to 90, stats.ranged to 90, stats.magic to 90, stats.strength to 118)

        /** Every obj MoreStatBoostSpecialAttacks registers, and the stats it leaves (others stay 99). */
        val WEAPONS: List<Pair<String, Map<StatType, Int>>> =
            listOf(
                "dragon_axe_2h" to CHOP,
                "crystal_axe_2h" to CHOP,
                "3a_axe_2h" to CHOP,
                "infernal_axe_empty" to CHOP,
                "trailblazer_axe_empty" to CHOP,
                "trailblazer_reloaded_axe" to CHOP,
                "trailblazer_reloaded_axe_empty" to CHOP,
                "trailblazer_reloaded_axe_no_infernal" to CHOP,
                "infernal_harpoon_empty" to FISH,
                "trailblazer_reloaded_harpoon" to FISH,
                "trailblazer_reloaded_harpoon_empty" to FISH,
                "trailblazer_reloaded_harpoon_no_infernal" to FISH,
                "trailblazer_reloaded_pickaxe" to MINE,
                "trailblazer_reloaded_pickaxe_empty" to MINE,
                "trailblazer_reloaded_pickaxe_no_infernal" to MINE,
                "dragon_battleaxe" to RAMPAGE,
                "excalibur" to mapOf(stats.defence to 107),
            )

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(script("org.rsmod.api.specials.scripts.SpecialAttackScript"))
    }
}
