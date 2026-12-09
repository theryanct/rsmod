package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.blackknights.BlackKnightsFortress
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.map.CoordGrid

/**
 * Black Knights' Fortress, one step per OSRS Wiki Quick guide step: Sir Amik Varze (Falador
 * Castle 2nd floor), the guard disguise (bronze med helm + iron chainbody) through the guards'
 * sturdy door, the secret wall, Listen-at the witch's grill, the cabbage down the hole, back to
 * Sir Amik. Loc tiles are the real map's (and Quest Helper's): door 3016,3514, wall 3016,3517,
 * grill 3026,3507, hole 3031,3507 L1 behind the wall at 3030,3510 L1.
 *
 * Not driven: the Black Knights' meeting door (3025,3511 L1). It writes no state and going in
 * spawns a Black Knight that attacks (combat isn't loaded here); the wall and hole behind it are
 * reached directly. The ladder route between rooms is walked by strict mode.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlackKnightsFortressPlaythroughTest {
    @Test
    fun GameTestState.`black knights fortress playthrough`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                setQuestPoints(12) // the start requirement (Wiki: 12 quest points)
                // Quick guide 1: Sir Amik Varze.
                talk(
                    "sir_amik_varze",
                    at = AMIK,
                    options = listOf("I seek a quest!", "I laugh in the face of danger!", "Yes."),
                )
                expectState(1)
                expectCarrying("bk_dossier")
                expectJournal("Head to Black Knights' Fortress with an iron chainbody and bronze med helm.")
                // 2-3: the guard disguise, then the guards' sturdy door.
                give("bronze_med_helm")
                give("iron_chainbody")
                give("cabbage")
                wear("bronze_med_helm")
                wear("iron_chainbody")
                locOp("bkfortressdoor1", "Open", near = GUARD_DOOR, radius = 2)
                // 4: the wall in front of you.
                locOp("bksecretdoor", "Push", near = SECRET_WALL, radius = 2)
                // 5-7: up and down the ladders (walked in strict mode) to the grill.
                locOp("witchgrill", "Listen-at", near = GRILL, radius = 2, expectDialogue = true)
                expectState(2)
                expectJournal("After going through the conversation, go back to the entrance")
                // 8-10: back out and up to the storage room behind the east wall.
                locOp("bksecretdoor", "Push", near = STORE_WALL, radius = 2)
                // 11: the cabbage on the hole.
                useOnLoc("cabbage", "blackknighthole", near = HOLE, radius = 2, expectDialogue = true)
                expectState(3)
                expectNotCarrying("cabbage")
                expectJournal("return to Falador, do so and talk to Sir Amik Varze.")
                // 12: back to Sir Amik for the reward.
                talk("sir_amik_varze", at = AMIK)
                expectComplete()
                expectCarrying("coins", 2500)
            }
        )

    /** Without the disguise the guards' door stays shut (the guard turns you away). */
    @Test
    fun GameTestState.`black knights fortress door needs the disguise`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                setQuestPoints(12) // the start requirement (Wiki: 12 quest points)
                talk(
                    "sir_amik_varze",
                    at = AMIK,
                    options = listOf("I seek a quest!", "I laugh in the face of danger!", "Yes."),
                )
                expectState(1)
                locOp(
                    "bkfortressdoor1",
                    "Open",
                    near = GUARD_DOOR,
                    radius = 2,
                    options = listOf("Yes, but I work here!", "Oh pleeeaaase let me in!"),
                    expectDialogue = true,
                )
                expectState(1)
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, BLACK_KNIGHTS_FORTRESS.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** Sir Amik's world spawn, Falador Castle 2nd floor (Quest Helper 2959,3339,2). */
        val AMIK = coords("2_46_52_16_9")
        val GUARD_DOOR = CoordGrid(3016, 3514, 0)
        val SECRET_WALL = CoordGrid(3016, 3517, 0)
        val GRILL = CoordGrid(3026, 3507, 0)
        val STORE_WALL = CoordGrid(3030, 3510, 1)
        val HOLE = CoordGrid(3031, 3507, 1)
    }
}
