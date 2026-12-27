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
 * Legends' Quest strict step 172 (run 52148031609): from the Viyeldi caves' rope landing the walker found no route to San
 * Tojalon. The way down is six crossings (Wiki "Viyeldi caves": "Climb-over several rocky ledges"): rocky_ledge, 1 and 2,
 * then viycaves_climbrock1 to 3, each between two walled areas (the cache map, square 37,73). The walker knew none of
 * them, and crossed the first by guess into the pocket before rocky_ledge1. Each crossing now lands on its other side
 * ([LegendsQuest.PATH_SIDES]), the way the walker plans it (loc_transports_hand.tsv). Every roll 0: no slip.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkLegendsViyeldiTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the viyeldi rope landing down to san tojalon and back`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(LEGENDS_QUEST, *SCRIPTS) {
                setLevel("agility", AGILITY)
                setLevel("hitpoints", HITPOINTS)
                forceState(LegendsQuest.IN_VIYELDI)
                standAt(LegendsQuest.VIYELDI_LANDING, teleport = true)
                fillRandom(0)
                standAt(SAN_TOJALON_SIDE)
                expectNear(SAN_TOJALON_SIDE, radius = 0)
                standAt(LegendsQuest.VIYELDI_LANDING)
                expectNear(LegendsQuest.VIYELDI_LANDING, radius = 0)
            }
        )
    }

    /** Each crossing both ways: from either side the climb lands on the other. */
    @Test
    fun GameTestState.`each viyeldi crossing lands on its other side both ways`() =
        runPlaythrough(
            playthrough(LEGENDS_QUEST, *SCRIPTS) {
                setLevel("agility", AGILITY)
                setLevel("hitpoints", HITPOINTS)
                forceState(LegendsQuest.IN_VIYELDI)
                fillRandom(0)
                for ((loc, entry) in CROSSINGS.zip(LegendsQuest.PATH_SIDES.entries)) {
                    val at = entry.key
                    val (a, b) = entry.value
                    val option = if ("ledge" in loc) LEDGE_YES else ROCKS_YES
                    for ((from, to) in listOf(a to b, b to a)) {
                        standAt(from, teleport = true)
                        locOp(loc, "Climb-over", near = at, radius = 0, from = from, expectDialogue = true, options = listOf(option))
                        expectNear(to, radius = 0)
                    }
                }
            }
        )

    private companion object {
        val SCRIPTS = arrayOf(LegendsQuest::class, TempSpawnsScript::class, DoorScript::class)
        /** LegendsQuest.PATH_SIDES's order. */
        val CROSSINGS =
            listOf("rocky_ledge", "rocky_ledge1", "rocky_ledge2", "viycaves_climbrock1", "viycaves_climbrock2", "viycaves_climbrock3")
        /** legends_quest.dialogue's "Crossing the rocky ledges" and "Crossing the rocks" options. */
        const val LEDGE_YES = "Yes, I can think of nothing more exciting!"
        const val ROCKS_YES = "Yes, I want to climb over the rocks."
        /** The crossings' level (LegendsQuest.PATH_AGILITY). */
        const val AGILITY = 50
        const val HITPOINTS = 99
        /** LegendsQuestPlaythroughTest WARRIORS: San Tojalon's spawn 2393,4713, the floor's tile beside him. */
        val SAN_TOJALON_SIDE = CoordGrid(2392, 4712, 0)
    }
}
