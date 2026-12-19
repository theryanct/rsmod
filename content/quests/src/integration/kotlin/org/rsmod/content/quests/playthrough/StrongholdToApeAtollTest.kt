package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.map.CoordGrid

/**
 * The way to Ape Atoll (theryanct/rsmod-backlog#1313), on the real map with every live script: in by the
 * Gnome Stronghold's gate and the Grand Tree's doors, which stayed shut, then Daero, Waydar and Lumdo.
 */
@Execution(ExecutionMode.SAME_THREAD)
class StrongholdToApeAtollTest {
    @Test
    fun GameTestState.`from outside the stronghold to ape atoll, the snake pit, and home`() = world { bot ->
        for (name in listOf("The Grand Tree", "Monkey Madness I")) {
            val quest = BuiltQuests.all.first { it.name == name }
            player.setQuestState(quest, quest.complete)
            player.applyCompletionVars(quest)
        }
        bot.run("tele 2461 3382 0")
        bot.click("loc gnome_areagate Open", CoordGrid(2461, 3385, 0))
        bot.walk(CoordGrid(2465, 3491, 0))
        bot.click("loc treedoorl Open", CoordGrid(2465, 3493, 0))
        bot.click("loc grandtree_ladderbottom Climb-up", CoordGrid(2466, 3494, 1), slack = 2) // Straight up, from whichever side.
        bot.walk(CoordGrid(2483, 3487, 1))
        bot.person("mm_daero", CoordGrid(2392, 9888, 0))
        bot.person("mm_waydar", CRASH_ISLAND)
        bot.person("mm_lumdo", CoordGrid(2801, 2706, 0))
        bot.person("mm_lumdo", CRASH_ISLAND)
        bot.walk(PIT_MOUTH)
        bot.click("loc 100_ilm_snakepit_entrance Enter \"Yes, I'm as hard as nails.\"", CoordGrid(3023, 5487, 0))
        bot.click("loc 100_ilm_light_streaming_with_rope Climb", PIT_MOUTH)
        bot.walk(CRASH_ISLAND)
        bot.person("mm_waydar", CoordGrid(2393, 3465, 0))
        bot.walk(CoordGrid(2461, 3385, 0))
        bot.click("loc gnome_areagate Open", CoordGrid(2461, 3382, 0))
    }

    /** Before The Grand Tree: it starts with King Narnode, behind both. */
    @Test
    fun GameTestState.`a new player gets to king narnode and out again`() = world { bot ->
        bot.run("tele 2461 3382 0")
        bot.click("loc gnome_areagate Open", CoordGrid(2461, 3385, 0))
        bot.walk(CoordGrid(2466, 3491, 0))
        bot.click("loc treedoorr Open", CoordGrid(2466, 3493, 0))
        val talk = bot.run("npc grandtree_narnode_2ops Talk-to")
        check("King Narnode" in talk) { "no talk with King Narnode: $talk" }
        bot.run("close")
        bot.walk(CoordGrid(2466, 3493, 0))
        bot.click("loc treedoorr Open", CoordGrid(2466, 3491, 0))
        bot.walk(CoordGrid(2461, 3385, 0))
        bot.click("loc gnome_areagate Open", CoordGrid(2461, 3382, 0))
    }

    /** Every row of the table for these three, each from its own tile. */
    @Test
    fun GameTestState.`the gate and the tree's doors open from every side they list`() = world { bot ->
        val text = checkNotNull(this@StrongholdToApeAtollTest.javaClass.classLoader.getResourceAsStream(OPEN)) { "no $OPEN" }.bufferedReader().use { it.readText() }
        val rows = text.lines().map { it.split('\t') }.filter { it[0] in setOf("190", "1967", "1968") }
        check(rows.size == 14) { "${rows.size} rows, not 14" }
        val shut =
            rows.mapNotNull { row ->
                val n = row.subList(2, 8).map { it.toInt() }
                val from = CoordGrid(n[0], n[1], n[2])
                val to = CoordGrid(n[3], n[4], n[5])
                bot.run("close")
                bot.run("tele ${from.x} ${from.z} ${from.level}")
                val said = bot.run("loc ${row[10]} ${row[1]}")
                if (player.coords == to) null else "${row[10]} from $from: at ${player.coords}, not $to: $said"
            }
        check(shut.isEmpty()) { "${shut.size} stay shut:\n" + shut.joinToString("\n") }
    }

    private class Bot(private val scope: GameTestScope, private val session: BotSession) {
        fun run(line: String): String = session.handle(line).also { repeat(4) { scope.advance() } }

        /** Someone may stand on the tile itself, so one tile off counts; the next click shows the place is reached. */
        fun walk(to: CoordGrid) = expect(run("walk ${to.x} ${to.z} ${to.level}"), "walk to $to", to, slack = 1)

        fun click(line: String, lands: CoordGrid, slack: Int = 0) = expect(run(line), line, lands, slack)

        /** Naming a quest again makes a fresh runner, which takes the [npc] nearest the player and not the last one used. */
        fun person(npc: String, lands: CoordGrid) {
            run("quest \"Monkey Madness I\"")
            click("npc $npc Travel", lands)
        }

        private fun expect(said: String, line: String, to: CoordGrid, slack: Int) {
            val at = scope.player.coords
            println("APE-ATOLL $line: at $at")
            check(at.level == to.level && at.chebyshevDistance(to) <= slack) { "$line: at $at, not $to: $said\n${session.handle("look 8")}" }
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        PlaythroughMode.reset()
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val real = checkNotNull(mapLocs) { "no real objects" }
                val map = checkNotNull(realCollision) { "no real collision" }
                val session = BotSession(this, deps, real, map, File("."))
                repeat(16) { advance() }
                body(Bot(this, session))
            }
        } finally {
            PlaythroughMode.reset()
        }
    }

    private companion object {
        val CRASH_ISLAND = CoordGrid(2893, 2725, 0)
        val PIT_MOUTH = CoordGrid(2921, 2720, 0)
        const val OPEN = "org/rsmod/content/generic/locs/transports/loc_transports_open.tsv"
    }
}
