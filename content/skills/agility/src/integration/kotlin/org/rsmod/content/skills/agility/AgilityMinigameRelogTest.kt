package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.content.skills.agility.pyramid.Pyramid
import org.rsmod.content.skills.agility.sepulchre.Sepulchre
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * Relog safety for the Agility minigames (relog() saves through the production pipelines and
 * reloads): logging out on a Hallowed Sepulchre floor or inside the Brimhaven arena resets the run
 * and puts the player back in the lobby / hut (Wiki), while the cumulative coffin counters, the
 * paid arena fee and the pyramid top state are kept.
 */
class AgilityMinigameRelogTest {
    @Test
    fun GameTestState.`sepulchre logout on a floor returns to the lobby and keeps the coffin counts`() =
        runGameTest(Sepulchre::class) {
            allocZoneCollision(SEP_FLOOR_1)
            player.teleport(SEP_FLOOR_1)
            advance(ticks = 1)
            val normal = cacheTypes.varbits.getValue(HALLOWED_NORMAL_CHESTS)
            val grand = cacheTypes.varbits.getValue(HALLOWED_FINAL_CHESTS)
            val floor = cacheTypes.varbits.getValue(HALLOWED_CURRENT_FLOOR)
            player.setVarBit(normal, 41)
            player.setVarBit(grand, 3)
            player.setVarBit(floor, 1)

            relog()
            assertEquals(SEP_LOBBY_RETURN, player.coords)
            assertEquals(41, player.vars[normal])
            assertEquals(3, player.vars[grand])
            assertEquals(0, player.vars[floor])
        }

    @Test
    fun GameTestState.`brimhaven logout in the arena returns to the hut`() =
        runGameTest(BrimhavenArena::class) {
            allocZoneCollision(BRIM_ARENA)
            player.teleport(BRIM_ARENA)
            advance(ticks = 1)
            val canEnter = cacheTypes.varbits.getValue(AGILITYARENA_CANENTER)
            player.setVarBit(canEnter, 1)

            relog()
            assertEquals(BRIM_SURFACE, player.coords)
            // A paid-but-unused fee is saved (the ladder clears it on the way down).
            assertEquals(1, player.vars[canEnter])
        }

    @Test
    fun GameTestState.`pyramid top state survives a relog`() =
        runGameTest(Pyramid::class) {
            val top = cacheTypes.varbits.getValue(AGILITY_PYRAMID_TOP)
            player.setVarBit(top, 1)
            relog()
            assertEquals(1, player.vars[top])
        }

    @Test
    fun GameTestState.`agility minigame progress varbits sit on Perm varps`() =
        runGameTest {
            for (id in listOf(HALLOWED_NORMAL_CHESTS, HALLOWED_FINAL_CHESTS, AGILITYARENA_CANENTER, AGILITY_PYRAMID_TOP)) {
                val varbit = cacheTypes.varbits.getValue(id)
                val base = cacheTypes.varps.getValue(varbit.varpId)
                assertTrue(base.scope == VarpLifetime.Perm) {
                    "varbit $id (${varbit.internalName}) is on ${base.scope} varp ${base.internalName}"
                }
            }
        }

    private companion object {
        /** Floor 1 entrance (map square 34_93, one of the Sepulchre floors). */
        val SEP_FLOOR_1 = CoordGrid(2232, 5959, 2)
        val SEP_LOBBY_RETURN = CoordGrid(2400, 5975, 0)
        val BRIM_ARENA = CoordGrid(2780, 9570, 3)
        val BRIM_SURFACE = CoordGrid(2810, 3194, 0)
        const val HALLOWED_NORMAL_CHESTS = 10446
        const val HALLOWED_FINAL_CHESTS = 10423
        const val HALLOWED_CURRENT_FLOOR = 10394
        const val AGILITYARENA_CANENTER = 5964
        const val AGILITY_PYRAMID_TOP = 1556
    }
}
