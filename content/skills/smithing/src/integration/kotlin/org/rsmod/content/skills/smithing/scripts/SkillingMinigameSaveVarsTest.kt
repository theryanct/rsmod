package org.rsmod.content.skills.smithing.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.type.varp.VarpLifetime

/**
 * Save-level relog check for the skilling minigames' custom save varps (ids from
 * .data/symbols/varp.sym): each is Perm and a value written to it survives relog(). Covers the
 * minigames whose modules have no integration suite of their own (Mahogany Homes, Motherlode Mine)
 * plus Tempoross and Blast Furnace. A `temporary = true` added to any of these builds fails here.
 */
class SkillingMinigameSaveVarsTest {
    @Test
    fun GameTestState.`skilling minigame save varps are Perm and survive a relog`() =
        runGameTest {
            val varps = SAVE_VARPS.map { cacheTypes.varps.getValue(it) }
            for (varp in varps) {
                assertTrue(varp.scope == VarpLifetime.Perm) { "varp ${varp.id} (${varp.internalName}) is ${varp.scope}" }
            }
            for ((i, varp) in varps.withIndex()) player.setVarp(varp, 100 + i)
            relog()
            for ((i, varp) in varps.withIndex()) {
                assertTrue(player.vars[varp] == 100 + i) {
                    "varp ${varp.id} (${varp.internalName}) ${player.vars[varp]} != ${100 + i} after relog"
                }
            }
        }

    private companion object {
        val SAVE_VARPS: List<Int> =
            listOf(65540) + // tempoross_permits
                (65541..65558) + // bf_coffer + pot/dispenser stores
                listOf(65979) + // bf_foreman_until
                (65559..65565) + // mh_points, mh_contract, mh_display, mh_sack_*
                (65666..65673) // motherlode_sack_*, motherlode_pending, motherlode_flags
    }
}
