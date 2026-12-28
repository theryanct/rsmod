package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall
import org.rsmod.content.quests.writingsonthewall.WritingsOnTheWall.Companion.WRITINGS_ON_THE_WALL
import org.rsmod.map.CoordGrid

/**
 * The Writing's on the Wall, one step per OSRS Wiki Quick guide step, from state 0 to complete
 * through the real ops: Land's End (Betty, Sergeant Hudson, Jack's body, the shelves and blood,
 * Lan and his bed's knife, Hugor, Betty, Hudson), Bernard's house by the Tithe Farm (the window,
 * the door, the basement, the body and shelves, the bookcase's certificate, the compost bin's head,
 * Joyce, the monk, Betty), Port Piscarilius (the cell, the loose plank, Jensen's house on three
 * floors, the cell's blood), the Shayzien war tent (an `onZone` scene), Edwards' house, Kyle,
 * Hudson, and the lair under the plant west of Watson's house.
 *
 * Every Quest Helper value the quest writes is asserted in order (2, 4, 6, 12, 14, 16, 18, 20, 24,
 * 26, 28, 30, 32, 34, 36, 38, 40, 42, 44, 48) with a relog after each stage, except 22: it is
 * written when "Let's get going." is picked and the same chat ends in the cell (24); closed there
 * the player would be left in Hosidius at 22, where no Betty shows (her basement child is 16-20).
 * 20 is seen by first answering "I need to do something else first." (her offer then stands). 44
 * is seen by closing the lair scene on its first page: re-inspecting the blood replays it.
 *
 * Npcs are the world / quest spawns of the cache's multinpcs (Betty, Hudson); loc coords are the
 * real map's (maplocs). Walls used from one side stand on that side's tile (`from`): the west
 * window and front door of Bernard's house, the cell's north wall.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WritingsOnTheWallPlaythroughTest {
    @Test
    fun GameTestState.`writings on the wall full playthrough`() =
        runPlaythrough(
            playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) {
                setLevel("agility", AGILITY)
                setLevel("thieving", THIEVING)
                landsEnd()
                hosidius()
                piscarilius()
                shayzien()
            }
        )

    /**
     * Requirements: Betty doesn't ask for help below 22 Agility or 20 Thieving; at both she starts
     * it.
     */
    @Test
    fun GameTestState.`writings on the wall needs 22 agility and 20 thieving`() =
        runPlaythrough(
            playthrough(WRITINGS_ON_THE_WALL, WritingsOnTheWall::class) {
                setLevel("agility", AGILITY - 1)
                setLevel("thieving", THIEVING)
                talk("wotw_betty_lands_end", at = BETTY_LANDS_END)
                expectState(0)
                setLevel("agility", AGILITY)
                setLevel("thieving", THIEVING - 1)
                talk("wotw_betty_lands_end")
                expectState(0)
                setLevel("thieving", THIEVING)
                talk("wotw_betty_lands_end", options = listOf("Yes."))
                expectState(WritingsOnTheWall.STARTED)
            }
        )

    private fun PlaythroughBuilder.landsEnd() {
        // Betty outside the northernmost house; Sergeant Hudson lets you help.
        talk("wotw_betty_lands_end", at = BETTY_LANDS_END, options = listOf("Yes."))
        expectState(WritingsOnTheWall.STARTED)
        relog()
        talk("wotw_hudson_lands_end", at = HUDSON_LANDS_END)
        expectState(WritingsOnTheWall.DETECTIVE)
        relog()
        // Jack's body: every part; the torso hides a coded letter.
        locOp(
            "wotw_bed_lands_end_body_inspect",
            "Inspect",
            near = JACK,
            radius = 1,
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
        expectCarrying("wotw_letter_lands_end")
        // The shelves beside the door, the blood north of it.
        locOp("wotw_shelves_lands_end", "Search", near = LE_SHELVES, radius = 1)
        expectCarrying("wotw_news_lands_end")
        locOp("wotw_blood_lands_end_inspect", "Inspect", near = LE_BLOOD, radius = 1)
        expectVarbit("wotw_lands_end_wall", 1)
        // Lan the Butcher (no knife yet), his bed, the knife shown to him; Hugor.
        talk(
            "kw_butcher_lan",
            at = LAN,
            options =
                listOf(
                    "What do you know about the victim?",
                    "Did you see or hear anything around the time of the murder?",
                    "Do you know why someone would want the victim dead?",
                    "Actually, I'll be back later.",
                ),
        )
        locOp("wotw_butcher_bed_lands_end", "Search", near = LAN_BED, radius = 1, expectDialogue = true)
        expectCarrying("wotw_knife_lands_end")
        useOnNpc("wotw_knife_lands_end", "kw_butcher_lan")
        expectVarbit("wotw_lands_end_butcher_questioned", 1)
        talk(
            "kw_hugor",
            at = HUGOR,
            options =
                listOf(
                    "What do you know about the victim?",
                    "Did you see or hear anything around the time of the murder?",
                    "Do you know why someone would want the victim dead?",
                    "That's all for now.",
                ),
        )
        expectState(WritingsOnTheWall.DETECTIVE)
        // The clue items, then Betty: the evidence is complete.
        heldOp("wotw_letter_lands_end", "Read", expectDialogue = true)
        heldOp("wotw_news_lands_end", "Read", expectDialogue = true)
        heldOp("wotw_knife_lands_end", "Inspect", expectDialogue = true)
        talk(
            "wotw_betty_lands_end",
            at = BETTY_LANDS_END,
            options =
                listOf(
                    "Did you see or hear anything before your father's death?",
                    "I'll get back to it.",
                    "I'll get back to it.",
                ),
        )
        expectState(WritingsOnTheWall.EVIDENCE)
        relog()
        // Hudson: he leaves, Betty sends you to her uncle's.
        talk("wotw_hudson_lands_end", at = HUDSON_LANDS_END)
        expectState(WritingsOnTheWall.HOSIDIUS)
        relog()
        talk("wotw_betty_lands_end", at = BETTY_LANDS_END)
        expectState(WritingsOnTheWall.HOSIDIUS)
    }

    private fun PlaythroughBuilder.hosidius() {
        // Betty outside Bernard's house.
        talk("wotw_betty_hosidius", at = BETTY_HOSIDIUS)
        expectState(WritingsOnTheWall.AT_HOUSE)
        relog()
        // In through the west window, then the front door for her.
        locOp(
            "wotw_hosidius_window",
            "Climb-through",
            near = WINDOW,
            radius = 1,
            from = WINDOW,
            expectDialogue = true,
        )
        expectVarbit("wotw_found_window", 1)
        locOp(
            "wotw_hosidius_front_door",
            "Open",
            near = FRONT_DOOR,
            radius = 1,
            from = FRONT_DOOR_INSIDE,
            expectDialogue = true,
        )
        expectState(WritingsOnTheWall.INSIDE)
        relog()
        // The basement: Betty, the body, the shelves.
        locOp("hosidius_basement_ladder_entry", "Climb-down", near = LADDER_DOWN, radius = 1)
        expectNear(BASEMENT, radius = 1)
        talk(
            "wotw_betty_hosidius_inside",
            at = BETTY_BASEMENT,
            options = listOf("Was your uncle a big drinker?", "I'll get back to it."),
        )
        expectState(WritingsOnTheWall.BASEMENT_TALK)
        relog()
        locOp(
            "wotw_table_hosidius_body",
            "Inspect",
            near = BERNARD,
            radius = 1,
            options =
                listOf("Inspect the head.", "Inspect the arms.", "Inspect the torso.", "Inspect the legs.", "Nothing."),
            expectDialogue = true,
        )
        locOp("wotw_drink_shelves_hosidius", "Search", near = HOS_SHELVES, radius = 1)
        expectVarbit("wotw_hosidius_drink_shelves", 1)
        // Upstairs: the bookcase's certificate (read).
        locOp("hosidius_basement_ladder_exit", "Climb-up", near = LADDER_UP, radius = 1)
        expectNear(BASEMENT_TOP, radius = 1)
        locOp("wotw_bookcase_hosidius", "Search", near = BOOKCASE, radius = 1, expectDialogue = true)
        heldOp("wotw_certificate_hosidius", "Read", expectDialogue = true)
        expectVarbit("wotw_hosidius_certificate", 1)
        // The compost bin north of the house: the head, and the letter in it.
        locOp("wotw_compost_bin_hosidius", "Search", near = COMPOST, radius = 1, expectDialogue = true)
        heldOp("wotw_head_hosidius", "Inspect", expectDialogue = true)
        expectCarrying("wotw_letter_hosidius")
        expectVarbit("wotw_hosidius_head", 1)
        // Joyce in the potato field, the monk south of the house.
        talk("wotw_farmer", at = JOYCE, options = listOf(ODD, "That's all for now."))
        talk("wotw_monk", at = MONK, options = listOf(ODD, "That's all for now."))
        expectState(WritingsOnTheWall.BASEMENT_TALK)
        // Back to Betty: the findings shared; "something else first" (QH 20), then the trip.
        locOp("hosidius_basement_ladder_entry", "Climb-down", near = LADDER_DOWN, radius = 1)
        talk("wotw_betty_hosidius_inside", at = BETTY_BASEMENT, options = listOf("I need to do something else first."))
        expectState(WritingsOnTheWall.READY)
        relog()
        talk("wotw_betty_hosidius_inside", at = BETTY_BASEMENT, options = listOf("Let's get going."))
        expectHeard("You depart for Port Piscarilius with Betty.")
        expectState(WritingsOnTheWall.JAILED)
        expectNear(CELL, radius = 1)
        relog()
    }

    private fun PlaythroughBuilder.piscarilius() {
        // Betty in the cell.
        talk("wotw_betty_piscarilius_jail", at = BETTY_JAIL)
        expectState(WritingsOnTheWall.ESCAPE_PLAN)
        relog()
        // The loose plank in the north wall, and over it.
        locOp(
            "wotw_piscarilius_cell_wall_blocked",
            "Remove-plank",
            near = CELL_WALL,
            radius = 1,
            from = CELL,
            options = listOf("Climb through the gap."),
            expectDialogue = true,
            resumeOp = "Climb-over",
        )
        expectState(WritingsOnTheWall.ESCAPED)
        expectNear(OUTSIDE_CELL, radius = 0)
        relog()
        // Jensen's house (north-west): the ladder, her body, the drawers.
        locOp("wotw_piscarilius_ladder_bottom", "Climb", near = JENSEN_LADDER, radius = 1)
        expectLevel(1)
        locOp(
            "wotw_armour_stand_piscarilius_body",
            "Inspect",
            near = JENSEN,
            radius = 1,
            options = listOf("Inspect the head.", "Inspect the torso.", "Inspect the legs.", "Nothing."),
            expectDialogue = true,
        )
        expectState(WritingsOnTheWall.PISC_BODY)
        relog()
        locOp(
            "wotw_drawers_piscarilius_bloody",
            "Inspect",
            near = DRAWERS,
            radius = 1,
            options = listOf("Inspect the blood."),
            expectDialogue = true,
        )
        expectVarbit("wotw_piscarilius_blood", 1)
        locOp(
            "wotw_drawers_piscarilius_bloody",
            "Inspect",
            near = DRAWERS,
            radius = 1,
            options = listOf("Search the drawers.", "Nothing."),
            expectDialogue = true,
        )
        expectVarbit("wotw_piscarilius_dagger", 1)
        // The next ladder: the bed and the wardrobe.
        locOp("piscarilius_ladder_bottom", "Climb", near = UPPER_LADDER, radius = 1)
        expectLevel(2)
        locOp("wotw_bed_piscarilius", "Search", near = PISC_BED, radius = 1, expectDialogue = true)
        expectState(WritingsOnTheWall.PISC_BODY)
        locOp("wotw_wardrobe_piscarilius", "Search", near = WARDROBE, radius = 1, expectDialogue = true)
        expectState(WritingsOnTheWall.CELL_BLOOD)
        relog()
        // Back down and over the wall into the cell; the blood on its wall.
        locOp("piscarilius_ladder_top_01", "Climb", near = UPPER_LADDER_TOP, radius = 1)
        expectLevel(1)
        locOp("piscarilius_ladder_top_02", "Climb", near = JENSEN_LADDER_TOP, radius = 1)
        expectLevel(0)
        locOp(
            "wotw_piscarilius_cell_wall_unblocked",
            "Climb-over",
            near = CELL_WALL,
            radius = 1,
            from = OUTSIDE_CELL,
            expectDialogue = true,
        )
        expectNear(CELL, radius = 0)
        locOp("wotw_blood_piscarilius_inspect", "Inspect", near = CELL_BLOOD, radius = 1)
        expectState(WritingsOnTheWall.TO_SHAYZIEN)
        relog()
    }

    private fun PlaythroughBuilder.shayzien() {
        // The war tent: Hudson's scene on arrival.
        standAt(WAR_TENT, expectDialogue = true)
        expectHeard("Come on then, let's get over there.")
        expectState(WritingsOnTheWall.SHAYZIEN)
        relog()
        // Edwards' house: the shelves, every part of the body, the blood.
        locOp("wotw_drink_shelves_shayzien", "Search", near = SHAY_SHELVES, radius = 1, expectDialogue = true)
        locOp(
            "wotw_bed_shayzien_body",
            "Inspect",
            near = EDWARDS,
            radius = 1,
            options =
                listOf("Inspect the head.", "Inspect the arms.", "Inspect the torso.", "Inspect the legs.", "Nothing."),
            expectDialogue = true,
        )
        expectState(WritingsOnTheWall.SHAY_BODY)
        relog()
        locOp("wotw_blood_shayzien_inspect", "Inspect", near = SHAY_BLOOD, radius = 1)
        expectVarbit("wotw_shayzien_wall", 1)
        // Kyle to the south, then Hudson.
        talk(
            "wotw_forester",
            at = KYLE,
            options = listOf("Did you see or hear anything around the time of the murder?", "That's all for now."),
        )
        talk(
            "wotw_hudson_shayzien",
            at = HUDSON_SHAYZIEN,
            options = listOf("What can you tell me about the victim?", "Best I get to it then."),
        )
        expectState(WritingsOnTheWall.LAIR)
        relog()
        // The plant on the island west of Watson's house: down the trapdoor.
        locOp(
            "wotw_hideout_trapdoor_bush",
            "Inspect",
            near = PLANT,
            radius = 1,
            options = listOf("Go down it."),
            expectDialogue = true,
        )
        expectState(WritingsOnTheWall.IN_LAIR)
        expectNear(LAIR_ARRIVE, radius = 0)
        relog()
        // The blood on the lair's wall: the scene (closed on its first page: QH 44), then again.
        locOp(
            "wotw_blood_hideout_inspect",
            "Inspect",
            near = LAIR_BLOOD,
            radius = 1,
            expectDialogue = true,
            closeAt = CloseAt.AfterPages(0),
        )
        expectState(WritingsOnTheWall.REVEALED)
        relog()
        locOp("wotw_blood_hideout_inspect", "Inspect", near = LAIR_BLOOD, radius = 1, expectDialogue = true)
        expectComplete()
        expectCarrying("amulet_of_sight")
        relog()
        expectComplete()
        // After the quest Hudson, in Shayzien Administration, sells another amulet of sight for 1,500
        // coins (Wiki "Amulet of sight", Transcript:Sergeant Hudson; rsmod-backlog#797).
        give("coins", AMULET_PRICE)
        talk("wotw_hudson_postquest", at = HUDSON_POST_QUEST, options = listOf("Could I have another amulet?", "Yes"))
        expectCarrying("amulet_of_sight", 2)
        expectNotCarrying("coins")
    }

    private companion object {
        const val AGILITY = 22
        const val THIEVING = 20
        const val AMULET_PRICE = 1500
        const val ODD = "Have you seen anything odd around here lately?"

        /** World / quest spawns (multinpc bases). */
        val BETTY_LANDS_END = coords("0_23_53_46_45")
        val HUDSON_LANDS_END = coords("0_23_53_44_44")
        /** Wiki Post Quest map point 1521,3567 (Shayzien Administration). */
        val HUDSON_POST_QUEST = coords("0_23_55_49_47")
        val LAN = coords("0_23_53_27_31")
        val HUGOR = coords("0_23_53_39_28")
        val BETTY_HOSIDIUS = coords("0_27_54_57_62")
        val BETTY_BASEMENT = coords("0_27_155_21_14")
        val JOYCE = coords("0_27_55_46_6")
        val MONK = coords("0_27_54_53_58")
        val BETTY_JAIL = coords("0_27_59_58_4")
        val KYLE = coords("0_22_56_44_45")
        val HUDSON_SHAYZIEN = coords("0_22_56_46_56")

        /** Real map locs (maplocs). */
        val JACK = CoordGrid(1514, 3438, 0)
        val LE_SHELVES = CoordGrid(1517, 3437, 0)
        val LE_BLOOD = CoordGrid(1517, 3439, 0)
        val LAN_BED = CoordGrid(1496, 3419, 0)
        /** The west window: a wall on the east edge of this tile (outside the house). */
        val WINDOW = CoordGrid(1783, 3525, 0)
        /** The front door: a wall on the north edge of its tile; the house starts at z 3521. */
        val FRONT_DOOR = CoordGrid(1785, 3520, 0)
        val FRONT_DOOR_INSIDE = CoordGrid(1785, 3521, 0)
        val LADDER_DOWN = CoordGrid(1789, 3521, 0)
        val LADDER_UP = CoordGrid(1750, 9933, 0)
        val BERNARD = CoordGrid(1747, 9935, 0)
        val HOS_SHELVES = CoordGrid(1747, 9938, 0)
        val BOOKCASE = CoordGrid(1784, 3523, 0)
        val COMPOST = CoordGrid(1786, 3531, 0)
        /** The cell's north wall (on the north edge of this, the cell's top tile). */
        val CELL_WALL = CoordGrid(1787, 3782, 0)
        val CELL_BLOOD = CoordGrid(1788, 3780, 0)
        val JENSEN_LADDER = CoordGrid(1754, 3782, 0)
        val JENSEN = CoordGrid(1754, 3779, 1)
        val DRAWERS = CoordGrid(1756, 3782, 1)
        val UPPER_LADDER = CoordGrid(1757, 3780, 1)
        val PISC_BED = CoordGrid(1754, 3775, 2)
        val WARDROBE = CoordGrid(1757, 3778, 2)
        val UPPER_LADDER_TOP = CoordGrid(1757, 3780, 2)
        val JENSEN_LADDER_TOP = CoordGrid(1754, 3782, 1)
        val SHAY_SHELVES = CoordGrid(1450, 3644, 0)
        val EDWARDS = CoordGrid(1452, 3642, 0)
        val SHAY_BLOOD = CoordGrid(1452, 3644, 0)
        val PLANT = CoordGrid(1615, 3582, 0)
        val LAIR_BLOOD = CoordGrid(1625, 9942, 0)

        /** WritingsOnTheWall's tiles: the war tent zone (Quest Helper), arrivals. */
        val WAR_TENT = CoordGrid(1485, 3635, 0)
        val BASEMENT = CoordGrid(1749, 9933, 0)
        val BASEMENT_TOP = CoordGrid(1788, 3521, 0)
        val CELL = CoordGrid(1787, 3781, 0)
        val OUTSIDE_CELL = CoordGrid(1787, 3783, 0)
        val LAIR_ARRIVE = CoordGrid(1623, 9933, 0)
    }
}
