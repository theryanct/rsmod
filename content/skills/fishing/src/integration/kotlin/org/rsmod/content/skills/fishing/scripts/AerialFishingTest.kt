package org.rsmod.content.skills.fishing.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/** Aerial fishing (Wiki): bait + cormorant -> a guaranteed catch; 11.5 Fishing / 16.5 Hunter xp. */
class AerialFishingTest {
    @Test
    fun GameTestState.`the cormorant returns a bluegill for a king worm`() =
        runGameTest(AerialFishing::class) {
            val spot = setUp()
            val worm = firstObjType { it.internalName == "king_worm" }
            val bluegill = firstObjType { it.internalName == "aerial_fishing_bluegill" }
            player.inv[0] = InvObj(worm, 2)
            val fishXp = player.statMap.getFineXP(stats.fishing)
            val hunterXp = player.statMap.getFineXP(stats.hunter)
            random.next = 0 // Fish roll: bluegill.
            random.then = 1 // No golden tench.
            random.then = 1 // No molch pearl.
            player.opNpc1(spot)
            advanceUntil({ player.inv.count(bluegill) > 0 }, timeoutTicks = 10)
            assertEquals(1, player.inv.count(bluegill))
            assertEquals(1, player.inv.count(worm))
            assertEquals(115, player.statMap.getFineXP(stats.fishing) - fishXp)
            assertEquals(165, player.statMap.getFineXP(stats.hunter) - hunterXp)
            assertEquals("aerial_fishing_gloves_bird", objTypes[player.righthand!!].internalName)
        }

    @Test
    fun GameTestState.`no bait, no cast`() =
        runGameTest(AerialFishing::class) {
            val spot = setUp()
            player.opNpc1(spot)
            advance(ticks = 3)
            assertMessageSent("You need some bait to send your cormorant out: king worms or fish offcuts.")
            assertEquals("aerial_fishing_gloves_bird", objTypes[player.righthand!!].internalName)
        }

    private fun GameTestScope.setUp(): Npc {
        val type = npcTypes.values.first { it.internalName == "fishing_spot_aerial" }
        val npc = spawnNpc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(npc.coords.translateX(-2))
        player.clearInv()
        player.righthand = InvObj(firstObjType { it.internalName == "aerial_fishing_gloves_bird" })
        player.stats[stats.fishing] = 43
        player.stats[stats.hunter] = 35
        return npc
    }
}
