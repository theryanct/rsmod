package org.rsmod.api.game.process.player

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.locFactory
import org.rsmod.api.testing.factory.locTypeFactory
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.addLoc
import org.rsmod.map.CoordGrid

/**
 * api/route's loc-reach-overrides.tsv (2026-12-10): Black Knights' Fortress's grill (witchgrill, a
 * wall decoration on tile 3026's east wall, behind a sealed 2-tile strip) is used from the ladder
 * room's east edge, as Quest Helper's listenAtGrill has it. Nothing else changes: an unlisted tile,
 * another decoration across the same walls, or the same loc elsewhere stays out of reach.
 */
class LocReachOverrideTest {
    @Test
    fun GameTestState.`bkf grill is reached from the ladder room`() = runBasicGameTest {
        withCollisionState {
            val grill = locFactory.create(GRILL, LocAngle.East, LocShape.WallDecorStraightOffset, WITCHGRILL)
            val type = locTypeFactory.create(grill) {}
            it.collision.allocateIfAbsent(LADDER_ROOM.x, LADDER_ROOM.z, LADDER_ROOM.level)
            it.collision.addLoc(grill, type)
            val validator = it.boundValidator
            withPlayer {
                coords = LADDER_ROOM
                assertTrue(validator.touches(avatar, grill, type), "witchgrill from 3024,3507")
                coords = CoordGrid(3024, 3510, 0) // the room, but not a listed tile
                assertFalse(validator.touches(avatar, grill, type), "witchgrill from 3024,3510")
            }
        }
    }

    @Test
    fun GameTestState.`an unlisted decoration across the walls stays unreachable`() = runBasicGameTest {
        withCollisionState {
            // The grill's inactive twin on 3027's west face, and the grill itself somewhere else.
            val twin = locFactory.create(CoordGrid(3027, 3507, 0), LocAngle.West, LocShape.WallDecorStraightNoOffset, WITCHGRILL_INACTIVE)
            val elsewhere = locFactory.create(CoordGrid(3126, 3507, 0), LocAngle.East, LocShape.WallDecorStraightOffset, WITCHGRILL)
            val twinType = locTypeFactory.create(twin) {}
            val elsewhereType = locTypeFactory.create(elsewhere) {}
            it.collision.allocateIfAbsent(LADDER_ROOM.x, LADDER_ROOM.z, LADDER_ROOM.level)
            it.collision.allocateIfAbsent(3124, 3507, 0)
            val validator = it.boundValidator
            withPlayer {
                coords = LADDER_ROOM
                assertFalse(validator.touches(avatar, twin, twinType), "witchgrill_inactive from 3024,3507")
                coords = CoordGrid(3124, 3507, 0)
                assertFalse(validator.touches(avatar, elsewhere, elsewhereType), "witchgrill at 3126,3507")
            }
        }
    }

    private companion object {
        const val WITCHGRILL = 2342
        const val WITCHGRILL_INACTIVE = 17285
        val GRILL = CoordGrid(3026, 3507, 0)
        val LADDER_ROOM = CoordGrid(3024, 3507, 0)
    }
}
