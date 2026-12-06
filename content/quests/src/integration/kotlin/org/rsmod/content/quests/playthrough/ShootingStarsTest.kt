package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.ShootingStars
import org.rsmod.content.skills.mining.scripts.ShootingStarsHooks
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Shooting Stars (Wiki "Shooting Stars", "Crashed star"): a star landed through the engine's test
 * hook at a Wiki landing site, then mined through the real loc op. Covers the layer's level gate,
 * stardust + 32 xp per stardust, a spent layer dropping the star one size, and every landing site
 * having a clear 2x2 footprint by the real map collision.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShootingStarsTest {
    private fun GameTestState.stars(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) = runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, ShootingStars::class, *scripts, block = block))

    private fun dust(player: Player): Int {
        val id = PlaythroughNames.obj("star_dust")
        return player.inv.indices.sumOf { slot -> player.inv[slot]?.takeIf { it.id == id }?.count ?: 0 }
    }

    @Test
    fun GameTestState.`mining a star gives stardust and 32 xp each`() = stars {
        var xpBefore = 0
        setLevel("mining", 99)
        give("bronze_pickaxe")
        standAt(STAND, teleport = true)
        server("a size-6 star lands at $SITE") { p ->
            ShootingStarsHooks.land(SITE, 6)
            assertEquals(6, ShootingStarsHooks.currentSize(), "star size")
            xpBefore = p.statMap.getXP(stats.mining)
        }
        locOpFor("star_size_six_star", "Mine", near = SWAMP, ticks = 300, radius = 10, untilDesc = "3 stardust") {
            dust(it) >= 3
        }
        expectCarrying("star_dust", 3)
        server("32 Mining xp per stardust") { p ->
            val dust = dust(p)
            assertTrue(dust > 0, "stardust mined")
            assertEquals(dust * 32, p.statMap.getXP(stats.mining) - xpBefore, "xp for $dust stardust")
        }
    }

    @Test
    fun GameTestState.`a layer needs its mining level`() = stars {
        var xpBefore = 0
        setLevel("mining", 50)
        give("bronze_pickaxe")
        standAt(STAND, teleport = true)
        server("a size-9 star (level 90) lands at $SITE") { p ->
            ShootingStarsHooks.land(SITE, 9)
            xpBefore = p.statMap.getXP(stats.mining)
        }
        locOp("star_size_nine_star", "Mine", near = SWAMP, radius = 10)
        idle(20)
        expectNotCarrying("star_dust")
        server("no xp below the layer's level") { p ->
            assertEquals(xpBefore, p.statMap.getXP(stats.mining), "mining xp")
            assertEquals(9, ShootingStarsHooks.currentSize(), "an unmined star keeps its size")
        }
    }

    @Test
    fun GameTestState.`a spent layer drops the star one size`() = stars {
        var at: CoordGrid? = null
        setLevel("mining", 99)
        give("bronze_pickaxe")
        standAt(STAND, teleport = true)
        server("a size-6 star lands with 5 ticks left on its layer") {
            at = ShootingStarsHooks.land(SITE, 6, layerTicks = 5)
        }
        locOpFor("star_size_six_star", "Mine", near = SWAMP, ticks = 20, radius = 10, untilDesc = "size 5") {
            ShootingStarsHooks.currentSize() == 5
        }
        server("the star is size 5 now, on the same tile") {
            assertEquals(5, ShootingStarsHooks.currentSize(), "star size")
            assertEquals(at, ShootingStarsHooks.currentCoords(), "star tile")
        }
        // The new layer is mined on (the next size's loc, its own level).
        locOpFor("star_size_five_star", "Mine", near = SWAMP, ticks = 300, radius = 10, untilDesc = "stardust") {
            dust(it) > 0
        }
        expectCarrying("star_dust")
    }

    @Test
    fun GameTestState.`the last layer disintegrates the star`() = stars {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        standAt(STAND, teleport = true)
        server("a size-1 star lands with 3 ticks left") { ShootingStarsHooks.land(SITE, 1, layerTicks = 3) }
        locOp("star_size_one_star", "Mine", near = SWAMP, radius = 10)
        idle(15)
        server("no star left") {
            assertEquals(0, ShootingStarsHooks.currentSize(), "star size")
            assertEquals(null, ShootingStarsHooks.currentCoords(), "star tile")
        }
    }

    /** Placement on the booted server's real map collision (the test world only holds what it places). */
    @Test
    fun GameTestState.`every landing site has a clear footprint`() {
        val real = checkNotNull(realCollision()) { "no real map collision" }
        val sites = ShootingStarsHooks.sites
        assertEquals(82, sites.size, "Wiki: 82 landing sites")
        // A site whose map square this cache doesn't load (Prifddinas) is skipped by the engine's
        // landing roll; every loaded site must place.
        val loaded = sites.filter { ShootingStarsHooks.mapLoaded(it, real) }
        println("STAR SITES: ${loaded.size} of ${sites.size} on loaded map; not loaded: ${sites - loaded.toSet()}")
        val placed = loaded.associateWith { ShootingStarsHooks.placement(it, real) }
        for ((site, at) in placed) println("STAR SITE: $site -> $at")
        assertTrue(loaded.size >= 80, "most sites are on the loaded map")
        val unplaced = placed.filterValues { it == null }.keys
        assertTrue(unplaced.isEmpty(), "sites with no clear footprint: $unplaced")
    }

    private companion object {
        const val SITE = "East Lumbridge Swamp mine"
        /** The Wiki pin for [SITE]. */
        val SWAMP = CoordGrid(3230, 3155, 0)
        /** Off the star's footprint, in the pin's zone. */
        val STAND = CoordGrid(3226, 3155, 0)
    }
}
