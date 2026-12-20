package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.ladders.LadderFallback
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
 * The grill is in the room under the last ladder, and only the ladders lead there: secret wall, three
 * floors of ladders, the sturdy door at 3025,3511 L1. The Black Knights' meeting is in the room east of the
 * entrance (3020,3515), on the way to the hole. The knight it sets on you fights only in strict mode, where
 * combat is loaded, so this player has the levels of the early quests. Strict mode walks all of it. Without the
 * ladders as steps it stopped outside the room's wall at 3024,3507 and reported the grill as out of reach.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlackKnightsFortressPlaythroughTest {
    @Test
    fun GameTestState.`black knights fortress playthrough`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class, LadderFallback::class) {
                setQuestPoints(12) // the start requirement (Wiki: 12 quest points)
                setCombatStats(CombatStats.LOW)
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
                // 5-7: up and down the ladders, in Quest Helper's order, to the grill.
                climb("dk_ladder", "Climb-up", CoordGrid(3015, 3519, 0))
                climb("dk_ladder", "Climb-up", CoordGrid(3016, 3519, 1))
                climb("dk_laddertop", "Climb-down", CoordGrid(3017, 3516, 2))
                climb("dk_ladder", "Climb-up", CoordGrid(3023, 3513, 1))
                climb("dk_laddertop", "Climb-down", CoordGrid(3025, 3513, 2))
                locOp("bkfortressdoor3", "Open", near = UPSTAIRS_DOOR, from = CoordGrid(3026, 3511, 1), radius = 0)
                climb("dk_laddertop", "Climb-down", CoordGrid(3021, 3510, 1))
                locOp("witchgrill", "Listen-at", near = GRILL, radius = 0, expectDialogue = true)
                expectState(2)
                expectJournal("After going through the conversation, go back to the entrance")
                // 8-10: back out the same way, and up to the storage room behind the east wall.
                climb("dk_ladder", "Climb-up", CoordGrid(3021, 3510, 0))
                locOp("bkfortressdoor3", "Open", near = UPSTAIRS_DOOR, from = UPSTAIRS_DOOR, radius = 0)
                climb("dk_ladder", "Climb-up", CoordGrid(3025, 3513, 1))
                climb("dk_laddertop", "Climb-down", CoordGrid(3023, 3513, 2))
                climb("dk_ladder", "Climb-up", CoordGrid(3017, 3516, 1))
                climb("dk_laddertop", "Climb-down", CoordGrid(3016, 3519, 2))
                climb("dk_laddertop", "Climb-down", CoordGrid(3015, 3519, 1))
                locOp("bksecretdoor", "Push", near = SECRET_WALL, radius = 0)
                // The room east of the entrance, where the Black Knights meet, with the ladder on its north wall.
                intoTheMeeting()
                climb("dk_meeting_ladder", "Climb-up", CoordGrid(3022, 3518, 0))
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

    /** Out of the meeting again at level 3: no second warning and no second knight, also after a logout in the room. */
    @Test
    fun GameTestState.`the meeting's room lets you out, also after a relog`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class, FinaleSight::class) {
                forceState(1)
                var before = 0
                server("the knights that are there anyway") {
                    before = FinaleSight.count(KNIGHT)
                    println("BKF-TRACE test before knights=${FinaleSight.describe(KNIGHT)}")
                }
                for (relog in listOf(false, true)) {
                    intoTheMeeting()
                    server("inside, and a knight attacks") { player ->
                        println("BKF-TRACE test inside relog=$relog uid=${player.uid.packed} at=${player.coords} knights=${FinaleSight.describe(KNIGHT)}")
                        assertEquals(EAST_DOOR, player.coords)
                        assertEquals(before + 1, FinaleSight.count(KNIGHT), "knights, relog=$relog")
                    }
                    if (relog) relogHere()
                    var inRoom = 0
                    server("the knights before leaving") { inRoom = FinaleSight.count(KNIGHT) }
                    locOp("bkfortressdoor2", "Open", near = EAST_DOOR, from = EAST_DOOR, radius = 0)
                    server("outside, and nobody new") { player ->
                        println("BKF-TRACE test outside relog=$relog uid=${player.uid.packed} at=${player.coords} knights=${FinaleSight.describe(KNIGHT)}")
                        assertEquals(BEFORE_EAST_DOOR, player.coords, "relog=$relog")
                        assertEquals(inRoom, FinaleSight.count(KNIGHT), "knights, relog=$relog")
                    }
                }
            }
        )

    /** The warning is for the meeting only: the door upstairs opens both ways without a word. */
    @Test
    fun GameTestState.`the door upstairs opens freely`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                forceState(1)
                val east = UPSTAIRS_DOOR.translate(1, 0)
                for ((from, to) in listOf(east to UPSTAIRS_DOOR, UPSTAIRS_DOOR to east)) {
                    locOp("bkfortressdoor3", "Open", near = UPSTAIRS_DOOR, from = from, radius = 0)
                    server("through") { assertEquals(to, it.coords) }
                }
            }
        )

    /** Nobody is shut in: from the inside the guards' door opens without the disguise, also after a relog. */
    @Test
    fun GameTestState.`the guards' door lets you out without the disguise`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                forceState(1)
                // The door's tile is inside (a player going in from the south lands on it); the outside is south of it.
                standAt(GUARD_DOOR, teleport = true) // inside: only the disguise lets a player walk in
                relogHere()
                locOp("bkfortressdoor1", "Open", near = GUARD_DOOR, from = GUARD_DOOR, radius = 0)
                server("outside") { assertEquals(OUTSIDE_GUARD_DOOR, it.coords) }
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
                server("still outside") { assertEquals(OUTSIDE_GUARD_DOOR, it.coords) }
            }
        )

    /** Quick guide: "Select I don't care. I'm going in anyway." */
    private fun PlaythroughBuilder.intoTheMeeting() =
        locOp(
            "bkfortressdoor2",
            "Open",
            near = EAST_DOOR,
            from = BEFORE_EAST_DOOR,
            radius = 0,
            options = listOf("I don't care. I'm going in anyway."),
            expectDialogue = true,
        )

    private fun PlaythroughBuilder.climb(ladder: String, op: String, at: CoordGrid) = locOp(ladder, op, near = at, radius = 0)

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
        const val KNIGHT = "black_knight"

        /** Sir Amik's world spawn, Falador Castle 2nd floor (Quest Helper 2959,3339,2). */
        val AMIK = coords("2_46_52_16_9")
        val GUARD_DOOR = CoordGrid(3016, 3514, 0)
        val OUTSIDE_GUARD_DOOR = CoordGrid(3016, 3513, 0)
        val SECRET_WALL = CoordGrid(3016, 3517, 0)
        val EAST_DOOR = CoordGrid(3020, 3515, 0)
        val BEFORE_EAST_DOOR = CoordGrid(3019, 3515, 0)
        val UPSTAIRS_DOOR = CoordGrid(3025, 3511, 1)
        val GRILL = CoordGrid(3026, 3507, 0)
        val STORE_WALL = CoordGrid(3030, 3510, 1)
        val HOLE = CoordGrid(3031, 3507, 1)
    }
}
