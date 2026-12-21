package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.GangplankFallback
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.quests.deserttreasure.DesertTreasure
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyBook
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.touristtrap.TouristTrap
import org.rsmod.content.quests.touristtrap.TouristTrap.Companion.TOURIST_TRAP
import org.rsmod.content.quests.touristtrap.TtCamp
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Landings that once put the player in open air or inside a rock. Open air counts as walkable, so a "walkable" check
 * passes there: each test uses the real object and then routes, on the real map, from where the player landed to a tile
 * beside the next object. tools/ci/arrival_floors.py checks the fixed landings it can trace on the map alone.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LandingFloorsTest {
    /** Keep Le Faye: the crate's twin (merlincrate_empty2) stands at 2779,3401,0, in the store behind the double doors. */
    @Test
    fun GameTestState.`merlin's crate lands in the keep's store, by its doors`() {
        val real = realMap()
        runPlaythrough(
            playthrough(MERLINS_CRYSTAL, MerlinsCrystal::class) {
                forceState(MerlinsCrystal.KEEP)
                locOp("merlincrate_empty", "Hide-in", near = CoordGrid(2801, 3442, 0), options = listOf("Yes.", "Yes."), radius = 2, expectDialogue = true)
                walksTo(real, CoordGrid(2777, 3400, 0), "the store's double doors")
            }
        )
    }

    /** The journal sends the player up on both floors below Mordred's, and not from outside the walls. */
    @Test
    fun GameTestState.`merlin's journal knows the player is inside the keep`() {
        runPlaythrough(
            playthrough(MERLINS_CRYSTAL, MerlinsCrystal::class) {
                forceState(MerlinsCrystal.KEEP)
                for ((at, inside) in listOf(CoordGrid(2778, 3401, 0) to true, CoordGrid(2767, 3403, 1) to true, CoordGrid(2785, 3395, 0) to false)) {
                    standAt(at, teleport = true)
                    server("journal at $at, inside the keep: $inside") { player ->
                        val shown = QuestJournalText.currentText(player, MERLINS_CRYSTAL.listRow)
                        check(player.coords == at) { "stood at ${player.coords}, not $at" }
                        check(shown.isNotBlank() && ("Climb to the top floor" in shown) == inside) { "at $at the journal says: $shown" }
                    }
                }
            }
        )
    }

    /**
     * Glough's guards: the cell beside Charlie's (2464,3495), on its blocked floor; its door has no options. Closed on
     * the 7th page (Charlie's first line in the cell), the player is let out as the King does (rsmod-backlog#1287,
     * GrandTreeCellTest), so the cell is checked by its scene: Charlie speaks through the bars from his own cell.
     */
    @Test
    fun GameTestState.`the grand tree's arrest puts the player in the cell beside charlie`() {
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                forceState(GrandTree.JOURNAL)
                give("grandtree_journal")
                talkAndClose("grandtree_glough", closeAfter = 7)
                expectHeard("So they got you as well?")
                server("let out beside the cell") { player ->
                    check(player.coords == CoordGrid(2466, 3496, 3)) { "at ${player.coords}, not let out at 2466,3496,3" }
                }
            }
        )
    }

    @Test
    fun GameTestState.`desert treasure's ice ledge leads to the small gate`() {
        val real = realMap()
        runPlaythrough(
            playthrough(DESERT_TREASURE, DesertTreasure::class, DesertTreasureIce::class) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                setVarbit("fd_icewarrior_subquest", DesertTreasureIce.KAMIL_DEAD)
                give("death_spikedboots")
                wear("death_spikedboots")
                standAt(CoordGrid(2837, 3802, 0), teleport = true)
                locOp("trollrescue_blankmodel", "Use", near = CoordGrid(2837, 3804, 0))
                walksTo(real, CoordGrid(2854, 3807, 1), "the small ice gate")
            }
        )
    }

    @Test
    fun GameTestState.`ghosts ahoy's gangplank leads to the first stepping rock`() {
        val real = realMap()
        runPlaythrough(
            playthrough(GHOSTS_AHOY, GhostsAhoy::class, GhostsAhoyBook::class) {
                locOp("ahoy_gangplank_shipwreck_on", "Cross", near = CoordGrid(3605, 3546, 1), radius = 1)
                walksTo(real, CoordGrid(3605, 3550, 0), "the first rock")
            }
        )
    }

    @Test
    fun GameTestState.`tourist trap's rock leads to the cliff's way down`() {
        val real = realMap()
        runPlaythrough(
            playthrough(TOURIST_TRAP, TouristTrap::class, TtCamp::class) {
                pinRandom(1) // the climb's fall roll (0 falls)
                locOp("tourtrap_qip_climb_rock_1", "Climb", near = CoordGrid(3281, 3037, 0), radius = 1)
                walksTo(real, CoordGrid(3274, 3039, 0), "the climb down")
            }
        )
    }

    @Test
    fun GameTestState.`dream mentor's crawl out leads to the mine's ladder`() {
        val real = realMap()
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class) {
                locOp("dream_cave_wall_entrance", "Crawl-through", near = CoordGrid(2341, 10355, 2), radius = 2)
                walksTo(real, CoordGrid(2330, 10352, 2), "the mine's ladder")
            }
        )
    }

    /** Ardougne's ship to Brimhaven, on and off: the plank's halves stand at 2683,3265,0 and 2683,3264,1. */
    @Test
    fun GameTestState.`ardougne's gangplank leads onto the ship and back`() {
        val real = realMap()
        runPlaythrough(
            playthrough(MERLINS_CRYSTAL, TransportFallback::class, GangplankFallback::class) {
                // GangplankFallback looks up the plank's other half, which a test world doesn't hold by itself.
                preloadZone(CoordGrid(2683, 3265, 0), radius = 2)
                preloadZone(CoordGrid(2683, 3264, 1), radius = 2)
                locOp("brimhavenshipplank_on", "Cross", near = CoordGrid(2683, 3265, 0), radius = 1)
                walksTo(real, CoordGrid(2683, 3263, 1), "the ship's side of the plank")
                locOp("brimhavenshipplank_off", "Cross", near = CoordGrid(2683, 3264, 1), radius = 1)
                walksTo(real, CoordGrid(2683, 3266, 0), "the dock's side of the plank")
            }
        )
    }

    private fun GameTestState.realMap(): CollisionFlagMap = checkNotNull(realCollision()) { "no real map loaded" }

    /** The player can walk, from where they stand, exactly onto [to]. */
    private fun PlaythroughBuilder.walksTo(real: CollisionFlagMap, to: CoordGrid, what: String) {
        server("walks on to $what") { player ->
            val at = player.coords
            check(at.level == to.level) { "landed on $at: $what is on level ${to.level}" }
            val route =
                RouteFinding(real).findRoute(level = at.level, srcX = at.x, srcZ = at.z, destX = to.x, destZ = to.z, moveNear = false)
            check(route.success && !route.alternative) { "landed on $at: no way on foot to $what ($to)" }
        }
    }
}
