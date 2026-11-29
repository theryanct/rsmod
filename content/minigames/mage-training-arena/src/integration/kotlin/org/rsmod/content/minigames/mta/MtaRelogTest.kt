package org.rsmod.content.minigames.mta

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * Mage Training Arena relog safety (relog() saves through the production pipelines and reloads):
 * Pizazz points, unlocks and the rooms' owed rewards are Perm, and logging out inside the Creature
 * Graveyard keeps the player and the room's items there (the 2024 change: progress is kept).
 * Telekinetic Theatre is built separately and not covered here.
 */
class MtaRelogTest {
    @Test
    fun GameTestState.`pizazz points and unlocks survive a relog`() =
        runGameTest(MtaArenaScript::class) {
            val values = PROGRESS_VARBITS.map { cacheTypes.varbits.getValue(it) to 1 }
            for ((varbit, value) in values) player.setVarBit(varbit, value)
            relog()
            for ((varbit, value) in values) {
                assertTrue(player.vars[varbit] == value) {
                    "varbit ${varbit.id} (${varbit.internalName}) ${player.vars[varbit]} != $value after relog"
                }
            }
        }

    @Test
    fun GameTestState.`mta progress varbits sit on Perm varps`() =
        runGameTest {
            for (id in PROGRESS_VARBITS) {
                val varbit = cacheTypes.varbits.getValue(id)
                val base = cacheTypes.varps.getValue(varbit.varpId)
                assertTrue(base.scope == VarpLifetime.Perm) {
                    "varbit $id (${varbit.internalName}) is on ${base.scope} varp ${base.internalName}"
                }
            }
        }

    @Test
    fun GameTestState.`logging out inside the graveyard keeps the room's items and position`() =
        runGameTest(MtaGraveyardScript::class) {
            allocZoneCollision(GRAVEYARD)
            player.teleport(GRAVEYARD)
            player.clearInv()
            advance(ticks = 1)
            val banana = obj("banana")
            player.inv[0] = InvObj(banana, 1)
            player.inv[1] = InvObj(banana, 1)
            advance(ticks = 1)

            relog()
            assertEquals(GRAVEYARD, player.coords)
            assertEquals(2, player.inv.count(banana))
        }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private companion object {
        /** In the Creature Graveyard (level 1), as MtaGraveyardTest. */
        val GRAVEYARD = CoordGrid(3363, 9636, 1)

        /**
         * magictraining_points_tele/alchem/encha/grave, entra_noob, grave_bone1count/2count,
         * enchan_orbtotal, alchem_coinreward, bonespeaches, ench_convcount.
         */
        val PROGRESS_VARBITS = listOf(1485, 1486, 1488, 1489, 1499, 1500, 1501, 1503, 1504, 1505, 1506)
    }
}
