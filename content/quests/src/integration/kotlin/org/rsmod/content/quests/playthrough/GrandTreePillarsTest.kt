package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding

/**
 * Glough's watchtower (rsmod-backlog#1315), on the real map with real clicks: the tree in Glough's house put the player
 * in the air outside the platform's fence, with the pillars and the trapdoor out of reach inside it. The playthrough puts
 * the player beside each of them, so it can't see that.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreePillarsTest {
    @Test
    fun GameTestState.`up the tree the four twigs open the trapdoor to the tunnels`() =
        upTheTree(GrandTree.TWIGS) { bot ->
            for (twig in TWIGS) {
                val said = bot.use(twig, twig)
                assertFalse(bot.carries(twig)) { "the $twig twig isn't on its pillar (at ${player.coords}): $said" }
            }
            assertTrue("state ${GrandTree.TRAPDOOR}" in bot.run("state")) { "the trapdoor didn't open: ${bot.run("state")}" }
            val said = bot.run("loc grandtree_trapdoortoweropen Climb-down")
            assertTrue(player.coords.z > UNDERGROUND) { "not in the tunnels but at ${player.coords}: $said" }
        }

    @Test
    fun GameTestState.`a twig on another pillar stays with the player`() =
        upTheTree(GrandTree.TWIGS) { bot ->
            for ((index, twig) in TWIGS.withIndex()) {
                val said = bot.use(twig, TWIGS[(index + 1) % TWIGS.size])
                assertTrue("doesn't seem to fit this pillar" in said) { "the $twig twig on the wrong pillar: $said" }
                assertTrue(bot.carries(twig)) { "the $twig twig is gone" }
            }
            assertTrue("state ${GrandTree.TWIGS}" in bot.run("state"))
        }

    @Test
    fun GameTestState.`before their step the pillars take nothing and the trapdoor stays shut`() =
        upTheTree(GrandTree.ORDER) { bot ->
            for (twig in TWIGS) {
                val said = bot.use(twig, twig)
                assertTrue("Nothing interesting happens" in said) { "the $twig twig, too early: $said" }
                assertTrue(bot.carries(twig)) { "the $twig twig is gone" }
            }
            bot.run("loc grandtree_trapdoortoweropen Climb-down")
            assertEquals(2, player.coords.level) { "through the trapdoor too early, at ${player.coords}" }
            assertTrue("state ${GrandTree.ORDER}" in bot.run("state"))
        }

    /** Down lands in Glough's house: the tree is in reach again from there. */
    @Test
    fun GameTestState.`down the tree and up again`() =
        upTheTree(GrandTree.TWIGS) { bot ->
            val down = bot.run("loc mm2_glough_branch_down_multi Climb-down")
            assertEquals(1, player.coords.level) { "not down but at ${player.coords}: $down" }
            val up = bot.run("loc grandtree_climbtree Climb-up")
            assertEquals(2, player.coords.level) { "not up again but at ${player.coords}: $up" }
            bot.use("t", "t")
            assertFalse(bot.carries("t")) { "the pillar is out of reach from ${player.coords}" }
        }

    /** Saves from the old landing, in the air round the platform; one on the platform itself stays where it is. */
    @Test
    fun GameTestState.`a player who logs in beside the platform is put on it`() {
        val real = checkNotNull(realCollision()) { "no real map" }
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                expectLoginRelocation(2480..2495, 3456..3471, LANDING, "a save from when the tree led outside the fence", level = 2)
                forceState(GrandTree.TWIGS)
                for (at in listOf(CoordGrid(2484, 3463, 2), CoordGrid(2483, 3463, 2), CoordGrid(2495, 3456, 2), CoordGrid(2486, 3468, 2))) {
                    standAt(at, teleport = true)
                    relog()
                    server("on the platform, beside the pillars") { player ->
                        val c = player.coords
                        check(c == LANDING) { "from $at the login led to $c, not $LANDING" }
                        val route = RouteFinding(real).findRoute(c.level, c.x, c.z, 2487, 3466, moveNear = false)
                        check(route.success && !route.alternative) { "no way on foot from $c to the pillars" }
                    }
                }
            }
        )
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                forceState(GrandTree.TWIGS)
                val on = CoordGrid(2487, 3466, 2)
                standAt(on, teleport = true)
                relog()
                server("still where the player stood") { check(it.coords == on) { "at ${it.coords}, not $on" } }
            }
        )
    }

    /** Probe (red branch only): the way round it on today's server, with the teleport command. */
    @Test
    fun GameTestState.`tip a teleport onto the platform gets a player on`() =
        world(GrandTree.TWIGS) { bot ->
            bot.run("tele 2486 3466 2")
            for (twig in TWIGS) println("TIP " + bot.use(twig, twig))
            println("TIP " + bot.run("loc grandtree_trapdoortoweropen Climb-down"))
            assertTrue(player.coords.z > UNDERGROUND)
        }

    /** In Glough's house with the four twigs, then up the tree with a real click. */
    private fun GameTestState.upTheTree(stage: Int, body: GameTestScope.(Bot) -> Unit) =
        world(stage) { bot ->
            bot.run("tele ${HOUSE.x} ${HOUSE.z} ${HOUSE.level}")
            val said = bot.run("loc grandtree_climbtree Climb-up")
            assertEquals(2, player.coords.level) { "not up the tree but at ${player.coords}: $said" }
            body(bot)
        }

    private fun GameTestState.world(stage: Int, body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val session = BotSession(this, deps, mapLocs, checkNotNull(realCollision) { "no real map" }, File("."))
                repeat(16) { advance() }
                val bot =
                    Bot { line ->
                        val said = session.handle(line)
                        repeat(3) { advance() }
                        said
                    }
                val agility = checkNotNull(deps.statTypes.types[PlaythroughNames.stat("agility")])
                player.setBaseLevel(agility, 25)
                player.setCurrentLevel(agility, 25)
                bot.run("quest Grand set $stage")
                for (twig in TWIGS) bot.run("give grandtree_twig$twig 1")
                body(bot)
            }
        } finally {
            PlaythroughMode.strict = strict
        }
    }

    private class Bot(private val handle: (String) -> String) {
        fun run(line: String): String = handle(line)

        /** Naming the quest again makes a fresh runner: it reports a message only when it differs from the last one. */
        fun use(twig: String, pillar: String): String {
            run("quest Grand")
            return run("use grandtree_twig$twig loc grandtree_pillar$pillar")
        }

        fun carries(twig: String): Boolean = "grandtree_twig$twig" in run("inv")
    }

    private companion object {
        val TWIGS = listOf("t", "u", "z", "o")
        val HOUSE = CoordGrid(2480, 3463, 1)
        val LANDING = CoordGrid(2486, 3465, 2)
        const val UNDERGROUND = 6400
    }
}
