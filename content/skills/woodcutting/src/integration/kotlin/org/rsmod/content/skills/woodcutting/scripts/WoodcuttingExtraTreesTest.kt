package org.rsmod.content.skills.woodcutting.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.woodcutting.scripts.MiscellaniaNpcTrees
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeRespawnTime
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Trees bound from the op_coverage baseline: the Deadman multiloc yew/magic bases (cache: children
 * yewtree / magictree, stumps yew_tree_stump_new / magic_tree_stump_new) and the two trees Leif and
 * Kjallak are felling (OSRS Wiki: chopping only prints a message).
 */
class WoodcuttingExtraTreesTest {
    @Test
    fun GameTestState.`deadman multiloc tree bases are bound like their trees`() =
        runGameTest(Woodcutting::class) {
            val yewBase = locType("deadman_yewtree")
            val magicBase = locType("deadman_magictree")
            assertTrue(yewBase.isContentType(content.tree)) { "deadman_yewtree is not a tree" }
            assertTrue(magicBase.isContentType(content.tree)) { "deadman_magictree is not a tree" }
            assertEquals(objs.yew_logs.id, yewBase.param(params.skill_productitem).id)
            assertEquals(objs.magic_logs.id, magicBase.param(params.skill_productitem).id)
            assertEquals(locType("yew_tree_stump_new").id, yewBase.param(params.next_loc_stage).id)
            assertEquals(locType("magic_tree_stump_new").id, magicBase.param(params.next_loc_stage).id)
        }

    @Test
    fun GameTestState.`chop deadman yew base gives yew logs and xp and leaves the yew stump`() =
        runGameTest(Woodcutting::class) {
            // Noted logs stack, so the inventory never fills during the long chop to the stump.
            player.setFeature(Feature.NotedGathering, true)
            player.setFeature(Feature.AutoResumeGathering, false)
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            val type = locType("deadman_yewtree")
            val stump = locType("yew_tree_stump_new")
            // The base's own params (the multiloc child yewtree has the same ones).
            assertEquals(stump.id, type.param(params.next_loc_stage).id)
            val tree = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
            player.teleport(tree.coords.translateX(-1))
            player.clearInv()

            player.righthand = InvObj(objs.bronze_axe)
            player.stats[stats.woodcutting] = 60
            val xpBefore = player.statMap.getFineXP(stats.woodcutting)
            player.opLoc1(tree)
            advance(ticks = 3)

            random.next = 0 // Guarantee the log roll.
            random.then = 1 // Bird nest roll misses.
            advance(ticks = 1)
            val logs = objTypes[objs.yew_logs]
            val note = objTypes.cert(logs)
            assertTrue(player.inv.count(logs) + player.inv.count(note) == 1) { "expected one yew log" }
            assertEquals(1750, player.statMap.getFineXP(stats.woodcutting) - xpBefore) // 175 xp
            val controller = conRepo.findExact(tree.coords)
            assertNotNull(controller)

            // Every roll until the forced cut reads 255: the log roll (randomDouble 2.55) always
            // misses, so no logs and no nest roll; the run is the same on every seed.
            random.fill(value = 255, count = controller.durationStart * 2)
            advance(ticks = controller.durationStart - 1)
            assertTrue(player.inv.count(logs) + player.inv.count(note) == 1) { "unpinned log during the chop" }
            random.next = 0 // Guarantee the log roll.
            random.then = 1 // Bird nest roll misses.
            player.actionDelay = mapClock.cycle // Force a log cut this tick.
            advance(ticks = 1)
            assertExists(tree.coords, stump)
            assertDoesNotExist(tree)

            advance(ticks = type.treeRespawnTime)
            assertExists(tree)
        }

    @Test
    fun GameTestState.`leif's maple only prints the busy message`() =
        runGameTest(Woodcutting::class, MiscellaniaNpcTrees::class) {
            busyTree("misc_dummy_mapletree", 45, "Lumberjack Leif is already chopping that down.")
        }

    @Test
    fun GameTestState.`kjallak's teak only prints the busy message`() =
        runGameTest(Woodcutting::class, MiscellaniaNpcTrees::class) {
            busyTree("misc_dummy_teaktree", 35, "Carpenter Kjallak is already chopping that down.")
        }

    private fun GameTestScope.locType(name: String) = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.busyTree(name: String, level: Int, message: String) {
        val type = locType(name)
        val tree = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(tree.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.rune_axe)
        player.stats[stats.woodcutting] = level
        val xpBefore = player.statMap.getFineXP(stats.woodcutting)
        player.opLoc1(tree)
        // advance() clears captured messages every tick, so check each tick.
        var busySeen = false
        var swingSeen = false
        repeat(6) {
            advance(ticks = 1)
            if (runCatching { assertMessageSent(message) }.isSuccess) busySeen = true
            if (runCatching { assertMessageSent("You swing your axe at the tree.") }.isSuccess) {
                swingSeen = true
            }
        }
        assertTrue(busySeen) { "no \"$message\" within 6 ticks" }
        assertTrue(!swingSeen) { "chopping $name swung the axe" }
        assertTrue(player.inv.isEmpty()) { "chopping $name gave items" }
        assertEquals(xpBefore, player.statMap.getFineXP(stats.woodcutting))
        assertExists(tree)
    }
}
