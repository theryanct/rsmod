package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.observatory.ObservatoryQuest
import org.rsmod.content.quests.observatory.ObservatoryQuest.Companion.OBSERVATORY_QUEST
import org.rsmod.map.CoordGrid

/**
 * Observatory Quest, one step per OSRS Wiki Quick guide step: the professor's planks, bronze bar
 * and molten glass, the goblin kitchen key from the marked chests, the sleeping guard, the lens mould
 * in the stove, the lens and the telescope. No skill/quest requirements (10 Crafting for the lens
 * is a step, not a start requirement).
 *
 * The professor is spawned as the world's multinpc bases (`observatory_professor_multi` at the
 * reception, `observatory_professor_multi2` in the telescope room for stages 6-8). The quest binds
 * the `observatory_professor` child; if the bases have no Talk-to of their own, the first talk
 * fails with the multinpc diagnosis and the quest needs `QuestTalk.forwardBase` (unverified without
 * the cache).
 *
 * Random rolls fixed with varbits: the key chest (`observatory_chestchoice`, 1 = the marked chest at
 * 2364,9355) and the star sign (`observatory_starsign`, 1 = Aquarius), as `give` does for items.
 *
 * The telescope trip is driven: back down the north stairs, up the dungeon's south stairs into the
 * Observatory, up to the telescope room (the professor's multinpc upstairs), View on the telescope
 * multiloc. The "Entering the observatory" cutscene is left out (see the quest doc).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ObservatoryQuestPlaythroughTest {
    @Test
    fun GameTestState.`observatory quest playthrough`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                materials()
                dungeon()
                // The professor hands the molten glass back with the mould: it makes the lens.
                lensAndTelescope()
            }
        )

    /** The mould hand-in gives the molten glass back (Wiki: for the lens). */
    @Test
    fun GameTestState.`observatory quest mould hand-in returns the glass`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                materials()
                dungeon()
                expectState(ObservatoryQuest.LENS)
                expectCarrying("molten_glass")
                lensAndTelescope()
            }
        )

    /**
     * Interruption: closing the plank hand-in mid-chat keeps the planks and the stage; talking
     * again hands them in once.
     */
    @Test
    fun GameTestState.`observatory quest close the plank hand-in then talk again`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                talk("observatory_professor_multi", at = PROFESSOR, options = START)
                expectState(ObservatoryQuest.STARTED)
                give("woodplank", 3)
                talk(
                    "observatory_professor_multi",
                    options = QUEST_TALK,
                    closeAt = CloseAt.AfterPages(1),
                )
                expectState(ObservatoryQuest.STARTED)
                expectCarrying("woodplank", 3)
                talk("observatory_professor_multi", options = QUEST_TALK)
                expectState(ObservatoryQuest.BAR)
                expectNotCarrying("woodplank")
            }
        )

    /**
     * Ryan's live save (2026-11-29): state 4 (MOULD) with the lens already made from his own molten
     * glass, never having handed in the mould. Talking to the professor takes the lens (and mould)
     * as the lens hand-in; then the telescope trip and the sign. Using the lens on the telescope
     * and View on it must answer (both did nothing live: the telescope is a multiloc).
     */
    @Test
    fun GameTestState.`observatory quest from the live save at state 4 with the lens`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                talk("observatory_professor_multi", at = PROFESSOR, options = START)
                forceState(ObservatoryQuest.MOULD)
                give("lens")
                give("lens_mould")
                talk("observatory_professor_multi", options = QUEST_TALK)
                expectState(ObservatoryQuest.TELESCOPE)
                expectNotCarrying("lens")
                expectNotCarrying("lens_mould")
                telescopeTrip()
            }
        )

    /**
     * Ryan's path from his live save's state 4 (MOULD, observatory_chestchoice 2 = the marked chest at
     * 2351,9361), with the journal's current line checked at every sub-step (it showed the lens
     * step through the whole stage, live 2026-11-29): the stairs, the key chest, the guard, the
     * stove, back to the professor, the lens, the hand-in and the telescope.
     */
    @Test
    fun GameTestState.`observatory quest from state 4 with the journal at every step`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                talk("observatory_professor_multi", at = PROFESSOR, options = START)
                forceState(ObservatoryQuest.MOULD)
                expectJournal("Go up the east hill and down the stairs.")
                locOp("qip_obs_vstairs2", "Climb-down", near = STAIRS_DOWN, radius = 3)
                expectNear(DUNGEON_NORTH)
                expectJournal("search all the chests")
                setVarbit("observatory_chestchoice", 2)
                // A marked chest that isn't his: empty.
                locOp("qip_obs_dungeon_chest_closed", "Open", near = KEY_CHEST, radius = 1)
                expectNotCarrying("keep_key")
                locOp("qip_obs_dungeon_chest_closed3", "Open", near = KEY_CHEST_2, radius = 1, expectDialogue = true)
                expectCarrying("keep_key")
                expectJournal("prod the sleeping guard")
                npcOp("qip_obs_goblin_guard", "Prod", at = SLEEPING_GUARD)
                expectVarbit("observatory_gatelock", 1)
                expectJournal("Open the gate and inspect the goblin stove.")
                locOp("keepgate_closed", "Open", near = KITCHEN_GATE, radius = 4)
                locOp("qip_obs_dungeon_stove", "Inspect", near = STOVE, radius = 3, expectDialogue = true)
                expectCarrying("lens_mould")
                expectJournal("Go back and speak to the professor with the lens mould")
                locOp("qip_obs_stairs1_dungeon", "Climb up", near = DUNGEON_NORTH_STAIRS, radius = 3)
                talk("observatory_professor_multi", at = PROFESSOR, options = QUEST_TALK)
                expectState(ObservatoryQuest.LENS)
                expectCarrying("molten_glass")
                expectJournal("Use the molten glass on the lens mould.")
                setLevel("crafting", 10)
                useOnHeld("molten_glass", "lens_mould", expectDialogue = true)
                expectCarrying("lens")
                expectJournal("give him the lens mould and the observatory lens")
                talk("observatory_professor_multi", options = QUEST_TALK)
                expectState(ObservatoryQuest.TELESCOPE)
                telescopeTrip()
            }
        )

    /** Making the lens at state 4 (own molten glass, mould not handed in) moves the quest on to 5. */
    @Test
    fun GameTestState.`observatory quest lens made before the mould hand-in`() =
        runPlaythrough(
            playthrough(OBSERVATORY_QUEST, ObservatoryQuest::class) {
                talk("observatory_professor_multi", at = PROFESSOR, options = START)
                forceState(ObservatoryQuest.MOULD)
                give("lens_mould")
                give("molten_glass")
                setLevel("crafting", 10)
                useOnHeld("molten_glass", "lens_mould", expectDialogue = true)
                expectCarrying("lens")
                expectState(ObservatoryQuest.LENS)
                talk("observatory_professor_multi", options = QUEST_TALK)
                expectState(ObservatoryQuest.TELESCOPE)
                expectNotCarrying("lens")
                telescopeTrip()
            }
        )

    /** Quick guide 1-3: start, then the planks, bronze bar and molten glass (three talks). */
    private fun PlaythroughBuilder.materials() {
        talk("observatory_professor_multi", at = PROFESSOR, options = START)
        expectState(ObservatoryQuest.STARTED)
        give("woodplank", 3)
        talk("observatory_professor_multi", options = QUEST_TALK)
        expectState(ObservatoryQuest.BAR)
        expectNotCarrying("woodplank")
        give("bronze_bar")
        talk("observatory_professor_multi", options = QUEST_TALK)
        expectState(ObservatoryQuest.GLASS)
        expectNotCarrying("bronze_bar")
        give("molten_glass")
        talk("observatory_professor_multi", options = QUEST_TALK)
        expectState(ObservatoryQuest.MOULD)
        expectNotCarrying("molten_glass")
        // Quick guide 4: the assistant (no mould yet).
        talk("qip_obs_proffesors_assistant", at = ASSISTANT)
        expectState(ObservatoryQuest.MOULD)
    }

    /**
     * Quick guide 5-9: down the stairs, the key chest, the guard, the stove, back to the professor.
     */
    private fun PlaythroughBuilder.dungeon() {
        locOp("qip_obs_vstairs2", "Climb-down", near = STAIRS_DOWN, radius = 3)
        expectNear(DUNGEON_NORTH)
        // The key chest is a per-player roll (see the class doc).
        setVarbit("observatory_chestchoice", 1)
        locOp(
            "qip_obs_dungeon_chest_closed",
            "Open",
            near = KEY_CHEST,
            radius = 1,
            expectDialogue = true,
        )
        expectCarrying("keep_key")
        // The sleeping guard: prodded awake (he attacks; the gate only needs him awake).
        npcOp("qip_obs_goblin_guard", "Prod", at = SLEEPING_GUARD)
        expectVarbit("observatory_gatelock", 1)
        // TODO: the gate unlocks only from the north (KitchenGate: z > gate z); without a
        // locOp approach side the runner may stand inside and just pass through.
        locOp("keepgate_closed", "Open", near = KITCHEN_GATE, radius = 4)
        locOp("qip_obs_dungeon_stove", "Inspect", near = STOVE, radius = 3, expectDialogue = true)
        expectCarrying("lens_mould")
        talk("observatory_professor_multi", options = QUEST_TALK)
        expectState(ObservatoryQuest.LENS)
        expectCarrying("lens_mould")
    }

    /** Quick guide 10-15: the lens, its hand-in, the telescope and naming the sign. */
    private fun PlaythroughBuilder.lensAndTelescope() {
        setLevel("crafting", 10)
        useOnHeld("molten_glass", "lens_mould", expectDialogue = true)
        expectNotCarrying("molten_glass")
        expectCarrying("lens")
        talk("observatory_professor_multi", options = QUEST_TALK)
        expectState(ObservatoryQuest.TELESCOPE)
        expectNotCarrying("lens")
        expectNotCarrying("lens_mould")
        telescopeTrip()
    }

    /**
     * Quick guide 11-14 from state 6: down the north stairs, up the south stairs into the
     * Observatory, up to the telescope room, talk, View the telescope, name the sign.
     */
    private fun PlaythroughBuilder.telescopeTrip() {
        // The star sign is rolled at the hand-in (see the class doc).
        setVarbit("observatory_starsign", 1)
        expectJournal("Head back into the goblin dungeon.")
        locOp("qip_obs_vstairs2", "Climb-down", near = STAIRS_DOWN, radius = 3)
        expectNear(DUNGEON_NORTH)
        expectJournal("Run past the kitchen and climb up the stairs")
        locOp("qip_obs_stairs1_dungeon", "Climb up", near = DUNGEON_SOUTH_STAIRS, radius = 3)
        expectNear(GROUNDS_SOUTH)
        expectJournal("talk to the professor upstairs and view the telescope")
        locOp("qip_obs_stairs1", "Climb-up", near = DOME_STAIRS, radius = 2)
        expectNear(DOME_TOP)
        // Before viewing: he asks you to look through the telescope.
        talk("observatory_professor_multi2", at = PROFESSOR_SCOPE, options = QUEST_TALK)
        expectVarbit("observatory_scopelooked", 0)
        // View on the multiloc (its child qip_obs_tele_gear_upper is what the client shows).
        locOp("qip_obs_tele_gear_upper", "View", near = TELESCOPE, radius = 3)
        expectVarbit("observatory_scopelooked", 1)
        expectState(ObservatoryQuest.TELESCOPE)
        expectJournal("identify the constellation you saw")
        talk("observatory_professor_multi2", at = PROFESSOR_SCOPE, options = QUEST_TALK + "Aquarius")
        expectComplete()
        expectCarrying("waterrune", 25)
        // And back down the telescope room's stairs.
        locOp("qip_obs_stairs2_down", "Climb-down", near = DOME_DOWN_STAIRS, radius = 2)
        expectNear(DOME_FLOOR)
    }

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, OBSERVATORY_QUEST.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** World spawns (npcs_members_infobox.toml, quests npcs.toml). */
        val PROFESSOR = coords("0_38_49_9_51")
        /** The telescope-room professor, upstairs in the dome (quests npcs.toml). */
        val PROFESSOR_SCOPE = coords("1_38_49_10_28")
        val ASSISTANT = coords("0_38_49_11_53")
        val SLEEPING_GUARD = coords("0_36_146_23_51")

        /** The grounds' north stairs down and where they land (ObservatoryQuest). */
        val STAIRS_DOWN = CoordGrid(2458, 3186, 0)
        val DUNGEON_NORTH = CoordGrid(2355, 9394, 0)
        /** The dungeon's south stairs up into the Observatory, and where they land. */
        val DUNGEON_SOUTH_STAIRS = CoordGrid(2335, 9351, 0)
        val GROUNDS_SOUTH = CoordGrid(2437, 3164, 0)
        /** The Observatory's stairs up (2444,3159), the telescope room's down (2443,3159,1). */
        val DOME_STAIRS = CoordGrid(2444, 3159, 0)
        val DOME_TOP = CoordGrid(2442, 3160, 1)
        val DOME_DOWN_STAIRS = CoordGrid(2443, 3159, 1)
        val DOME_FLOOR = CoordGrid(2444, 3161, 0)
        /** The telescope multiloc (qip_obs_tele_gear_upper_multi). */
        val TELESCOPE = CoordGrid(2440, 3159, 1)
        /** The first marked chest, qip_obs_dungeon_chest_closed (observatory_chestchoice 1). */
        val KEY_CHEST = CoordGrid(2364, 9355, 0)
        /** The second, qip_obs_dungeon_chest_closed3 (observatory_chestchoice 2, Ryan's). */
        val KEY_CHEST_2 = CoordGrid(2351, 9361, 0)
        /** The dungeon's north stairs up (2355,9395) to the grounds. */
        val DUNGEON_NORTH_STAIRS = CoordGrid(2355, 9395, 0)
        /** The kitchen gate, by the sleeping guard (2326-2327,9393). */
        val KITCHEN_GATE = CoordGrid(2327, 9392, 0)
        /** The goblin stove, south of the gate. */
        val STOVE = CoordGrid(2326, 9389, 0)

        val QUEST_TALK = listOf("Talk about the Observatory quest.")
        val START = listOf("Talk about the Observatory quest.", "An Observatory?", "Yes.")
    }
}
