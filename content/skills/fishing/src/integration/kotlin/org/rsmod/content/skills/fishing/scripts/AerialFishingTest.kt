package org.rsmod.content.skills.fishing.scripts

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.righthand
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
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
            player.opNpc1(spot)
            val tench = firstObjType { it.internalName == "golden_tench" }
            // Levels 43/35 only allow bluegill; the 1/20,000 golden tench replaces it (seeded rolls).
            advanceUntil({ player.inv.count(bluegill) + player.inv.count(tench) > 0 }, timeoutTicks = 10) {
                val hand = player.righthand?.let { objTypes[it].internalName }
                "no bluegill: hand=$hand worms=${player.inv.count(worm)} at ${player.coords} spot ${spot.coords}"
            }
            assertEquals(1, player.inv.count(bluegill) + player.inv.count(tench))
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
            val text = "You need some bait to send your cormorant out: king worms or fish offcuts."
            assertTrue(advanceSeeing(text, ticks = 6)) { "no bait message; at ${player.coords}" }
            assertEquals("aerial_fishing_gloves_bird", objTypes[player.righthand!!].internalName)
        }

    private fun GameTestScope.setUp(): Npc {
        val type = npcTypes.values.first { it.internalName == "fishing_spot_aerial" }
        val npc = spawnNpc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(npc.coords.translateX(-2))
        player.clearInv()
        player.setFeature(Feature.NotedGathering, false) // Count the unnoted catch.
        player.righthand = InvObj(firstObjType { it.internalName == "aerial_fishing_gloves_bird" })
        player.stats[stats.fishing] = 43
        player.stats[stats.hunter] = 35
        return npc
    }

    /** Advances up to [ticks], true once a game message containing [text] is seen (they live one tick). */
    private fun GameTestScope.advanceSeeing(text: String, ticks: Int): Boolean {
        repeat(ticks) {
            advance()
            if (client.filterIsInstance<MessageGame>().any { text in it.message }) return true
        }
        return false
    }
}
