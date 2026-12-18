package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.misthalinmystery.MisthalinMystery
import org.rsmod.content.quests.misthalinmystery.MisthalinMystery.Companion.MISTHALIN_MYSTERY
import org.rsmod.map.CoordGrid

/**
 * Misthalin Mystery, one step per OSRS Wiki Quick guide step: Abigale, the boat, the barrel key,
 * the three riddles (painting, candles and wall, piano, fireplace switches), the mirror showdown
 * and Mandy. The murders are live-map cutscenes (delays and dialogue only). Loc coords are the Wiki
 * map's where it has them, else a manor anchor (every mistmyst_ loc name is unique).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MisthalinMysteryPlaythroughTest {
    @Test
    fun GameTestState.`misthalin mystery playthrough`() =
        runPlaythrough(
            playthrough(MISTHALIN_MYSTERY, MisthalinMystery::class) {
                strictTeleportArea(1600..1663, 4800..4863, "Misthalin Mystery island: instanced, reached by Abigale's boat")
                gettingStarted()
                riddleOne()
                riddleTwo()
                riddleThree()
                showdown()
            }
        )

    private fun PlaythroughBuilder.gettingStarted() {
        // Abigale in Lumbridge Swamp (the world spawns the multinpc base).
        talk("mistmyst_abigale", at = ABIGALE, options = listOf("Yes."))
        expectState(MisthalinMystery.STARTED)
        // The rowboat to the island.
        locOp("mistmyst_boat_lumbridge", "Board", near = LUMBRIDGE_BOAT, radius = 4)
        expectState(MisthalinMystery.ON_ISLAND)
        // The bucket (Sid's murder plays as it's taken).
        locOp("mistmyst_empty_bucket", "Take", near = BARREL, radius = 16)
        expectState(MisthalinMystery.SID_DEAD)
        // Empty the barrel of rainwater, take the manor key.
        useOnLoc("bucket_empty", "mistmyst_barrel_water", near = BARREL, radius = 4)
        expectState(MisthalinMystery.BARREL_EMPTY)
        locOp("mistmyst_barrel_emptied", "Search", near = BARREL, radius = 4)
        expectCarrying("mistmyst_frontdoor_key")
        // The manor doors.
        locOp("mistmyst_front_doorl", "Open", near = MANOR, radius = MANOR_RADIUS)
        expectState(MisthalinMystery.INSIDE)
    }

    private fun PlaythroughBuilder.riddleOne() {
        locOp("mistmyst_table_knife", "Take-knife", near = MANOR, radius = MANOR_RADIUS)
        expectCarrying("knife")
        // The pink-knob door: Tayten's murder.
        locOp("mistmyst_door_redtopaz", "Open", near = MANOR, radius = MANOR_RADIUS)
        expectState(MisthalinMystery.TAYTEN_DEAD)
        locOp("mistmyst_clue_library_vis", "Take", near = MANOR, radius = MANOR_RADIUS)
        heldOp("mistmyst_clue_library", "Read", expectDialogue = true)
        expectState(MisthalinMystery.NOTE_1_READ)
        // The knife on the gloomy valley painting; the ruby key inside.
        useOnLoc("knife", "mistmyst_painting_fixed", near = PAINTING, radius = 3)
        expectState(MisthalinMystery.PAINTING_SLASHED)
        locOp("mistmyst_painting_slashed", "Search", near = PAINTING, radius = 3)
        expectCarrying("mistmyst_ruby_key")
        locOp("mistmyst_door_ruby", "Open", near = MANOR, radius = MANOR_RADIUS)
        // The tinderbox, the four candles, then the fuse.
        locOp("mistmyst_shelves_tinderbox", "Take-tinderbox", near = CANDLES, radius = 10)
        expectCarrying("tinderbox")
        useOnEachLoc("tinderbox", "mistmyst_candle_unlit", near = CANDLES, radius = 6, expected = 4)
        expectState(MisthalinMystery.CANDLES_LIT)
        useOnLoc("tinderbox", "mistmyst_explosive_barrel_vis", near = CANDLES, radius = 10)
        expectState(MisthalinMystery.WALL_BLOWN)
    }

    private fun PlaythroughBuilder.riddleTwo() {
        // Over the damaged wall: Lacey's murder (the answer doesn't matter). The scene needs the
        // player to end east of the wall; the runner picks the starting side.
        locOp(
            "mistmyst_destructable_wall_climbable_broken",
            "Climb",
            near = CANDLES,
            radius = 10,
            options = listOf("Say nothing"),
            side = Side.West,
        )
        expectState(MisthalinMystery.LACEY_DEAD)
        locOp("mistmyst_clue_outside_vis", "Take", near = LACEY, radius = 12)
        heldOp("mistmyst_clue_outside", "Read", expectDialogue = true)
        expectState(MisthalinMystery.NOTE_2_READ)
        // D-E-A-D on the piano, then the emerald key.
        locOp("mistmyst_piano_closed", "Play", near = PIANO, radius = 3, options = DEAD)
        expectState(MisthalinMystery.PIANO_OPEN)
        locOp("mistmyst_piano_open", "Search", near = PIANO, radius = 3)
        expectCarrying("mistmyst_emerald_key")
    }

    private fun PlaythroughBuilder.riddleThree() {
        locOp("mistmyst_door_emerald", "Open", near = MANOR, radius = MANOR_RADIUS)
        expectState(MisthalinMystery.EMERALD_OPEN)
        // The kitchen door: Mandy is attacked.
        locOp("mistmyst_door_diamond", "Open", near = MANOR, radius = MANOR_RADIUS)
        expectState(MisthalinMystery.MANDY_DEAD)
        locOp("mistmyst_clue_kitchen_vis", "Take", near = MANOR, radius = MANOR_RADIUS)
        heldOp("mistmyst_clue_kitchen", "Read", expectDialogue = true)
        expectState(MisthalinMystery.NOTE_3_READ)
        // The knife on the fireplace, the gem switches, then the sapphire key.
        useOnLoc("knife", "mistmyst_fireplace_unlit", near = CANDLES, radius = 16)
        expectState(MisthalinMystery.FIREPLACE_OPEN)
        locOp("mistmyst_fireplace_revealed", "Search", near = CANDLES, radius = 16, options = GEMS)
        expectState(MisthalinMystery.GEMS_SOLVED)
        locOp("mistmyst_fireplace_revealed", "Search", near = CANDLES, radius = 16)
        expectCarrying("mistmyst_sapphire_key")
    }

    private fun PlaythroughBuilder.showdown() {
        // The blue-knob door: the killer.
        locOp("mistmyst_door_sapphire", "Open", near = PAINTING, radius = 12)
        expectState(MisthalinMystery.SHOWDOWN)
        // Three pushes of the mirror (simplified fight), then the killer's knife.
        npcOp("mistmyst_mirror", "Push", at = MIRROR, expectDialogue = false)
        // The push count is saved (backlog#1094): a relog between pushes keeps it, so the third
        // push still ends the fight.
        relogHere(restart = false)
        npcOp("mistmyst_mirror", "Push", at = MIRROR, expectDialogue = false)
        npcOp("mistmyst_mirror", "Push")
        expectState(MisthalinMystery.ABIGALE_ATTACKABLE)
        expectCarrying("mistmyst_cutscene_knife")
        wear("mistmyst_cutscene_knife")
        npcOp("mistmyst_abigale_cutscene_multi", "Fight", at = ABIGALE_KILLER)
        expectState(MisthalinMystery.ABIGALE_STABBED)
        // Leave the manor, then Mandy outside.
        locOp("mistmyst_front_doorl", "Open", near = MANOR, radius = MANOR_RADIUS)
        expectState(MisthalinMystery.MANDY_OUTSIDE)
        talk("mistmyst_mandy_post", at = MANDY)
        expectComplete()
        expectCarrying("uncut_ruby")
        expectCarrying("uncut_emerald")
        expectCarrying("uncut_sapphire")
    }

    private companion object {
        val ABIGALE = coords("0_50_49_37_19")
        val MIRROR = coords("0_25_75_23_30")
        val ABIGALE_KILLER = coords("0_25_75_21_31")
        val MANDY = coords("0_25_75_36_21")
        /* OSRS Wiki map. */
        val LUMBRIDGE_BOAT = CoordGrid(3238, 3139, 0)
        val BARREL = CoordGrid(1615, 4829, 0)
        val PAINTING = CoordGrid(1632, 4833, 0)
        val PIANO = CoordGrid(1647, 4841, 0)
        /** Middle of the four candles (south-east room). */
        val CANDLES = CoordGrid(1644, 4829, 0)
        /** Lacey's scene spot (the quest's). */
        val LACEY = CoordGrid(1631, 4848, 0)
        /** Roughly the manor's entry hall. */
        val MANOR = CoordGrid(1632, 4830, 0)
        const val MANOR_RADIUS = 24
        val DEAD = listOf("D", "More...", "E", "A", "D")
        val GEMS =
            listOf("Sapphire", "Diamond", "Zenyte", "Emerald", "More...", "Onyx", "More...", "Ruby")
    }
}
