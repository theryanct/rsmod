package org.rsmod.content.travel.mushtrees

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Mycelium Transportation System (Wiki "Mycelium Transportation System"): using a Magic
 * Mushtree marks it found and opens the network; a found tree's button travels there (Shortest Path
 * destinations), one not yet found is refused, and what was found is saved. The buttons are cache
 * pause buttons, so a click is the client's resume_pausebutton through the real handler.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MyceliumNetworkTest {
    class Deps @Inject constructor(val resume: ResumePauseButtonHandler)

    @Test
    fun GameTestState.`using a mushtree finds it and opens the network`() =
        runGameTest(MyceliumNetwork::class) {
            useStickySwampTree()
            assertTrue(MyceliumNetwork.isFound(player, Mushtree.StickySwamp)) { "Sticky Swamp not found after Use" }
            for (other in Mushtree.entries - Mushtree.StickySwamp) {
                assertTrue(!MyceliumNetwork.isFound(player, other)) { "${other.title} found without a visit" }
            }
            assertModalOpen(MushtreeInterfaces.network)
        }

    @Test
    fun GameTestState.`a found tree's button travels there`() =
        runInjectedGameTest(Deps::class, null, MyceliumNetwork::class) { deps ->
            allocZoneCollision(Mushtree.VerdantValley.dest)
            player.setVarp(MushtreeVarps.found, Mushtree.VerdantValley.bit)
            useStickySwampTree()
            click(deps, Mushtree.VerdantValley)
            advance(ticks = MyceliumNetwork.TRAVEL_TICKS + 2)
            assertEquals(Mushtree.VerdantValley.dest, player.coords)
        }

    @Test
    fun GameTestState.`a tree not yet found is refused`() =
        runInjectedGameTest(Deps::class, null, MyceliumNetwork::class) { deps ->
            useStickySwampTree()
            val start = player.coords
            click(deps, Mushtree.MushroomMeadow)
            val messages = ArrayList<String>()
            repeat(MyceliumNetwork.TRAVEL_TICKS + 2) {
                advance(ticks = 1)
                messages += client.filterIsInstance<MessageGame>().map { it.message }
            }
            assertTrue("You haven't found that Magic Mushtree yet." in messages) { "messages: $messages" }
            assertEquals(start, player.coords)
        }

    @Test
    fun GameTestState.`found trees survive a relog`() =
        runGameTest(MyceliumNetwork::class) {
            val varp = cacheTypes.varps.values.first { it.internalName == "mycelium_found" }
            assertTrue(varp.id == VARP_ID) { "mycelium_found is varp ${varp.id}" }
            assertTrue(varp.scope == VarpLifetime.Perm) { "mycelium_found is ${varp.scope}" }
            useStickySwampTree()
            assertTrue(MyceliumNetwork.isFound(player, Mushtree.StickySwamp)) { "not found before the relog" }
            relog()
            assertTrue(MyceliumNetwork.isFound(player, Mushtree.StickySwamp)) { "lost on relog" }
        }

    /**
     * Data check (passes without the binding): each tree's cache placement holds its Use loc, and
     * every arrival tile is walkable on the real map.
     */
    @Test
    fun GameTestState.`each tree and arrival sits where the network expects`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val bad = ArrayList<String>()
            for (tree in Mushtree.entries) {
                val id = if (tree == Mushtree.HouseOnTheHill) TRUNK1 else TRUNK3
                if (advanced.readOnly.locRegistry.findType(tree.loc, id) == null) bad += "no loc $id at ${tree.loc}"
                if (!walkable(real, tree.dest)) bad += "${tree.title} arrival ${tree.dest} is not walkable"
            }
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    /** Stands west of the Sticky Swamp tree (its forced approach side) and uses it. */
    private fun GameTestScope.useStickySwampTree() {
        val tree = placeMapLoc(Mushtree.StickySwamp.loc, MushtreeLocs.trunk3)
        player.teleport(STICKY_SWAMP_WEST)
        advance(ticks = 1)
        player.opLoc1(tree)
        advanceUntil({ player.ui.containsModal(MushtreeInterfaces.network) }, timeoutTicks = 10) {
            "the network did not open; at ${player.coords}"
        }
    }

    /** The client's resume_pausebutton for [tree]'s button (a static button: sub -1). */
    private fun GameTestScope.click(deps: Deps, tree: Mushtree) {
        val button = tree.button()
        client.queue(deps.resume, ResumePauseButton(CombinedId(button.interfaceId, button.component), -1))
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    private companion object {
        /** fossil_magic_mushtree_trunk1 / trunk3 cache ids. */
        const val TRUNK1 = 30920
        const val TRUNK3 = 30924
        /** The custom varp's id (.data/symbols/varp.sym; skilling overflow range). */
        const val VARP_ID = 65488
        /** Shortest Path's Sticky Swamp origin, west of the tree. */
        val STICKY_SWAMP_WEST = CoordGrid(3676, 3755, 0)
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
