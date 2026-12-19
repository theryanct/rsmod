package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.golem.TheGolem
import org.rsmod.content.quests.golem.TheGolem.Companion.THE_GOLEM
import org.rsmod.map.CoordGrid

/**
 * The Golem, one step per OSRS Wiki Quick guide step: the letter and the broken golem in Uzer, four
 * soft clay, Elissa at the Digsite, Varmen's notes in the Exam Centre, Curator Haig and the museum
 * display case, the statuette in the empty alcove under Uzer and the statues turned, the portal and
 * back, black dye, the phoenix quill, the program and the golem's head.
 *
 * The two Thieving rolls are driven with the roll pinned to succeed: the curator's pickpocket (the
 * display cabinet key) and the Desert Phoenix's feather. The world spawns the `golem_golem`
 * multinpc base; the quest's state npcs are its variants.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GolemPlaythroughTest {
    @Test
    fun GameTestState.`the golem playthrough`() =
        runPlaythrough(
            playthrough(THE_GOLEM, TheGolem::class) {
                startAndRepair()
                statuette()
                // Interruption: log out and back in with the statuette in the alcove: the quest
                // state, the alcove and the held items survive.
                relog()
                expectState(PLACED)
                expectVarbit("golem_statuettestatusd", STATUE_D_RIGHT)
                expectCarrying("golem_golemkey")
                expectCarrying("golem_mushroom")
                portal()
                program()
                // Quick guide: the strange implement opens the head, then the program goes in.
                useOnNpc("golem_golemkey", "golem_golem", expectDialogue = false)
                expectVarbit("golem_head_open", 1)
                useOnNpc("golem_program", "golem_golem")
                expectComplete()
                // Finished the normal way, the golem_clay completion var already holds (repaired).
                expectVarbit("golem_clay", 4)
                expectNotCarrying("golem_program")
                expectVarbit("golem_head_open", 0)
            }
        )

    /**
     * Interruption (the fixed close-at-hand-in bug): the program leaves the inventory when it goes
     * into the golem's head, so closing the golem's "New instructions..." chat on its first page
     * must still finish the quest (OSRS: the quest completes).
     */
    @Test
    fun GameTestState.`the golem close the program dialogue mid hand-in`() =
        runPlaythrough(
            playthrough(THE_GOLEM, TheGolem::class) {
                startAndRepair()
                statuette()
                portal()
                program()
                useOnNpc("golem_golemkey", "golem_golem", expectDialogue = false)
                expectVarbit("golem_head_open", 1)
                useOnNpc("golem_program", "golem_golem", closeAt = CloseAt.AfterPages(0))
                expectComplete()
                expectNotCarrying("golem_program")
                expectVarbit("golem_head_open", 0)
            }
        )

    /**
     * The statuette is lost before it's in the alcove: the cabinet key on the empty case gives
     * another (Wiki). With one in the backpack the case gives none.
     */
    @Test
    fun GameTestState.`the golem a lost statuette is taken from the case again`() =
        runPlaythrough(
            playthrough(THE_GOLEM, TheGolem::class) {
                statuetteLost()
                cabinetKey()
                openCase()
                expectState(STATUETTE)
                cabinetKey()
                useOnLoc("golem_statuettekey", "vm_timeline_terracotta_statue", near = MUSEUM_UPSTAIRS, radius = 24)
                expectMessage("You have already taken the statuette.")
                expectCarrying("golem_statuette", 1)
                placeStatuette()
                expectState(PLACED)
            }
        )

    /** The curator after the statuette was lost (Wiki); his menu has no way out, so the chat is closed. */
    @Test
    fun GameTestState.`the golem the curator says the lost statuette is back`() =
        runPlaythrough(
            playthrough(THE_GOLEM, TheGolem::class) {
                statuetteLost()
                talk(
                    "curator",
                    at = CURATOR,
                    options = listOf("I'm looking for a statuette recovered from the city of Uzer."),
                    closeAt = CloseAt.AfterPages(4),
                )
                expectHeard("That statuette was stolen recently, but now it's been returned.")
            }
        )

    /** Any save where the statuette was taken from the museum and isn't carried or placed. */
    private fun PlaythroughBuilder.statuetteLost() {
        forceState(STATUETTE)
        setVarbit("golem_clay", 4)
        setVarbit("golem_b", 3)
        setVarbit("golem_retrieved_statuette", 1)
        setLevel("thieving", 25)
    }

    /** Quick guide "Starting the quest": the letter, the golem, four soft clay. */
    private fun PlaythroughBuilder.startAndRepair() {
        setLevel("crafting", 19)
        setLevel("thieving", 25)
        pickUp("golem_letter", near = LETTER)
        expectCarrying("golem_letter")
        talk("golem_golem", at = GOLEM, options = listOf("Yes"))
        expectState(STARTED)
        give("softclay", 4)
        // Wiki: 20 Crafting to repair it (not needed to start).
        useOnNpc("softclay", "golem_golem", expectDialogue = false)
        expectMessage("You need a Crafting level of 20 to repair the golem.")
        expectVarbit("golem_clay", 0)
        setLevel("crafting", 20)
        repeat(4) { useOnNpc("softclay", "golem_golem") }
        expectState(REPAIRED)
        expectNotCarrying("softclay")
        expectVarbit("golem_clay", 4)
    }

    /**
     * Quick guide "The statuette": the black mushroom, the strange implement, the golem again,
     * Elissa, Varmen's notes, Curator Haig and the display case.
     */
    private fun PlaythroughBuilder.statuette() {
        locOp("golem_black_mushrooms", "Pick", near = GOLEM, radius = 24, expectDialogue = true)
        expectCarrying("golem_mushroom")
        locOp("golem_insidestairs_top", "Climb-down", near = GOLEM, radius = 24)
        pickUp("golem_golemkey", near = IMPLEMENT)
        expectCarrying("golem_golemkey")
        talk("golem_golem", options = listOf("How do I open the portal?"))
        expectState(REPAIRED)
        talk(
            "golem_elissa",
            at = ELISSA,
            options = listOf("I found a letter in the desert with your name on."),
        )
        expectState(REPAIRED)
        expectVarbit("golem_b", 2) // QH questSideState: Elissa
        locOp("golem_bookcase", "Search", near = EXAM_CENTRE, radius = 24)
        expectCarrying("golem_notes")
        heldOp("golem_notes", "Read")
        expectState(REPAIRED)
        expectVarbit("golem_b", 3) // notes read
        talk(
            "curator",
            at = CURATOR,
            options =
                listOf(
                    "I'm looking for a statuette recovered from the city of Uzer.",
                    "I want to open a portal to the lair of an elder-demon.",
                ),
        )
        expectState(REPAIRED)
        expectVarbit("golem_b", 3) // 2-bit varbit: notes read stays the side value
        cabinetKey()
        openCase()
        expectNotCarrying("golem_statuettekey")
        expectVarbit("golem_retrieved_statuette", 1)
        expectState(STATUETTE)
        placeStatuette()
    }

    /** Pickpocketing the curator: the Thieving roll (statRandom) pinned to succeed (0). */
    private fun PlaythroughBuilder.cabinetKey() {
        pinRandom(0)
        npcOp("curator", "Pickpocket", at = CURATOR)
        expectCarrying("golem_statuettekey")
    }

    private fun PlaythroughBuilder.openCase() {
        useOnLoc(
            "golem_statuettekey",
            "vm_timeline_terracotta_statue",
            near = MUSEUM_UPSTAIRS,
            radius = 24,
            expectDialogue = true,
        )
        expectCarrying("golem_statuette")
    }

    /** Quick guide "The portal": back under Uzer, the statuette into the empty alcove. */
    private fun PlaythroughBuilder.placeStatuette() {
        locOp("golem_insidestairs_top", "Climb-down", near = GOLEM, radius = 24)
        useOnLoc("golem_statuette", "golem_statuetted", near = ALCOVES, radius = 24)
        expectNotCarrying("golem_statuette")
        expectVarbit("golem_statuettestatusd", STATUE_D_RIGHT)
    }

    /** Quick guide "The portal": turn the four statues, through the doors and back. */
    private fun PlaythroughBuilder.portal() {
        for (statue in listOf("a", "b", "c")) {
            locOp("golem_statuette$statue", "Turn", near = ALCOVES, radius = 24)
            expectVarbit("golem_statuettestatus$statue", STATUE_LEFT)
            expectState(PLACED)
        }
        locOp("golem_statuetted", "Turn", near = ALCOVES, radius = 24)
        expectVarbit("golem_statuettestatusd", STATUE_LEFT)
        expectState(PORTAL_OPEN)
        locOp("golem_demon_door", "Enter", near = ALCOVES, radius = 32)
        expectState(THRONE_SEEN)
        locOp("golem_demon_portal", "Enter", near = THRONE_ROOM, radius = 32)
        locOp("golem_insidestairs_base", "Climb-up", near = ALCOVES, radius = 32)
        // Quick guide "The golem": the golem won't believe the demon is dead.
        talk("golem_golem")
        expectState(NEEDS_PROGRAM)
    }

    /** Quick guide "The golem": black dye, the phoenix quill, the golem, the program. */
    private fun PlaythroughBuilder.program() {
        give("vial_empty")
        give("pestle_and_mortar")
        useOnHeld("pestle_and_mortar", "golem_mushroom", expectDialogue = true)
        expectCarrying("golem_ink")
        expectNotCarrying("golem_mushroom")
        // Stealing the Desert Phoenix's feather: 25 Thieving, the roll (statRandom) pinned to
        // succeed (0).
        setLevel("thieving", 25)
        pinRandom(0)
        npcOp("golem_phoenix", "Grab-feather", at = PHOENIX, expectDialogue = false)
        idle(2)
        expectCarrying("golem_phoenixfeather")
        useOnHeld("golem_phoenixfeather", "golem_ink", expectDialogue = true)
        expectCarrying("golem_pen")
        talk("golem_golem")
        expectState(NEEDS_PROGRAM)
        give("papyrus")
        useOnHeld("golem_pen", "papyrus", expectDialogue = true)
        expectCarrying("golem_program")
    }

    private companion object {
        const val STARTED = 1
        const val REPAIRED = 2
        // Real OSRS values (Quest Helper TheGolem); 2 also covers Elissa/notes/Curator (golem_b).
        const val STATUETTE = 3
        const val PLACED = 4
        const val PORTAL_OPEN = 5
        const val THRONE_SEEN = 6
        const val NEEDS_PROGRAM = 7

        /** golem_statuettestatusd: the placed statuette faces right (2). */
        const val STATUE_D_RIGHT = 2

        /** Every statue facing left (1): the door's pattern (authored, see TheGolem). */
        const val STATUE_LEFT = 1

        val GOLEM = coords("0_54_48_32_18")
        val LETTER = coords("0_54_48_23_20")
        val IMPLEMENT = coords("0_42_76_25_49")
        val ALCOVES = coords("0_42_76_34_21")
        val THRONE_ROOM = coords("2_42_76_31_21")
        val ELISSA = coords("0_52_53_46_42")
        val EXAM_CENTRE = coords("0_52_52_40_25")
        val CURATOR = coords("0_50_53_56_56")
        val MUSEUM_UPSTAIRS = coords("1_50_53_58_52")
        /** golem_phoenix spawn (npcs_members_infobox), as DiaryGapsDesertTest. */
        val PHOENIX = CoordGrid(3419, 3155, 0)
    }
}
