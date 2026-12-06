package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.mining.scripts.Dusuri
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

    /** Star landing alerts (::features, default on): the region to players with it on, nothing to others. */
    @Test
    fun GameTestState.`a landing alerts players with star alerts on`() =
        runGameTest(ShootingStars::class) {
            allocZoneCollision(SWAMP)
            val region = ShootingStarsHooks.region(SITE)
            val alert = "A shooting star has just landed somewhere in $region."
            assertTrue(Feature.StarLandingAlerts.defaultOn, "alerts default on")
            var seen = collect { ShootingStarsHooks.land(SITE, 6) }
            assertTrue(alert in seen, "alert with the toggle on (default); saw $seen")
            player.setFeature(Feature.StarLandingAlerts, false)
            seen = collect { ShootingStarsHooks.land(SITE, 7) }
            assertTrue(seen.none { "shooting star has just landed" in it }, "no alert with the toggle off; saw $seen")
            player.setFeature(Feature.StarLandingAlerts, true)
            seen = collect { ShootingStarsHooks.land(SITE, 8) }
            assertTrue(alert in seen, "alert with the toggle on again; saw $seen")
        }

    /**
     * Oak telescope (Construction 44; Wiki "Telescope space": 24-minute accuracy): Observe shows the
     * planned landing's region and a 24-minute window holding it; after a landing, nothing.
     */
    @Test
    fun GameTestState.`an oak telescope shows the next landing's region and window`() =
        runGameTest(ShootingStars::class) {
            allocZoneCollision(STUDY)
            player.teleport(STUDY)
            advance(ticks = 1)
            val type = cacheTypes.locs.types.values.first { it.internalName == "poh_telescope_1" }
            assertTrue(type.op.any { it.equals("Observe", ignoreCase = true) }, "Observe op ${type.op.toList()}")
            val telescope = placeMapLoc(STUDY.translate(1, 0), type)
            ShootingStarsHooks.plan(SITE, 7, inTicks = 30 * 100)
            val region = ShootingStarsHooks.region(SITE)
            var seen = collect(ticks = 4) { player.opLoc1(telescope) }
            val sighting = seen.firstOrNull { it.startsWith("You see a shooting star!") } ?: error("no sighting; saw $seen")
            assertTrue("land in $region in the next" in sighting, sighting)
            val (from, to) = Regex("""next (\d+) to (\d+) minutes""").find(sighting)!!.destructured.toList().map { it.toInt() }
            assertEquals(24, to - from, "oak window: $sighting")
            assertTrue(30 in from..to || 29 in from..to, "the landing (30 minutes) is in the window: $sighting")
            // A star that just landed: the telescope shows nothing.
            allocZoneCollision(SWAMP)
            ShootingStarsHooks.land(SITE, 6)
            seen = collect(ticks = 4) { player.opLoc1(telescope) }
            assertTrue("You look through the telescope but you don't see anything interesting." in seen, "saw $seen")
        }

    /**
     * Dusuri (Transcript:Dusuri) and Dusuri's Star Shop (paid in stardust): stardust mined from a
     * star, the introduction's "I have some here. Can we trade?" opens the shop, a soft clay pack
     * costs 150 stardust, and the Trade op opens it afterwards.
     */
    @Test
    fun GameTestState.`stardust buys from dusuri's star shop`() =
        stars(GenericShopsScript::class, ShopScript::class, Dusuri::class) {
            var dustBefore = 0
            setLevel("mining", 99)
            give("dragon_pickaxe")
            standAt(STAND, teleport = true)
            // A size-1 star whose layer outlasts the mining (the loc stays star_size_one_star).
            server("a size-1 star lands at $SITE") { ShootingStarsHooks.land(SITE, 1, layerTicks = 100_000) }
            locOpFor("star_size_one_star", "Mine", near = SWAMP, ticks = 3000, radius = 10, untilDesc = "150 stardust") {
                dust(it) >= 150
            }
            standAt(DUSURI.translate(0, -2), teleport = true)
            server("stardust before trading") { p -> dustBefore = dust(p) }
            // A server step closes open modals, so the shop is checked by clicking it (the click
            // fails when no interface is open).
            npcOp("star_trader", "Talk-to", at = DUSURI, options = listOf("I have some here. Can we trade?"), expectDialogue = true)
            ifButton("shopmain:items", sub = 4, op = 2, obj = "star_pack_softclay")
            expectCarrying("star_pack_softclay")
            server("a soft clay pack costs 150 stardust") { p -> assertEquals(dustBefore - 150, dust(p), "stardust") }
            npcOp("star_trader", "Trade", at = DUSURI, expectDialogue = false)
            ifButton("shopmain:items", sub = 4, op = 1, obj = "star_pack_softclay")
        }

    /** Every game message sent while [action] runs and the next [ticks] ticks. */
    private fun GameTestScope.collect(ticks: Int = 1, action: () -> Unit): List<String> {
        val seen = ArrayList<String>()
        action()
        seen += client.filterIsInstance<MessageGame>().map { it.message }
        repeat(ticks) {
            advance(ticks = 1)
            seen += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return seen
    }

    private companion object {
        /** Dusuri's spawn (by the Mining Guild entrance). */
        val DUSURI = CoordGrid(3022, 3341, 0)
        /** A study tile for the telescope (the test world is empty there). */
        val STUDY = CoordGrid(0, 50, 50, 10, 10)
        const val SITE = "East Lumbridge Swamp mine"
        /** The Wiki pin for [SITE]. */
        val SWAMP = CoordGrid(3230, 3155, 0)
        /** Off the star's footprint, in the pin's zone. */
        val STAND = CoordGrid(3226, 3155, 0)
    }
}
