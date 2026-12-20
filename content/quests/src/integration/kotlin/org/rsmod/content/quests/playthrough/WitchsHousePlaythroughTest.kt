package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.witchshouse.WitchsHouse
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.map.CoordGrid

/**
 * Witch's House, one step per OSRS Wiki Quick guide step: the boy's ball, the key under the potted
 * plant, the basement's magnet (leather gloves through the shock gate), cheese for the mouse, the
 * magnet on the mouse, the fountain's shed key, the experiment's four forms and the ball. Loc
 * coords are the Wiki {{Map}} pins (the runner takes the closest loc of that name in the real map).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WitchsHousePlaythroughTest {
    @Test
    fun GameTestState.`witchs house playthrough`() =
        runPlaythrough(
            playthrough(WITCHS_HOUSE, WitchsHouse::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class) {
                toBall()
                // Finishing up: the ball back to the boy.
                talk("ballboy")
                expectComplete()
                expectNotCarrying("ball")
            }
        )

    /** Interruption: walking off before the hand-in box keeps the ball; talking again finishes. */
    @Test
    fun GameTestState.`witchs house close before the hand-in then talk again`() =
        runPlaythrough(
            playthrough(WITCHS_HOUSE, WitchsHouse::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class) {
                toBall()
                talk("ballboy", closeAt = CloseAt.AfterPages(0))
                expectState(WitchsHouse.DEFEATED)
                expectCarrying("ball")
                talk("ballboy")
                expectComplete()
                expectNotCarrying("ball")
            }
        )

    /*
     * BUG (WitchsHouse.kt:119-132): the "You give the ball back." box hook deletes the ball before
     * the box shows, and statAdvance + completeQuest run after runQuestSection (not in `finally`,
     * as Doric's does). Closing the chat at that box cancels the script: the ball is gone, the
     * state stays 3 and the boy only says "Have you got my ball back yet?" (the ball's shed spawn
     * is the only way back). Fix: complete in `finally` once the ball is taken, or take it after
     * the section.
     */
    @Test
    fun GameTestState.`witchs house close the hand-in box still completes`() =
        runPlaythrough(
            playthrough(WITCHS_HOUSE, WitchsHouse::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class) {
                toBall()
                talk("ballboy", closeAt = CloseAt.Box)
                expectComplete()
            }
        )

    /** Quick guide: entering the house, the mouse, the fountain, the shed and the experiment. */
    private fun PlaythroughBuilder.toBall() {
        // The boy's start offers the level warning under 10 combat; the experiment's four forms really hit.
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
        // Entering the house 1: the boy by the members gate.
        talk("ballboy", at = BOY, options = listOf("What's the matter?", "Yes."))
        expectState(WitchsHouse.STARTED)
        // 2-3: the key under the potted plant, then the front door.
        locOp("witchpot", "Look-under", near = POT, radius = 3)
        expectCarrying("witches_doorkey")
        locOp("witchhousedoor", "Open", near = FRONT_DOOR, radius = 5)
        // 4: the ladder down (the diary is flavour, not bound).
        locOp("grim_witch_ladder_down", "Climb-down", near = LADDER_DOWN, radius = 5)
        // 5-6: leather gloves through the shock gate (the boxes' random gloves aren't built).
        give("leather_gloves")
        wear("leather_gloves")
        locOp("shockgatel", "Open", near = GATE, radius = 3)
        // 7: the cupboard's magnet.
        locOp("magnetcbshut", "Open", near = CUPBOARD, radius = 3)
        locOp("magnetcbopen", "Search", near = CUPBOARD, radius = 3)
        expectCarrying("magnet")
        // 8: back up, cheese at the mouse hole in the small southern room.
        locOp("grim_witch_ladder_up", "Climb-up", near = LADDER_UP, radius = 5)
        give("cheese")
        useOnLoc("cheese", "witchmousehole", near = MOUSE, radius = 5)
        expectNotCarrying("cheese")
        // 9: the magnet on the mouse. The runner spawns its own witchrat (not the script's).
        useOnNpc("magnet", "witchrat", at = MOUSE, scripted = true)
        expectState(WitchsHouse.DOOR_UNLOCKED)
        expectNotCarrying("magnet")
        // Retrieving the ball 1-2: through the garden door to the fountain (Nora's patrol isn't
        // built).
        locOp("witchbackdoor", "Open", near = GARDEN_DOOR, radius = 8)
        locOp("witchfountain", "Check", near = FOUNTAIN, radius = 3)
        expectCarrying("witches_shedkey")
        // 3: the key on the shed door (the experiment's first form spawns inside).
        // The plain runner puts the player inside the shed for a use-on, and walking out brings nothing: Open, from outside.
        // No logout from the door on (PersonalQuestBossTest has that one): it would start the fight over.
        timedRun("a logout ends the fight, which starts over with the first form") {
            if (PlaythroughMode.strict) useOnLoc("witches_shedkey", "witchsheddoor", near = SHED, radius = 8)
            else locOp("witchsheddoor", "Open", near = SHED, radius = 8, side = Side.West)
            // 4: the experiment's four forms (each death brings the next).
            killSpawned("shapeshifterglob", near = EXPERIMENT)
            killSpawned("shapeshifterspider", near = EXPERIMENT)
            killSpawned("shapeshifterbear", near = EXPERIMENT)
            expectState(WitchsHouse.DOOR_UNLOCKED)
            killSpawned("shapeshifterwolf", near = EXPERIMENT)
            eatUntilFull()
        }
        expectState(WitchsHouse.DEFEATED)
        expectJournal("Take the ball.")
        // Finishing up 1: take the ball.
        pickUp("ball", near = BALL, radius = 3)
        expectCarrying("ball")
    }

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, WITCHS_HOUSE.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        val BOY = coords("0_45_54_48_0")
        /** Potted plant (Wiki map), next to the front door. */
        val POT = CoordGrid(2900, 3474, 0)
        val FRONT_DOOR = CoordGrid(2901, 3473, 0)
        /** Where WitchsHouse.kt lands a player coming up (ladder by the north wall). */
        val LADDER_DOWN = CoordGrid(2906, 3476, 0)
        val LADDER_UP = CoordGrid(2906, 9876, 0)
        /** Gate (witch's house), left leaf (Wiki map). */
        val GATE = CoordGrid(2902, 9874, 0)
        /** Cupboard (witch's house) (Wiki map). */
        val CUPBOARD = CoordGrid(2898, 9873, 0)
        /** Mouse (Witch's House) (Wiki map); the hole is in the small southern room. */
        val MOUSE = CoordGrid(2902, 3467, 0)
        /** TODO(coords): estimated, the house's east wall towards the fountain. */
        val GARDEN_DOOR = CoordGrid(2907, 3471, 0)
        /** Fountain (witch's house) (Wiki map). */
        val FOUNTAIN = CoordGrid(2909, 3470, 0)
        /** TODO(coords): estimated, the shed's west side (ball 2935,3460; experiment 2936,3464). */
        val SHED = CoordGrid(2934, 3464, 0)
        val EXPERIMENT = CoordGrid(2936, 3464, 0)
        /** Ball item spawn (Wiki). */
        val BALL = CoordGrid(2935, 3460, 0)
    }
}
