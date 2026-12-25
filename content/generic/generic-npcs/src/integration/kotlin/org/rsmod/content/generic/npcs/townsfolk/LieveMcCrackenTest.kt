package org.rsmod.content.generic.npcs.townsfolk

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * Lieve McCracken by the Kraken Cove (townsfolk/LieveMcCracken.kt): her Talk-to opens her dialogue (Transcript:Lieve
 * McCracken), where the op coverage gate found it doing nothing.
 */
class LieveMcCrackenTest {
    @Test
    fun GameTestState.`talk-to opens her dialogue`() =
        runGameTest(LieveMcCrackenScript::class) {
            for (tile in listOf(LIEVE, BESIDE)) allocZoneCollision(tile)
            val type = checkNotNull(npcTypes.values.firstOrNull { it.internalName == "slayer_kraken_cove_lieve" }) { "no npc type" }
            val lieve = spawnNpc(LIEVE, type)
            player.teleport(BESIDE)
            player.opNpc1(lieve)
            var ticks = 0
            while (player.activeCoroutine?.isSuspended != true && ticks++ < OPEN_TICKS) advance()
            check(player.activeCoroutine?.isSuspended == true) { "her dialogue didn't open in $OPEN_TICKS ticks; at ${player.coords}" }
        }

    private companion object {
        /** Wiki infobox map: 2280,3609. */
        val LIEVE = CoordGrid(2280, 3609, 0)
        val BESIDE = CoordGrid(2281, 3609, 0)
        const val OPEN_TICKS = 5
    }
}
