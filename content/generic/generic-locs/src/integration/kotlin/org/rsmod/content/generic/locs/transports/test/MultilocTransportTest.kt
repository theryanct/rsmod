package org.rsmod.content.generic.locs.transports.test

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Op-coverage C1 (2026-12-12): a transport row keyed on a multiloc parent that has no ops of its
 * own never fired: the fallback read the op label off the parent (null). Meiyerditch's wall
 * floorboards (`mieyerditch_wall_underboards_multi_loc`, 3589,3173,0) show their "Climb-up"
 * ladder once `myq3_wall_floorboards_down` is 1; loc_transports.tsv takes it to 3590,3173,1.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MultilocTransportTest {
    @Test
    fun GameTestState.`a row keyed on an op-less multiloc parent fires from its shown child`() =
        runGameTest(TransportFallback::class) {
            val type = findLocTypes { it.internalName == PARENT }.first()
            assertEquals(0, type.op.count { it != null }, "$PARENT should have no ops of its own")
            val varbit = cacheTypes.varbits.values.first { it.internalName == VARBIT }
            VarPlayerIntMapSetter.set(player, varbit, 1)
            allocZoneCollision(LOC)
            val loc = placeMapLoc(LOC, type, LocShape.CentrepieceStraight, LocAngle.West)
            val stand = LOC.translateX(-1)
            allocZoneCollision(stand)
            player.teleport(stand)
            player.opLoc1(loc)
            var ticks = 0
            while (player.coords != DEST && ticks < 6) {
                advance(ticks = 1)
                ticks++
            }
            assertEquals(DEST, player.coords, "Climb-up on the shown ladder")
        }

    /**
     * A multiloc child placed on its own uses its parent's row: the A Soul's Bane rift edge
     * `soulbane_falloff2` (3306,3450) is one of `soulbane_falloff2_rope_multi`'s forms, whose
     * loc_transports.tsv row (3309,3452 -> 3105,5280) covers it in the audit too.
     */
    @Test
    fun GameTestState.`a standalone multiloc child uses its parent's row`() =
        runGameTest(TransportFallback::class) {
            val type = findLocTypes { it.internalName == "soulbane_falloff2" }.first()
            val at = CoordGrid(3306, 3450, 0)
            allocZoneCollision(at)
            val loc = placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
            val stand = at.translateX(-1)
            allocZoneCollision(stand)
            player.teleport(stand)
            player.opLoc1(loc)
            val dest = CoordGrid(3105, 5280, 0)
            var ticks = 0
            while (player.coords != dest && ticks < 6) {
                advance(ticks = 1)
                ticks++
            }
            assertEquals(dest, player.coords, "Enter on the standalone rift edge")
        }

    /** Transport-rows 1's hand rows land on walkable tiles of the real map (none in a wall). */
    @Test
    fun GameTestState.`transport rows 1 landings are walkable on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val blocked = LANDINGS.filterNot { walkable(real, it) }
            check(blocked.isEmpty()) { "landings blocked or unloaded: $blocked" }
        }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        /** dest of each row in loc_transports_hand.tsv's "transport-rows 1" block. */
        val LANDINGS =
            listOf(
                CoordGrid(3148, 2843, 0),
                CoordGrid(3272, 3143, 0),
                CoordGrid(3167, 2819, 0),
                CoordGrid(3193, 2842, 0),
                CoordGrid(3724, 3807, 0),
                CoordGrid(3734, 3893, 0),
                CoordGrid(3671, 3542, 0),
                CoordGrid(1256, 3395, 0),
                CoordGrid(2960, 9737, 0),
                CoordGrid(3109, 3159, 0),
                CoordGrid(2907, 3333, 0),
                CoordGrid(2703, 3406, 0),
                CoordGrid(2440, 3089, 0),
                CoordGrid(2206, 2858, 0),
                CoordGrid(3685, 3756, 0),
                CoordGrid(3595, 10291, 0),
                CoordGrid(2806, 2724, 0),
                CoordGrid(3508, 9493, 0),
                CoordGrid(1519, 3289, 0),
            )

        const val PARENT = "mieyerditch_wall_underboards_multi_loc"
        const val VARBIT = "myq3_wall_floorboards_down"
        val LOC = CoordGrid(0, 56, 49, 5, 37)
        val DEST = CoordGrid(1, 56, 49, 6, 37)
    }
}
