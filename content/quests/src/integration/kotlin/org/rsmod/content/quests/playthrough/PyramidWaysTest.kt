package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.map.CoordGrid

/**
 * The ways to Azzanadra and back (Desert Treasure I), with every live script loaded and real clicks:
 * down through the pyramid's floors, back up the same way, and the tunnel at the back.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PyramidWaysTest {
    @Test
    fun GameTestState.`through every floor to azzanadra, who finishes the quest`() = world { bot ->
        player.setQuestState(quest, INSIDE)
        bot.down()
        bot.talkToAzzanadra()
    }

    /** The tunnel only leads in, so whoever stands in that room must be able to walk out at any stage. */
    @Test
    fun GameTestState.`out of azzanadra's room on foot at any stage`() = world { bot ->
        for (state in listOf(0, INSIDE, quest.complete)) {
            player.setQuestState(quest, state)
            bot.run("tele 3233 9313 0")
            bot.up()
        }
    }

    @Test
    fun GameTestState.`back out the way you came, without talking to azzanadra`() = world { bot ->
        player.setQuestState(quest, INSIDE)
        bot.down()
        bot.up()
    }

    @Test
    fun GameTestState.`the tunnel at the back opens once the quest is finished`() = world { bot ->
        for (state in listOf(0, INSIDE)) {
            player.setQuestState(quest, state)
            bot.run("tele 3233 2905 0")
            bot.click("walk 3233 2887", "loc desert_trasure_back_door_skew Enter", CoordGrid(3233, 2887, 0))
        }
        player.setQuestState(quest, quest.complete)
        bot.click("walk 3233 2887", "loc desert_trasure_back_door_skew Enter", CoordGrid(3233, 9313, 0))
        val portal = locTypes.types.values.first { it.internalName == "dt_portal" }
        bot.run("loc dt_portal ${portal.op.first { it != null }}")
        check(player.coords.z < 6400) { "the portal left the player at ${player.coords}" }
    }

    @Test
    fun GameTestState.`a player put inside the stronghold or beside king narnode can go on`() = world { bot ->
        bot.run("tele 2461 3385 0")
        bot.run("walk 2465 3491")
        check(player.coords == CoordGrid(2465, 3491, 0)) { "from inside the gate: ${player.coords}" }
        bot.run("tele 2465 3493 0")
        val talk = bot.run("npc grandtree_narnode_2ops Talk-to")
        check("King Narnode" in talk) { "no talk with King Narnode: $talk" }
    }

    private class Bot(val scope: GameTestScope, val session: BotSession) {
        fun run(line: String): String {
            val said = session.handle(line)
            repeat(3) { scope.advance() }
            println("PYRAMID > $line\n$said")
            return said
        }

        fun click(walk: String, op: String, to: CoordGrid) {
            run(walk)
            val from = scope.player.coords
            run(op)
            check(scope.player.coords == to) { "'$op' from $from: at ${scope.player.coords}, not $to" }
        }

        fun down() {
            run("tele 3233 2903 0")
            click("walk 3233 2900", "loc four_diamonds_door_1 Open", CoordGrid(3233, 2898, 0))
            click("walk 3233 2898", "loc desert_laddertop Climb-down", CoordGrid(2913, 4954, 3))
            click("walk 2909 4963 3", "loc desert_laddertop3_2 Climb-down", CoordGrid(2846, 4964, 2))
            click("walk 2845 4973 2", "loc desert_laddertop2_1 Climb-down", CoordGrid(2782, 4972, 1))
            click("walk 2783 4941 1", "loc desert_laddertop1_0 Climb-down", CoordGrid(3233, 9293, 0))
            click("walk 3233 9325", "loc dt_ancient_temple_door_open_mirror Open", CoordGrid(3233, 9323, 0))
        }

        fun up() {
            click("walk 3233 9323", "loc dt_ancient_temple_door_open_mirror Open", CoordGrid(3233, 9325, 0))
            click("walk 3233 9293", "loc desert_ladder0_1 Climb-up", CoordGrid(2783, 4941, 1))
            click("walk 2782 4972 1", "loc desert_ladder1_2 Climb-up", CoordGrid(2845, 4973, 2))
            click("walk 2846 4964 2", "loc desert_ladder2_3 Climb-up", CoordGrid(2909, 4965, 3))
            click("walk 2913 4954 3", "loc desert_ladder Climb-up", CoordGrid(3233, 2898, 0))
            click("walk 3233 2898", "loc four_diamonds_door_1 Open", CoordGrid(3233, 2900, 0))
        }

        fun talkToAzzanadra() {
            run("npc azzanadra Talk-to")
            repeat(10) { scope.advance() }
            val state = scope.player.questState(quest)
            check(state >= quest.complete) { "the quest is at $state after the talk, not ${quest.complete}" }
        }
    }

    private fun GameTestState.world(body: GameTestScope.(Bot) -> Unit) {
        val strict = PlaythroughMode.strict
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val session = BotSession(this, deps, mapLocs, realCollision, File("."))
                player.setBaseLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.hitpoints, 99)
                repeat(16) { advance() }
                body(Bot(this, session))
            }
        } finally {
            PlaythroughMode.strict = strict
        }
    }

    private companion object {
        val quest = BuiltQuests.all.first { it.name.startsWith("Desert Treasure") }
        /** All four diamonds placed: the pyramid is open (DesertTreasurePyramid.INSIDE). */
        const val INSIDE = 13
    }
}
