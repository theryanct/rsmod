package org.rsmod.content.skills.fishing.tempoross

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * Tempoross relog safety (relog() saves through the production pipelines and reloads): reward
 * permits and the kill count survive a logout; logging out mid-game drops the game and puts the
 * player back on the Unkah dock (no stranding in the instance).
 */
class TemporossRelogTest {
    @Test
    fun GameTestState.`permits and kill count survive a relog`() =
        runGameTest(Tempoross::class) {
            val permits = cacheTypes.varps.getValue(PERMITS)
            val kills = cacheTypes.varps.getValue(KILLS)
            for (varp in listOf(permits, kills)) {
                assertTrue(varp.scope == VarpLifetime.Perm) { "varp ${varp.id} (${varp.internalName}) is ${varp.scope}" }
            }
            val mirror = cacheTypes.varbits.getValue(REWARD_PERMITS)
            assertTrue(cacheTypes.varps.getValue(mirror.varpId).scope == VarpLifetime.Perm) {
                "tempoross_rewardpermits base varp is not Perm"
            }
            player.setVarp(permits, 37)
            player.setVarp(kills, 12)
            player.setVarBit(mirror, 37)

            relog()
            assertEquals(37, player.vars[permits])
            assertEquals(12, player.vars[kills])
            assertEquals(37, player.vars[mirror])
        }

    @Test
    fun GameTestState.`logging out mid-game puts the player back on the Unkah dock`() =
        runGameTest(Tempoross::class) {
            player.setBaseLevel(stats.fishing, 99)
            player.setCurrentLevel(stats.fishing, 99)
            val ladderType = findLocTypes { it.internalName == "tempoross_lobby_ladder" }.first()
            allocZoneCollision(LADDER)
            val ladder = placeMapLoc(LADDER, ladderType)
            allocZoneCollision(LADDER.translateZ(-1))
            player.teleport(LADDER.translateZ(-1))
            advance(ticks = 1)
            opLocLabel(ladder, ladderType.op, "Solo-start")
            advanceUntil({ RegionRegistry.inWorkingArea(player.coords) }, timeoutTicks = 10) {
                "Solo-start did not move the player into the cove instance: ${player.coords}"
            }

            relog()
            assertEquals(UNKAH_DOCK, player.coords)
            assertEquals(0, player.vars[cacheTypes.varbits.getValue(TETHERED)])
            advance(ticks = 2)
            assertEquals(UNKAH_DOCK, player.coords)
        }

    private fun GameTestScope.opLocLabel(loc: BoundLocInfo, ops: Array<String?>, label: String) {
        val op = ops.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        when (op) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("tempoross_lobby_ladder has no '$label' op")
        }
    }

    private companion object {
        /** Ruins of Unkah lobby; any walkable tile works for the placed ladder. */
        val LADDER = CoordGrid(3135, 2840, 0)
        val UNKAH_DOCK = CoordGrid(3147, 2841, 0)
        const val PERMITS = 65540
        const val KILLS = 2934
        const val REWARD_PERMITS = 11936
        const val TETHERED = 11895
    }
}
