package org.rsmod.content.skills.fishing.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * Ryan: with "Resources never deplete" on (the default) fishing spots never relocate; off, the
 * OSRS timer moves them (250-530 ticks) to another valid tile near the spawn: real water with
 * a reachable shore ([ShoreWater]). Barbarian Village's lure/bait spot (Ryan's find).
 */
class FishingSpotStaticTest {
    @Test
    fun GameTestState.`never deplete on keeps the spot on its spawn tile`() {
        val type = spotType()
        runGameTest(FishingSpotRelocation::class) {
        player.placeAt(SHORE)
        player.setFeature(Feature.ResourcesNeverDeplete, true)
        val spot = spawnNpc(BARBARIAN, type)
        repeat(TICKS) { advance() }
        assertEquals(BARBARIAN, spot.coords, "the spot moved with Resources never deplete on")
        }
    }

    @Test
    fun GameTestState.`never deplete off moves the spot to valid shore water`() {
        val type = spotType()
        val shore = ShoreWater(collision)
        runGameTest(FishingSpotRelocation::class) {
        player.placeAt(SHORE)
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        val spot = spawnNpc(BARBARIAN, type)
        advanceUntil({ spot.coords != BARBARIAN }, timeoutTicks = TICKS)
        assertNotEquals(BARBARIAN, spot.coords)
        assertTrue(shore.isValidSpot(spot.coords)) { "relocated onto ${spot.coords}: not water beside reachable land" }
        }
    }

    private fun GameTestState.spotType() =
        checkNotNull(cacheTypes.npcs.values.firstOrNull { it.internalName == "0_48_53_freshfish" }) { "no Barbarian spot type" }

    private companion object {
        /** Barbarian Village lure/bait spot (npcs_infobox.toml). */
        val BARBARIAN = CoordGrid(3104, 3424, 0)

        /**
         * Where Ryan stood fishing it. Npcs sleep in map squares with no player nearby
         * (NpcMainProcess), so the player must be here for the ai timer to run.
         */
        val SHORE = CoordGrid(3105, 3430, 0)

        /** Past the longest OSRS spot timer (530). */
        const val TICKS = 560
    }
}
