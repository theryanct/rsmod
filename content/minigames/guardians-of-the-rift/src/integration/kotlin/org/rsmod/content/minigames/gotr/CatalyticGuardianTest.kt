package org.rsmod.content.minigames.gotr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * The Catalytic Guardian's Travel takes a player from the Temple of the Eye to the Scar (Wiki "Catalytic Guardian": "It
 * transports players to the Scar"), to the landing in front of the Abyssal Rift, for everyone (the DT2 gate isn't built).
 * His spawn is the Wiki's map pin (npcs.toml); the way back is the rift's Enter (generic-locs ScarRouteTest).
 */
class CatalyticGuardianTest {
    @Test
    fun GameTestState.`travel takes the player to the Scar`() =
        runGameTest(CatalyticGuardian::class) {
            val type = cacheTypes.npcs.values.first { it.internalName == "dt2_catalytic_guardian_2ops" }
            allocZoneCollision(PIN)
            val guardian = spawnNpc(PIN, type)
            player.teleport(BESIDE)
            player.opNpc3(guardian)
            advanceUntil({ player.coords == CatalyticGuardian.SCAR_LANDING }, timeoutTicks = 8) {
                "Travel did not reach the Scar: ${player.coords}"
            }
            assertEquals(CatalyticGuardian.SCAR_LANDING, player.coords)
        }

    /** The Wiki's map is a single pin: he stands on it (world-spawns StationaryNpcs). */
    @Test
    fun GameTestState.`the guardian stays on his spot`() =
        runBasicGameTest {
            val type = cacheTypes.npcs.values.first { it.internalName == "dt2_catalytic_guardian_2ops" }
            assertEquals(0, type.wanderRange) { "the guardian wanders ${type.wanderRange} tiles" }
        }

    private companion object {
        /** Wiki map pin. */
        val PIN = CoordGrid(3611, 9472, 0)
        /** East of him (size 2), open on the cache map. */
        val BESIDE = CoordGrid(3613, 9472, 0)
    }
}
