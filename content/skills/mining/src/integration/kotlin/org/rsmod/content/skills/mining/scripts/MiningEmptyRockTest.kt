package org.rsmod.content.skills.mining.scripts

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockEmpty
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockOre
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid

/**
 * Wiki "Rocks (empty)": "Attempting to mine an empty rock prints the message {{mes|There is
 * currently no ore available in this rock.}}". Message only: no swing, no ore, no xp, no loop.
 */
class MiningEmptyRockTest {
    @Test
    fun GameTestState.`mine on the standard empty rocks gives only the no ore message`() =
        runGameTest(Mining::class) {
            val names = listOf("rocks1", "rocks2", "rocks3", "prif_mine_rocks1_empty", "ancient_essence_rock_empty")
            for ((i, name) in names.withIndex()) {
                setUpPlayer()
                val type = findLocTypes { it.internalName == name }.first()
                val rock = placeMapLoc(CoordGrid(0, 50, 50, 34 + 3 * i, 31), type)
                player.teleport(rock.coords.translateX(-1))
                assertMessageOnly(rock, name)
            }
        }

    @Test
    fun GameTestState.`mine on a runite rock it just depleted gives only the no ore message`() =
        runGameTest(Mining::class) {
            setUpPlayer()
            // Runite: 1200-tick respawn, so the empty rock is still there for the whole check.
            val runite = findLocTypes { it.internalName == "runiterock1" }.first()
            val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), runite)
            player.teleport(rock.coords.translateX(-1))
            val ore = objTypes[runite.rockOre]
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the ore success roll.
            advanceUntil({ player.inv.count(ore) > 0 }, timeoutTicks = 30)
            assertEquals(1, player.inv.count(ore))
            val emptyInfo =
                findLoc(rock.coords, runite.rockEmpty)
                    ?: error("runite rock didn't deplete: ${findLocs(rock.coords).toList()}")
            val empty = BoundLocInfo(emptyInfo, locTypes[emptyInfo])
            advanceUntil({ player.interaction == null && !player.isDelayed }, timeoutTicks = 10)
            player.clearInv()
            assertMessageOnly(empty, "depleted runiterock1")
        }

    private fun GameTestScope.setUpPlayer() {
        player.setFeature(Feature.ResourcesNeverDeplete, false)
        player.setFeature(Feature.NotedGathering, false)
        player.setFeature(Feature.AutoResumeGathering, false)
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = 99
    }

    /** Mine on [rock]: exactly the Wiki line, no swing line, no items, no xp, idle after. */
    private fun GameTestScope.assertMessageOnly(rock: BoundLocInfo, label: String) {
        val xpBefore = player.statMap.getFineXP(stats.mining)
        val messages = mutableListOf<String>()
        client.clear()
        player.opLoc1(rock)
        repeat(8) {
            advance()
            messages += client.filterIsInstance<MessageGame>().map { it.message }
        }
        assertTrue(messages.distinct() == listOf(EMPTY_ROCK)) { "$label: messages $messages" }
        assertTrue(player.statMap.getFineXP(stats.mining) == xpBefore) { "$label: gained xp" }
        assertTrue(player.inv.occupiedSpace() == 0) { "$label: got an item" }
        assertExists(rock)
        assertTrue(player.interaction == null && !player.isDelayed) { "$label: still busy" }
    }

    private companion object {
        const val EMPTY_ROCK = "There is currently no ore available in this rock."
    }
}
