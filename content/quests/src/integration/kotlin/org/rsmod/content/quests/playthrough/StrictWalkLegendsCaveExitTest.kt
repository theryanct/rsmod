package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.doors.DoorScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1306 (Legends' Quest): strict play stops at step 142 (Take tall_reeds) after Ungadulu is freed. The
 * walker ends by the cave's exit (2769,9340) with no route to the reeds (its search hit the 300,000 cap). The exit is
 * a quest-code crossing ("Walk through" on shaman_entrance_cavel/r, LegendsQuest), which the walker doesn't know. Is a
 * player stuck there? No, if the exit works by clicking at that stage: this walks out that way in strict mode and
 * cuts a reed. Every click is real, and strict mode walks between them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkLegendsCaveExitTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /**
     * Where strict play was left at step 142 (run 50759359978) was 2769,9340: the old ungated crack moved the walker
     * one tile into the wall there. Since rsmod-backlog#1584 the crack is a real shortcut (96 Agility, Legends' Quest
     * done; 2764,9339 <-> 2770,9340), so nothing puts a player on that tile any more and its only way off is the
     * shortcut. The case starts on the shortcut's cave end instead, one tile east.
     */
    @Test
    fun GameTestState.`strict - out of the shaman's cave to the reeds from where strict play stopped`() =
        outToReeds(SHORTCUT_CAVE_END)

    /** Where step 142 started: just outside the flames, after walking through them. */
    @Test
    fun GameTestState.`strict - out of the shaman's cave to the reeds from outside the flames`() = outToReeds(OUTSIDE_FLAMES)

    /**
     * The walker's own way out (strict run 52144704428 step 142: NO_ROUTE to the reeds). Nothing clicks the exit for
     * it: the reeds' step plans through the cave's "Walk through" row (loc_transports.tsv 2903/2904).
     */
    @Test
    fun GameTestState.`strict - the walker plans out of the shaman's cave to the reeds`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, DoorScript::class) {
                forceState(LegendsQuest.FREED)
                give("machette")
                standAt(OUTSIDE_FLAMES, teleport = true)
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                expectCarrying("reed_hollow")
            }
        )
    }

    /** The generator's split "Walk" + "through Cave entrance" reads as the loc's op again; other rows are kept. */
    @Test
    fun `sp option gives the split word back to the op`() {
        check(spOption("Walk", "through Cave entrance") == ("Walk through" to "Cave entrance"))
        check(spOption("Jump", "off End of bridge") == ("Jump off" to "End of bridge"))
        check(spOption("Climb-up", "Ladder") == ("Climb-up" to "Ladder"))
        check(spOption("Pass", "Door") == ("Pass" to "Door"))
        check(spOption("Enter", "on") == ("Enter" to "on"))
    }

    private fun GameTestState.outToReeds(from: CoordGrid) {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(LEGENDS_QUEST, LegendsQuest::class, TempSpawnsScript::class, DoorScript::class) {
                forceState(LegendsQuest.FREED)
                give("machette")
                standAt(from, teleport = true)
                locOp("shaman_entrance_caver", "Walk through", near = CAVE_EXIT, radius = 2)
                expectNear(MOSSY_ROCK_OUTSIDE, radius = 3)
                locOp("tall_reeds", "Take", near = REEDS, radius = 2)
                expectCarrying("reed_hollow")
                expectState(LegendsQuest.FREED)
            }
        )
    }

    private companion object {
        /** LegendsQuestPlaythroughTest: outside the flames, the cave's exit, the reeds. */
        val OUTSIDE_FLAMES = CoordGrid(2790, 9334, 0)
        /** agility.tsv legends_quest_cave_shortcut: its end on the cave's exit side. */
        val SHORTCUT_CAVE_END = CoordGrid(2770, 9340, 0)
        val CAVE_EXIT = CoordGrid(2773, 9342, 0)
        val REEDS = CoordGrid(2836, 2916, 0)
        /** LegendsQuest.MOSSY_ROCK_OUTSIDE: where the exit puts you. */
        val MOSSY_ROCK_OUTSIDE = CoordGrid(2782, 2938, 0)
    }
}
