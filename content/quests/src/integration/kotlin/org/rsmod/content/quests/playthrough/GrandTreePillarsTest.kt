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
import org.rsmod.map.CoordGrid

/**
 * The four pillars on Glough's watchtower (rsmod-backlog#1315), on the real map with real clicks: walls on the
 * platform's side kept every player from them. The playthrough puts the player beside each pillar, so it can't see that.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreePillarsTest {
    @Test
    fun GameTestState.`the four twigs open the trapdoor to the tunnels`() =
        onTheWatchtower(GrandTree.TWIGS) { session ->
            for (twig in TWIGS) {
                val said = session.use(twig, twig)
                assertFalse(session.carries(twig)) { "the $twig twig isn't on its pillar (at ${player.coords}): $said" }
            }
            assertTrue("state ${GrandTree.TRAPDOOR}" in session.run("state")) { "the trapdoor didn't open: ${session.run("state")}" }
            val said = session.run("loc grandtree_trapdoortoweropen Climb-down")
            assertTrue(player.coords.z > UNDERGROUND) { "not in the tunnels but at ${player.coords}: $said" }
        }

    @Test
    fun GameTestState.`a twig on another pillar stays with the player`() =
        onTheWatchtower(GrandTree.TWIGS) { session ->
            for ((index, twig) in TWIGS.withIndex()) {
                val said = session.use(twig, TWIGS[(index + 1) % TWIGS.size])
                assertTrue("doesn't seem to fit this pillar" in said) { "the $twig twig on the wrong pillar: $said" }
                assertTrue(session.carries(twig)) { "the $twig twig is gone" }
            }
            assertTrue("state ${GrandTree.TWIGS}" in session.run("state"))
        }

    @Test
    fun GameTestState.`before the king asks for the twigs' use the pillars take nothing`() =
        onTheWatchtower(GrandTree.ORDER) { session ->
            for (twig in TWIGS) {
                val said = session.use(twig, twig)
                assertTrue("Nothing interesting happens" in said) { "the $twig twig, too early: $said" }
                assertTrue(session.carries(twig)) { "the $twig twig is gone" }
            }
            assertTrue("state ${GrandTree.ORDER}" in session.run("state"))
        }

    /** Probe (red branch only): is there a way round it on today's server, with the teleport command? */
    @Test
    fun GameTestState.`tip standing on a pillar reaches the ones beside it`() =
        onTheWatchtower(GrandTree.TWIGS) { session ->
            session.run("tele 2486 3467 2")
            println("TIP " + session.use("t", "t"))
            println("TIP " + session.use("z", "z"))
            session.run("tele 2487 3467 2")
            println("TIP " + session.use("u", "u"))
            println("TIP " + session.use("o", "o"))
            println("TIP " + session.run("inv"))
            session.run("tele 2484 3463 2")
            println("TIP " + session.run("loc grandtree_trapdoortoweropen Climb-down"))
            assertTrue(player.coords.z > UNDERGROUND)
        }

    private fun GameTestState.onTheWatchtower(stage: Int, body: GameTestScope.(Bot) -> Unit) {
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
                bot.run("quest Grand set $stage")
                for (twig in TWIGS) bot.run("give grandtree_twig$twig 1")
                bot.run("tele ${PLATFORM.x} ${PLATFORM.z} ${PLATFORM.level}")
                assertEquals(PLATFORM, player.coords)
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
        val PLATFORM = CoordGrid(2484, 3463, 2)
        const val UNDERGROUND = 6400
    }
}
