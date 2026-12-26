package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.BaseStats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.makinghistory.MakingHistory
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.ruffsituation.RuffSituation
import org.rsmod.content.quests.ruffsituation.RuffSituation.Companion.A_RUFF_SITUATION
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid

/**
 * Recruitment Drive, The Writing's on the Wall, A Ruff Situation and Making History played from
 * scratch, one step per OSRS Wiki Quick guide step. Npc coords are the world spawns (`npcs.toml`);
 * option labels are the menus the quest's transcript shows. Each quest also has one interruption
 * case: a conversation left before its hand-in, then picked up again.
 *
 * The runner always plays a dialogue to its end, so "leaving" a conversation is its transcript's
 * own way out (a decline / "back later" option).
 *
 * Quest requirements (other quests, stats) and the quests' own random picks are set up before the
 * first step by [runPlaythroughWith]; nothing in a quest's own progress is set by hand.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class UiPlaythroughTest {
    /* Recruitment Drive */

    /*
     * Recruitment Drive's rooms are picked with the quest's GameRandom; the test scope's
     * VariableGameRandom hands out these values in order (only the loaded quest scripts use it):
     * Sir Tiffy's first room (pick of 7, index 3 = Sir Tinley), the room after Tinley (pick of
     * [1,2,3,5,6,7], index 5 = Ms. Hynn Terprett), Hynn's riddle (of(1, 5) = 4, the death-sentence
     * one, a chatbox menu), the room after Hynn (pick of [1,2,3,5,6], index 2 = Sir Kuam Ferentse).
     *
     * Then Sir Leye's kill (no blade), Lady Table (layout 1, rd_statue_multi_6) and Sir Spishyus'
     * crossing make five rooms, and the last exit completes the quest.
     */
    /**
     * Relog during Sir Kuam's room: Sir Leye (a personal temp spawn) leaves with the session and
     * comes back on login (no stray second Leye); beating him opens the door as before.
     */
    @Test
    fun GameTestState.`recruitment drive relog in kuam's room leaves no stray leye`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                rdStartAndEnterTinley()
                talk("rd_observer_room_4", at = coords("0_38_77_44_30"))
                expectVarbit("rd_room4_complete", 1)
                // Next room: Hynn (6th of the unsolved rooms), her riddle 4 ("The wolves."), also when done again.
                pinRandom(5, 4)
                locOp(
                    "rd_room4_exitdoor",
                    "Open",
                    near = TINLEY_ARRIVAL,
                    radius = 16,
                    options = listOf("The wolves."),
                    expectDialogue = true,
                    resumeTalk = "rd_observer_room_7",
                )
                expectVarbit("rd_room7_complete", 1)
                // Next room: Sir Kuam (3rd of the five unsolved).
                clearPins()
                pinRandom(2)
                locOp("rd_room7_exitdoor", "Open", near = HYNN_ARRIVAL, radius = 16, expectDialogue = true)
                expectNpc("rd_combat_npc_room_3", near = LEYE)
                relog()
                // He left with the old session and is back on login (one Leye, not two).
                expectNpc("rd_combat_npc_room_3", near = LEYE)
                talk("rd_observer_room_3", at = coords("0_38_77_25_38"))
                expectNpc("rd_combat_npc_room_3", near = LEYE)
                npcKilled("rd_combat_npc_room_3", at = LEYE, scripted = true)
                locOp("rd_room3_exitdoor", "Open", near = KUAM_ARRIVAL, radius = 16, expectDialogue = true)
                expectState(RecruitmentDrive.STARTED)
            },
            rdSetup,
        )

    @Test
    fun GameTestState.`recruitment drive playthrough`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                rdStartAndEnterTinley()
                // Sir Tinley: "Patience" (the quest holds the player 8 seconds, then passes).
                talk("rd_observer_room_4", at = coords("0_38_77_44_30"))
                expectState(RecruitmentDrive.STARTED)
                // The wait is the challenge: a chat closed before it ends leaves the room unsolved.
                expectVarbit("rd_room4_complete", 1)
                // Through Tinley's exit door: Ms. Hynn Terprett's room asks the death-sentence
                // riddle on arrival ("Fed to wolves"). The rooms are pinned (6th of the unsolved
                // rooms, riddle 4), so a door done again after a closed chat picks the same room.
                clearPins()
                pinRandom(5, 4)
                locOp(
                    "rd_room4_exitdoor",
                    "Open",
                    near = TINLEY_ARRIVAL,
                    radius = 16,
                    options = listOf("The wolves."),
                    expectDialogue = true,
                    resumeTalk = "rd_observer_room_7",
                )
                expectState(RecruitmentDrive.STARTED)
                // The riddle is answered (a chat closed on it is asked again by Ms. Hynn).
                expectVarbit("rd_room7_complete", 1)
                // Through Hynn's exit door: Sir Kuam Ferentse's room (Sir Leye spawns).
                clearPins()
                pinRandom(2)
                locOp(
                    "rd_room7_exitdoor",
                    "Open",
                    near = HYNN_ARRIVAL,
                    radius = 16,
                    expectDialogue = true,
                )
                expectState(RecruitmentDrive.STARTED)
                // Talking to Sir Kuam before beating Sir Leye repeats his instructions.
                talk("rd_observer_room_3", at = coords("0_38_77_25_38"))
                expectState(RecruitmentDrive.STARTED)
                // Sir Leye beaten without a blade (no weapon), then Sir Kuam's door: Lady Table
                // (2nd of the four unsolved rooms, statue layout 1).
                npcKilled("rd_combat_npc_room_3", at = LEYE, scripted = true)
                clearPins()
                pinRandom(1, 1)
                locOp("rd_room3_exitdoor", "Open", near = KUAM_ARRIVAL, radius = 16, expectDialogue = true)
                expectState(RecruitmentDrive.STARTED)
                // Lady Table: statue layout 1 hides rd_statue_multi_6 (rd_2b); after the wait all
                // twelve are back and that one is touched.
                talk("rd_observer_room_2", at = TABLE_ARRIVAL)
                locOp("rd_statue_multi_6", "Touch", near = TABLE_ARRIVAL, radius = 12, expectDialogue = true)
                expectVarbit("rd_room2_complete", 1)
                // Sir Spishyus' room (1st of the three unsolved).
                clearPins()
                pinRandom(0)
                locOp("rd_room2_exitdoor", "Open", near = TABLE_ARRIVAL, radius = 16, expectDialogue = true)
                // Sir Spishyus: the chicken over, back, the fox over, the chicken back, the grain
                // over, back, the chicken over.
                locOp("rd_room2_chicken_multi", "Pick-up", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_left", "Cross", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_right", "Cross", near = SPISHYUS_ARRIVAL, radius = 16)
                locOp("rd_room2_fox_multi", "Pick-up", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_left", "Cross", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_room2_chicken_multi_right", "Pick-up", near = BRIDGE_WEST, radius = 12)
                locOp("rd_bridge_right", "Cross", near = BRIDGE_WEST, radius = 12)
                locOp("rd_room2_grain_multi", "Pick-up", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_left", "Cross", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_right", "Cross", near = BRIDGE_WEST, radius = 12)
                locOp("rd_room2_chicken_multi", "Pick-up", near = SPISHYUS_ARRIVAL, radius = 12)
                locOp("rd_bridge_left", "Cross", near = SPISHYUS_ARRIVAL, radius = 12)
                // Five rooms: the exit finishes the run in Falador Park.
                locOp("rd_room1_exitdoor", "Open", near = BRIDGE_WEST, radius = 16, expectDialogue = true)
                expectComplete()
            },
            rdSetup,
        )

    /**
     * Sir Ren's combination door: the right word typed and the chat closed on his answer still solves the room, and the
     * door then opens on to the next room (it asked for the word again before).
     */
    @Test
    fun GameTestState.`recruitment drive ren's right word with the chat closed opens the door`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                talk("sir_amik_varze", at = AMIK, options = listOf("Yes."))
                expectState(RecruitmentDrive.STARTED)
                talk("rd_teleporter_guy", at = TIFFY, options = listOf("Yes, let's go!", "Can I have the clue for the door?"))
                expectNear(REN_ARRIVAL, radius = 8)
                locOp(
                    "rd_room5_exitdoor",
                    "Open",
                    near = REN_ARRIVAL,
                    radius = 16,
                    options = listOf("\$BITE"),
                    expectDialogue = true,
                    closeAt = CloseAt.AfterPages(0),
                )
                expectVarbit("rd_room5_complete", 1)
                expectState(RecruitmentDrive.STARTED)
                // On to the next room (1st of the six unsolved: Sir Spishyus).
                locOp("rd_room5_exitdoor", "Open", near = REN_ARRIVAL, radius = 16, expectDialogue = true)
                expectNear(SPISHYUS_ARRIVAL, radius = 8)
            },
            {
                complete(BLACK_KNIGHTS_FORTRESS)
                complete(DRUIDIC_RITUAL)
                random.next = 4 // Sir Tiffy's first room: Sir Ren Itchood.
                random.then = 1 // His word 1, BITE.
                random.then = 0 // After Ren: Sir Spishyus.
            },
        )

    /** Ms. Hynn's riddle answered right, the chat closed on her answer: the room counts and her door opens. */
    @Test
    fun GameTestState.`recruitment drive hynn's right answer with the chat closed counts`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                talk("sir_amik_varze", at = AMIK, options = listOf("Yes."))
                expectState(RecruitmentDrive.STARTED)
                talk(
                    "rd_teleporter_guy",
                    at = TIFFY,
                    options = listOf("Yes, let's go!", "The wolves."),
                    closeAt = CloseAt.AfterPages(0),
                )
                expectVarbit("rd_room7_complete", 1)
                expectState(RecruitmentDrive.STARTED)
                // On to the next room (1st of the six unsolved: Sir Spishyus).
                locOp("rd_room7_exitdoor", "Open", near = HYNN_ARRIVAL, radius = 16, expectDialogue = true)
                expectNear(SPISHYUS_ARRIVAL, radius = 8)
            },
            {
                complete(BLACK_KNIGHTS_FORTRESS)
                complete(DRUIDIC_RITUAL)
                random.next = 6 // Sir Tiffy's first room: Ms. Hynn Terprett.
                random.then = 4 // Her riddle 4 (the death sentence: "The wolves.").
                random.then = 0 // After Hynn: Sir Spishyus.
            },
        )

    /** Lady Table's right statue touched, the chat closed on her answer: the room counts and her door opens. */
    @Test
    fun GameTestState.`recruitment drive table's right statue with the chat closed counts`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                // Every roll 1 up to her room: Sir Tiffy's first room is Lady Table, and her statue layout is 1
                // (rd_statue_multi_6 missing). A fill, not one pin each: each talk with her rolls a new layout (and
                // shows it), so a re-done talk must roll the same one.
                fillRandom(1)
                talk("sir_amik_varze", at = AMIK, options = listOf("Yes."))
                expectState(RecruitmentDrive.STARTED)
                talk("rd_teleporter_guy", at = TIFFY, options = listOf("Yes, let's go!"))
                talk("rd_observer_room_2", at = TABLE_ARRIVAL)
                locOp(
                    "rd_statue_multi_6",
                    "Touch",
                    near = TABLE_ARRIVAL,
                    radius = 12,
                    expectDialogue = true,
                    closeAt = CloseAt.AfterPages(0),
                )
                expectVarbit("rd_room2_complete", 1)
                expectState(RecruitmentDrive.STARTED)
                // On to the next room (1st of the six unsolved: Sir Spishyus).
                clearPins()
                pinRandom(0)
                locOp("rd_room2_exitdoor", "Open", near = TABLE_ARRIVAL, radius = 16, expectDialogue = true)
                expectNear(SPISHYUS_ARRIVAL, radius = 8)
            },
            {
                complete(BLACK_KNIGHTS_FORTRESS)
                complete(DRUIDIC_RITUAL)
            },
        )

    /** Sir Tiffy refuses anyone carrying items, and nothing is taken or started. */
    @Test
    fun GameTestState.`recruitment drive tiffy refuses a full inventory`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                talk("sir_amik_varze", at = AMIK, options = listOf("Yes."))
                expectState(RecruitmentDrive.STARTED)
                give("bread")
                talk("rd_teleporter_guy", at = TIFFY, options = listOf("Yes, let's go!"))
                expectState(RecruitmentDrive.STARTED)
                expectCarrying("bread")
            },
            rdSetup,
        )

    /** Without Druidic Ritual Sir Amik refuses (requirements box) and the quest stays unstarted. */
    @Test
    fun GameTestState.`recruitment drive needs druidic ritual`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                talk("sir_amik_varze", at = AMIK)
                expectState(0)
            },
            { complete(BLACK_KNIGHTS_FORTRESS) },
        )

    /*
     * BUG (Recruitment Drive, transcript/runner): "Talking to Sir Tiffy Cashien after attempting
     * the tests once" has both options as a bare `action above`. QuestDialogueRunner resolves a
     * bare `above` only to a same-label option *in the same section*; there is none, so each pick
     * returns Repeat and the "Yes, let's go!" / "No, I've changed my mind." menu re-opens forever.
     * talkTiffy's runQuestBranch after the section is never reached: once a player has quit or
     * failed a run, Sir Tiffy can never send them back in (OSRS: the menu answers like the first
     * conversation). Fix: give those options their branches (or let a bare `above` fall back to
     * QuestDialogue.branch(FIRST_TIFFY, label)), then re-enable.
     *
     * Interruption case: start a run, quit through the room's entrance portal (back to Falador,
     * progress cleared), then talk to Sir Tiffy again.
     */
    @Test
    fun GameTestState.`recruitment drive quit a run then talk to tiffy again`() =
        runPlaythroughWith(
            playthrough(RECRUITMENT_DRIVE, RecruitmentDrive::class, TempSpawnsScript::class) {
                rdStartAndEnterTinley()
                // Leave the run through the entrance portal.
                locOp("rd_portal_room4_entrance", "Use", near = TINLEY_ARRIVAL, radius = 8)
                expectState(RecruitmentDrive.STARTED)
                // Back at Sir Tiffy: declining ends the chat; the quest is still started.
                talk("rd_teleporter_guy", options = listOf("No, I've changed my mind."))
                expectState(RecruitmentDrive.STARTED)
            },
            rdSetup,
        )

    /** Sir Amik starts it; Sir Tiffy is declined once, then takes you to Sir Tinley's room. */
    private fun PlaythroughBuilder.rdStartAndEnterTinley() {
        // Quick guide 1: Sir Amik Varze, White Knights' Castle 2nd floor.
        talk("sir_amik_varze", at = AMIK, options = listOf("Yes."))
        expectState(RecruitmentDrive.STARTED)
        talk("sir_amik_varze")
        expectState(RecruitmentDrive.STARTED)
        // Quick guide 3: Sir Tiffy in Falador Park (empty inventory). Declined first.
        talk("rd_teleporter_guy", at = TIFFY, options = listOf("No, I've changed my mind."))
        expectState(RecruitmentDrive.STARTED)
        talk("rd_teleporter_guy", options = listOf("Yes, let's go!"))
        expectState(RecruitmentDrive.STARTED)
    }

    private val rdSetup: GameTestScope.() -> Unit = {
        complete(BLACK_KNIGHTS_FORTRESS)
        complete(DRUIDIC_RITUAL)
        random.next = 3 // Sir Tiffy's first room: Sir Tinley.
        random.then = 5 // After Tinley: Ms. Hynn Terprett.
        random.then = 4 // Hynn's riddle 4 (the death sentence).
        random.then = 2 // After Hynn: Sir Kuam Ferentse.
        random.then = 1 // After Kuam (of 1, 2, 5, 6): Lady Table.
        random.then = 1 // Lady Table's statue layout 1 (rd_statue_multi_6 missing).
        random.then = 0 // After Lady Table (of 1, 5, 6): Sir Spishyus.
    }

    /* The Writing's on the Wall */

    /**
     * Start, Hudson's permission and every Land's End clue the current code lets a player find
     * (all but Jack's letter, see the disabled full route below). Ends on Land's End's detective
     * stage: without the letter Betty doesn't move it on.
     */
    @Test
    fun GameTestState.`writings on the wall playthrough`() =
        runPlaythroughWith(
            playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) {
                wotwStart()
                // Quick guide 3 (without the torso and its letter): the body on the bed.
                locOp(
                    "wotw_bed_lands_end_body_inspect",
                    "Inspect",
                    near = BETTY_LANDS_END,
                    radius = 12,
                    options = listOf("Inspect the head.", "Inspect the arms.", "Nothing."),
                    expectDialogue = true,
                )
                expectState(WritingsOnTheWall.DETECTIVE)
                wotwHouseAndNeighbours()
                // Quick guide 9: Betty. Without the letter the evidence isn't complete.
                talk(
                    "wotw_betty_lands_end",
                    options =
                        listOf(
                            "Did you see or hear anything before your father's death?",
                            "Do you know why someone would want your father dead?",
                            "I'll get back to it.",
                        ),
                )
                expectState(WritingsOnTheWall.DETECTIVE)
                expectCarrying("wotw_knife_lands_end")
                expectCarrying("wotw_news_lands_end")
            },
            wotwSetup,
        )

    /*
     * Fixed (fix/dialogue-menus, dialogue-above-loops); kept as the regression record.
     * BUGS (The Writing's on the Wall, transcript/runner), both on the Quick guide's route:
     * 1. "Inspecting Jack's body": the "Take the letter?" branch's `action other` sits under the
     *    box inside the inner Yes./No. menu, so after "Yes." the runner re-shows "Take the
     *    letter?" instead of "What would you like to do?" (OSRS: back to the body menu). The step
     *    below fails with `option label not found: "Inspect the legs."; options seen: [Yes., No.]`.
     * 2. "Talking to Betty after finding all evidence": all three options are a bare `action
     *    above` with no same-label option in that section, so each pick re-opens the menu forever
     *    and talkBetty's advance(EVIDENCE) is never reached: Land's End can't be finished (OSRS:
     *    the options answer as in "Talking to Betty (2)" and "I'll get back to it." ends it).
     * Fix both (re-indent the letter branch's `other` one level up; give the evidence menu its
     * branches or resolve a bare `above` through the earlier Betty section), then re-enable. The
     * script stops at Hosidius before the window: Bernard's house needs the real window / door
     * geometry (passThroughWall, the inside-the-house coords check), which only the real map has.
     */
    @Test
    fun GameTestState.`writings on the wall quick guide route`() =
        runPlaythroughWith(
            playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) {
                wotwStart()
                // Quick guide 3: every part of the body; the torso hides a coded letter.
                locOp(
                    "wotw_bed_lands_end_body_inspect",
                    "Inspect",
                    near = BETTY_LANDS_END,
                    radius = 12,
                    options =
                        listOf(
                            "Inspect the head.",
                            "Inspect the arms.",
                            "Inspect the torso.",
                            "Yes.",
                            "Inspect the legs.",
                            "Nothing.",
                        ),
                    expectDialogue = true,
                )
                expectState(WritingsOnTheWall.DETECTIVE)
                expectCarrying("wotw_letter_lands_end")
                wotwHouseAndNeighbours()
                // Quick guide 9: Betty, with every clue: the evidence is complete.
                talk(
                    "wotw_betty_lands_end",
                    options =
                        listOf(
                            "Did you see or hear anything before your father's death?",
                            "I'll get back to it.",
                            "I'll get back to it.",
                        ),
                )
                expectState(WritingsOnTheWall.EVIDENCE)
                // Quick guide 10: Sergeant Hudson sends Betty to her uncle's in Hosidius.
                talk("wotw_hudson_lands_end")
                expectState(WritingsOnTheWall.HOSIDIUS)
                // Hosidius: Betty outside Bernard's house.
                talk("wotw_betty_hosidius", at = coords("0_27_54_57_62"))
                expectState(WritingsOnTheWall.AT_HOUSE)
            },
            wotwSetup,
        )

    /**
     * Interruption: walk away from Lan before showing him the knife ("Actually, I'll be back
     * later."), then show it to him: nothing is lost, the quest doesn't move.
     */
    @Test
    fun GameTestState.`writings on the wall leave lan then show the knife`() =
        runPlaythroughWith(
            playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) {
                wotwStart()
                locOp(
                    "wotw_butcher_bed_lands_end",
                    "Search",
                    near = LAN,
                    radius = 12,
                    expectDialogue = true,
                )
                expectCarrying("wotw_knife_lands_end")
                talk(
                    "kw_butcher_lan",
                    at = LAN,
                    options =
                        // With the knife Lan has six options: the exit is on the "More..." page.
                        listOf(
                            "What do you know about the victim?",
                            "More...",
                            "Actually, I'll be back later.",
                        ),
                )
                expectState(WritingsOnTheWall.DETECTIVE)
                expectCarrying("wotw_knife_lands_end")
                useOnNpc("wotw_knife_lands_end", "kw_butcher_lan")
                expectState(WritingsOnTheWall.DETECTIVE)
                expectCarrying("wotw_knife_lands_end")
            },
            wotwSetup,
        )

    /** Quick guide 1-2: Betty starts it, Sergeant Hudson lets you help. */
    private fun PlaythroughBuilder.wotwStart() {
        talk("wotw_betty_lands_end", at = BETTY_LANDS_END, options = listOf("Yes."))
        expectState(WritingsOnTheWall.STARTED)
        talk("wotw_betty_lands_end")
        expectState(WritingsOnTheWall.STARTED)
        talk("wotw_hudson_lands_end", at = coords("0_23_53_44_44"))
        expectState(WritingsOnTheWall.DETECTIVE)
    }

    /** Quick guide 4-8: the shelves and blood, Lan's bed and knife, Lan and Hugor. */
    private fun PlaythroughBuilder.wotwHouseAndNeighbours() {
        locOp("wotw_shelves_lands_end", "Search", near = BETTY_LANDS_END, radius = 12)
        expectCarrying("wotw_news_lands_end")
        locOp("wotw_blood_lands_end_inspect", "Inspect", near = BETTY_LANDS_END, radius = 12)
        expectState(WritingsOnTheWall.DETECTIVE)
        talk(
            "kw_butcher_lan",
            at = LAN,
            options =
                listOf(
                    "What do you know about the victim?",
                    "Did you see or hear anything around the time of the murder?",
                    "Do you know why someone would want the victim dead?",
                    // No knife yet: the knife line is hidden, so the five fit on one page.
                    "Actually, I'll be back later.",
                ),
        )
        locOp("wotw_butcher_bed_lands_end", "Search", near = LAN, radius = 12, expectDialogue = true)
        expectCarrying("wotw_knife_lands_end")
        useOnNpc("wotw_knife_lands_end", "kw_butcher_lan")
        expectCarrying("wotw_knife_lands_end")
        talk(
            "kw_hugor",
            at = coords("0_23_53_39_28"),
            options =
                listOf(
                    "What do you know about the victim?",
                    "Did you see or hear anything around the time of the murder?",
                    "Do you know why someone would want the victim dead?",
                    "That's all for now.",
                ),
        )
        expectState(WritingsOnTheWall.DETECTIVE)
    }

    private val wotwSetup: GameTestScope.() -> Unit = {
        level(BaseStats.agility, 22)
        level(BaseStats.thieving, 20)
    }

    /* A Ruff Situation */

    /**
     * Talia to the outlaw camp. Stops when the outlaws attack: they must be killed (the runner's
     * `kill` needs NpcDeathScript, not on this module's classpath), so the third puppy and the
     * hand-in at the shelter aren't reached.
     */
    @Test
    fun GameTestState.`a ruff situation playthrough`() =
        runPlaythroughWith(
            playthrough(A_RUFF_SITUATION, RuffSituation::class, TempSpawnsScript::class) {
                ruffToGoblins()
                // Quick guide: a stuffed dog from grain, fur, a needle and thread.
                give("grain")
                give("fur")
                give("needle")
                give("thread")
                useOnHeld("grain", "fur", options = listOf("Yes."), expectDialogue = true)
                expectCarrying("dogq_stuffed_dog")
                expectCarrying("needle")
                // The goblins take it, then (talked to again) let the second puppy go.
                talk("dogq_goblin_picklenose_multi")
                expectState(RuffSituation.TRADED)
                talk("dogq_goblin_picklenose_multi")
                expectState(RuffSituation.PUPPY_TWO_FREE)
                npcOp(
                    "dogq_puppy_two_multi",
                    "Pick-up",
                    at = coords("0_48_53_59_46"),
                    expectDialogue = false,
                )
                expectState(RuffSituation.PUPPY_TWO)
                expectCarrying("dogq_puppy_one_object")
                expectCarrying("dogq_puppy_two_object")
                // Two puppies aren't all of them: Talia doesn't take them yet.
                talk("dogq_talia")
                expectState(RuffSituation.PUPPY_TWO)
                expectCarrying("dogq_puppy_one_object")
                expectCarrying("dogq_puppy_two_object")
                // The dog by the goblins sniffs out the third puppy.
                npcOp(
                    "dogq_varrock_stray_dog_multi_quest_goblin_post",
                    "Interact",
                    at = coords("0_48_53_63_46"),
                )
                expectState(RuffSituation.OUTLAWS)
                // At the outlaw camp: the cutscene, then the outlaws (spawned by the quest) attack.
                npcOp(
                    "dogq_varrock_stray_dog_multi_quest_outlaw",
                    "Interact",
                    at = coords("0_49_54_0_11"),
                )
                expectState(RuffSituation.FIGHTING)
                npcOp("dogq_varrock_stray_dog_multi_quest_outlaw", "Interact")
                expectState(RuffSituation.FIGHTING)
                // Stops here: see above (the outlaws must die).
            },
            ruffSetup,
        )

    /**
     * Interruption: decline the stuffed-dog craft (nothing used up), make it, hand it to the
     * goblins, then talk to them again (the trade isn't repeated; QH 66 -> 70 frees puppy two).
     */
    @Test
    fun GameTestState.`a ruff situation decline the craft then trade`() =
        runPlaythroughWith(
            playthrough(A_RUFF_SITUATION, RuffSituation::class, TempSpawnsScript::class) {
                ruffToGoblins()
                give("grain")
                give("fur")
                give("needle")
                give("thread")
                useOnHeld("grain", "fur", options = listOf("No."), expectDialogue = true)
                expectState(RuffSituation.GOBLINS_MET)
                expectCarrying("grain")
                expectCarrying("fur")
                expectCarrying("needle")
                expectCarrying("thread")
                useOnHeld("grain", "fur", options = listOf("Yes."), expectDialogue = true)
                expectCarrying("dogq_stuffed_dog")
                expectState(RuffSituation.STUFFED)
                talk("dogq_goblin_picklenose_multi")
                expectState(RuffSituation.TRADED)
                talk("dogq_goblin_picklenose_multi")
                expectState(RuffSituation.PUPPY_TWO_FREE)
                expectCarrying("dogq_puppy_one_object")
            },
            ruffSetup,
        )

    /*
     * BUG (A Ruff Situation, transcript/runner): after declining Talia once, "Talking to Talia
     * again" runs; both its options are a bare `action above` with no same-label option in that
     * section, so the "Start the A Ruff Situation quest?" menu re-opens forever and talkTalia's
     * advance(STARTED) is never reached: a player who said "No." can never start the quest (OSRS:
     * "Yes." starts it as in the first conversation). Fix the section (or let a bare `above`
     * resolve through "Talking to Talia"), then re-enable.
     */
    @Test
    fun GameTestState.`a ruff situation decline talia then start`() =
        runPlaythroughWith(
            playthrough(A_RUFF_SITUATION, RuffSituation::class, TempSpawnsScript::class) {
                talk("dogq_talia", at = TALIA, options = listOf("No."))
                expectState(0)
                talk("dogq_talia", options = listOf("Yes."))
                expectState(RuffSituation.STARTED)
            },
            ruffSetup,
        )

    /** Quick guide up to meeting the goblins: Talia, Gertrude, the guard, the den, puppy one. */
    private fun PlaythroughBuilder.ruffToGoblins() {
        val den = coords("0_49_53_60_23")
        // Talia at the dog shelter.
        talk("dogq_talia", at = TALIA, options = listOf("Yes."))
        expectState(RuffSituation.STARTED)
        talk("dogq_talia")
        expectState(RuffSituation.TALIA_AGAIN)
        // Gertrude, west of Varrock.
        talk("gertrude", at = coords("0_49_53_15_17"), options = listOf("Ask about lost dogs."))
        expectState(RuffSituation.STRAY)
        // The guard south of the west Varrock bank (the stray dog barking at him).
        talk("dogq_varrock_guard_multi", at = coords("0_49_53_44_32"))
        expectState(RuffSituation.DEN)
        // The den: the dog points at it, then the newspaper, box and bedding.
        npcOp("dogq_varrock_stray_dog_multi_quest_den", "Interact", at = den)
        expectState(RuffSituation.DEN)
        locOp("dogq_den_scraps", "Inspect", near = den, radius = 10, expectDialogue = true)
        locOp("dogq_den_box", "Inspect", near = den, radius = 10, expectDialogue = true)
        locOp("dogq_den_bed", "Inspect", near = den, radius = 10, expectDialogue = true)
        expectState(RuffSituation.DEN_DONE)
        npcOp("dogq_varrock_stray_dog_multi_quest_den", "Interact")
        expectState(RuffSituation.DOG_AT_GUILD)
        // She leads you north of the Cooks' Guild: Picklenose drops a puppy.
        val guild = coords("0_49_54_10_0")
        npcOp("dogq_varrock_stray_dog_multi_quest_goblin", "Interact", at = guild)
        expectState(RuffSituation.GOBLINS)
        npcOp("dogq_puppy_one_multi", "Pick-up", at = coords("0_49_53_9_63"), expectDialogue = false)
        expectState(RuffSituation.PUPPY_ONE)
        expectCarrying("dogq_puppy_one_object")
        // She follows you to the goblins.
        npcOp("dogq_varrock_stray_dog_multi_quest_goblin", "Interact", at = guild)
        expectState(RuffSituation.DOG_FOLLOWS)
        // The goblins want a guard dog.
        talk("dogq_goblin_picklenose_multi", at = coords("0_48_53_60_44"))
        expectState(RuffSituation.GOBLINS_MET)
        // Back without the items: they list what's missing.
        talk("dogq_goblin_picklenose_multi")
        expectState(RuffSituation.GOBLINS_MET)
    }

    private val ruffSetup: GameTestScope.() -> Unit = { level(BaseStats.crafting, 15) }

    /* Making History */

    /**
     * The whole quest, the chest dug up north of Castle Wars with a spade (SpadeDig's Dig).
     */
    @Test
    fun GameTestState.`making history playthrough`() =
        runPlaythroughWith(
            playthrough(MAKING_HISTORY, MakingHistory::class, SpadeDig::class) {
                mhToLathas()
                // Reporting back 2: King Lathas, Ardougne Castle 1st floor.
                talk("kinglathas", at = LATHAS, options = listOf("Talk about the outpost."))
                expectState(MakingHistory.KING_LETTER)
                expectCarrying("makinghistory_letter2")
                // Reporting back 3: Jorral; the enchanted key is kept.
                talk("makinghistory_jorral")
                expectComplete()
                expectCarrying("coins", 750)
                expectCarrying("makinghistory_key")
            },
            mhSetup,
        )

    /**
     * Interruption: start the hand-in to King Lathas and back out ("Talk about something else."),
     * then hand it in: the letter is still there, the stage moves once.
     */
    @Test
    fun GameTestState.`making history back out of lathas then hand in`() =
        runPlaythroughWith(
            playthrough(MAKING_HISTORY, MakingHistory::class, SpadeDig::class) {
                mhToLathas()
                talk("kinglathas", at = LATHAS, options = listOf("Talk about something else."))
                expectState(MakingHistory.LETTER)
                expectCarrying("makinghistory_letter1")
                talk("kinglathas", options = listOf("Talk about the outpost."))
                expectState(MakingHistory.KING_LETTER)
                expectCarrying("makinghistory_letter2")
                // Talking to him again doesn't hand out (or advance) anything more.
                talk("kinglathas", options = listOf("Talk about the outpost."))
                expectState(MakingHistory.KING_LETTER)
                expectCarrying("makinghistory_letter2")
            },
            mhSetup,
        )

    /** Starting out, the three leads and the first report: Jorral's letter for the king. */
    private fun PlaythroughBuilder.mhToLathas() {
        val jorral = coords("0_38_52_4_18")
        val droalak = coords("0_57_54_11_19")
        // Starting out: Jorral at the outpost.
        talk(
            "makinghistory_jorral",
            at = jorral,
            options = listOf("Tell me more.", "Yes.", "Got to go, bye!"),
        )
        expectState(MakingHistory.STARTED)
        talk("makinghistory_jorral", options = listOf("Got to go, bye!"))
        expectState(MakingHistory.STARTED)
        // Erin the silver merchant lends the enchanted key.
        talk(
            "silver_merchant_ardougne",
            at = coords("0_41_51_34_51"),
            options = listOf("Ask about the outpost."),
        )
        expectCarrying("makinghistory_key")
        // Feeling it in Ardougne (over 200 tiles from the chest): "It's freezing".
        heldOp("makinghistory_key", "Feel", expectDialogue = true)
        // The dig north of Castle Wars (MakingHistory.CHEST_SPOT, 2442,3139): there the key is
        // "steaming" and a spade digs up the chest; then the key opens it.
        give("spade")
        standAt(MH_CHEST_SPOT)
        heldOp("makinghistory_key", "Feel", expectDialogue = true)
        heldOp("spade", "Dig", expectDialogue = true)
        expectCarrying("makinghistory_chest")
        useOnHeld("makinghistory_key", "makinghistory_chest", expectDialogue = true)
        expectCarrying("makinghistory_journal")
        expectCarrying("makinghistory_key")
        expectState(MakingHistory.STARTED)
        // Droalak the ghost (ghostspeak worn), Melina takes a strung sapphire amulet.
        give("amulet_of_ghostspeak")
        wear("amulet_of_ghostspeak")
        talk("makinghistory_droalak_multi", at = droalak)
        give("strung_sapphire_amulet")
        talk("makinghistory_melina_multi", at = coords("0_57_54_27_25"))
        talk("makinghistory_droalak_multi")
        expectCarrying("makinghistory_scroll1")
        expectState(MakingHistory.STARTED)
        // Dron won't talk until Blanin has told you about him.
        val dron = coords("0_41_57_35_53")
        talk("makinghistory_dron", at = dron)
        talk("makinghistory_blanin", at = coords("0_41_57_50_22"))
        talk(
            "makinghistory_dron",
            options =
                listOf(
                    "I'm after important answers.",
                    "Why, you're the famous warrior Dron!",
                    "An iron mace",
                    "Breakfast",
                    "Lunch",
                    "Bunnies",
                    "Red",
                    "36",
                    "8",
                    "Fifth and Fourth",
                    "North East side of town",
                    "Blanin",
                    "Fluffy",
                    "12, but what does that have to do with anything?",
                ),
        )
        expectState(MakingHistory.STARTED)
        // Reporting back 1: journal, scroll and Dron's story to Jorral; he writes to the king.
        talk("makinghistory_jorral")
        expectState(MakingHistory.LETTER)
        expectCarrying("makinghistory_letter1")
    }

    private val mhSetup: GameTestScope.() -> Unit = {
        complete(PRIEST_IN_PERIL)
        complete(RESTLESS_GHOST)
    }

    /* Harness */

    /**
     * [runPlaythrough] with [setup] run on the fresh scope before the first step (quest
     * requirements, stats, the quests' random picks).
     */
    private fun GameTestState.runPlaythroughWith(
        playthrough: Playthrough,
        setup: GameTestScope.() -> Unit,
    ) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        // The runner's inv_items -> OpU bridges: without them every use-on step was "Nothing
        // interesting happens" (WotW's knife on Lan).
        val realCollision = realCollision()
        val scripts = ((playthrough.scripts + INV_U_BRIDGES) + strictLocScripts()).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, strictChildModule(), *scripts) { deps ->
            setup()
            PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
        }
    }

    private companion object {
        /* Recruitment Drive */
        val AMIK = coords("2_46_52_16_9")
        val TIFFY = coords("0_46_52_53_45")
        /** RecruitmentDrive.ARRIVALS (one step inside each room's entrance portal). */
        val TINLEY_ARRIVAL = CoordGrid(2472, 4956, 0)
        val REN_ARRIVAL = CoordGrid(2440, 4956, 0)
        val HYNN_ARRIVAL = CoordGrid(2451, 4936, 0)
        /** RecruitmentDrive.kt: Sir Leye's spawn, the room arrivals, the west end of the bridge. */
        val LEYE = CoordGrid(2460, 4963, 0)
        val KUAM_ARRIVAL = CoordGrid(2456, 4964, 0)
        val TABLE_ARRIVAL = CoordGrid(2459, 4979, 0)
        val SPISHYUS_ARRIVAL = CoordGrid(2489, 4972, 0)
        val BRIDGE_WEST = CoordGrid(2476, 4972, 0)

        /* The Writing's on the Wall */
        val BETTY_LANDS_END = coords("0_23_53_46_45")
        val LAN = coords("0_23_53_27_31")

        /* A Ruff Situation */
        val TALIA = coords("0_47_54_29_1")

        /* Making History */
        val LATHAS = coords("1_40_51_18_30")
        /** `MakingHistory.CHEST_SPOT` (2442,3139): the chest's dig spot north of Castle Wars. */
        val MH_CHEST_SPOT = coords("0_38_49_10_3")

        /** Marks another quest (a requirement) complete. */
        fun GameTestScope.complete(quest: QuestDef) {
            player.setQuestState(quest, quest.complete)
        }

        fun GameTestScope.level(stat: StatType, level: Int) {
            player.setBaseLevel(stat, level)
            player.setCurrentLevel(stat, level)
        }
    }
}
