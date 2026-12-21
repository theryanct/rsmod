package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * Haunted Mine, one step per OSRS Wiki Quick guide step (DoD full runner: state 0 to complete).
 * Loc spots are from the rev 243 map (the mine's levels); the runner stands the player by each.
 *
 * Given: the chisel. Treus Dayth's death is published as a kill (combat isn't under test).
 * The points levers start pinned all down, then 1, 3, 4, 6, 8 are pulled (the quest's TARGET 1 0 1 1 0 1 0 1).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HauntedMinePlaythroughTest {
    @Test
    fun GameTestState.`haunted mine playthrough`() =
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                // Requirements: Priest in Peril; 15 Agility, 35 Crafting.
                completeOtherQuest(PRIEST_IN_PERIL)
                setLevel("agility", 15)
                setLevel("crafting", 35)
                // Quick guide 1: the Zealot outside the Abandoned Mine.
                talk(
                    "saradominist_zealot",
                    at = ZEALOT,
                    options =
                        listOf(
                            "I follow the path of Saradomin.",
                            "I come seeking challenges and quests.",
                            "Yes.",
                            "I must be going now.",
                        ),
                )
                expectState(HauntedMine.STARTED)
                expectJournal("Pickpocket him")
                // Quick guide 2: his key, by pickpocket.
                npcOp("saradominist_zealot", "Pickpocket", at = ZEALOT, expectDialogue = false)
                expectCarrying("hauntedmine_lift_key")
                expectJournal("Climb over the cart")
                // Quick guide 3: over the mine cart and down the cart tunnel.
                locOp("hauntedmine_obstacle_cart", "Climb-over", near = OBSTACLE_CART)
                locOp("hauntedmine_secondary_entrance", "Crawl-down", near = SECONDARY_ENTRANCE)
                expectState(HauntedMine.INSIDE)
                // Quick guide, cave levels 1-3: out by the west cart tunnel and in by the southern one, then down a
                // ladder on each level (the mine's ladders are quest code, which strict play's walker can't plan across:
                // StrictWalkHauntedMineTest).
                locOp("hauntedmine_laddertop", "Climb-down", near = TUNNEL_LADDER, radius = 1)
                locOp("hauntedmine_laddertop_1sw", "Climb-down", near = LEVEL2_LADDER, radius = 1)
                locOp("hauntedmine_laddertop_1e", "Climb-down", near = LEVEL3_LADDER, radius = 1)
                expectNear(LEVEL4_ARRIVAL, radius = 1)
                // Quick guide 4-5: a glowing fungus into the cart, the points set, Start.
                locOp("glowing_mushroom", "Pick", near = FUNGUS)
                expectCarrying("glowing_fungus")
                // The first Check scrambles each player's levers (pinned here to all down); an empty
                // cart sent on wrong points just sinks.
                pinRandom(0, 0, 0, 0, 0, 0, 0, 0)
                locOp("hauntedmine_points_info", "Check", near = POINTS_INFO, options = listOf("Press Start."), expectDialogue = true)
                // Levers 1-8 are B, A, C, D, E, I, J, K. A pull flips the points at once, so the
                // closed-chat sweep must see each one set (or it pulls again and flips it back).
                for ((lever, name) in listOf(1 to "b", 3 to "c", 4 to "d", 6 to "i", 8 to "k")) {
                    locOp("hauntedmine_point_lever$lever", "Pull", near = LEVERS, radius = 12)
                    expectVarbit("hauntedmine_lever_$name", 1)
                }
                useOnLoc("glowing_fungus", "hauntedmine_puzzle_cart", near = START_CART)
                locOp("hauntedmine_points_info", "Check", near = POINTS_INFO, options = listOf("Press Start."), expectDialogue = true)
                // Quick guide, finding the cart again: back up the three ladders, out of the cave and down the north cart
                // tunnel, then down the ladder by it, the one by the door, and the one west then north.
                locOp("hauntedmine_ladder_1w", "Climb-up", near = LEVEL4_UP, radius = 1)
                locOp("hauntedmine_ladder_1ne", "Climb-up", near = LEVEL3_UP, radius = 1)
                locOp("hauntedmine_ladder", "Climb-up", near = LEVEL2_UP, radius = 1)
                locOp("hauntedmine_laddertop", "Climb-down", near = NORTH_TUNNEL_LADDER, radius = 1)
                locOp("hauntedmine_laddertop_1sw", "Climb-down", near = DOOR_LADDER, radius = 1)
                locOp("hauntedmine_laddertop_1e", "Climb-down", near = CART_LADDER, radius = 1)
                locOp("hauntedmine_puzzle_cart", "Search", near = END_CART, options = listOf("Take it."), expectDialogue = true)
                expectCarrying("glowing_fungus")
                // Quick guide 6: the zealot's key on the water valve, then down the lift.
                useOnLoc("hauntedmine_lift_key", "hauntedmine_lift_valve", near = LIFT_VALVE, expectDialogue = true)
                locOp("lift_side_l", "Go-down", near = LIFT_VALVE, expectDialogue = true)
                expectState(HauntedMine.LIFT)
                // Quick guide 7: south then east and down the stairs; the crane chamber's innocent-looking key raises
                // Treus Dayth.
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = BOSS_STAIRS, radius = 1)
                locOp("hauntedmine_boss_door", "Open", near = BOSS_DOOR)
                npcOp("hauntedmine_boss_key", "Take", at = BOSS_KEY, expectDialogue = true)
                expectState(HauntedMine.ENCOUNTERED)
                npcKilled("hauntedmine_boss_ghost", at = BOSS_KEY)
                expectState(HauntedMine.KILLED)
                npcOp("hauntedmine_boss_key", "Take", at = BOSS_KEY, expectDialogue = false)
                expectCarrying("hauntedmine_reward_key")
                // Quick guide 8: back up the eastern stairs, west and down the dark stairs (the fungus lights them),
                // through the key's doors to the crystals; a chiselled shard completes the quest.
                give("chisel")
                locOp("hauntedmine_light_stairs_bottom", "Walk-up", near = BOSS_STAIRS_UP, radius = 1)
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = DARK_STAIRS)
                locOp("hauntedmine_rewarddoor_l", "Open", near = REWARD_DOORS)
                locOp("largecrystals", "Cut", near = CRYSTALS, expectDialogue = true)
                expectComplete()
                expectCarrying("crystalshard_necklace_unstrung")
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, HAUNTED_MINE.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) { "journal current line is '$current', expected '$text'" }
        }
    }

    private companion object {
        val ZEALOT = coords("0_53_50_52_58")
        val OBSTACLE_CART = CoordGrid(3445, 3236, 0)
        val SECONDARY_ENTRANCE = CoordGrid(3440, 3232, 0)
        // A fungus spawn by the ladder from level 3 (Wiki: "the ladder by the glowing fungus spawn"); strict play can't
        // reach 2778,4486 from there (item/strict-walk-hauntedmine, focused 50794454350).
        val FUNGUS = CoordGrid(2793, 4494, 0)
        /** Real-map ladders down from cave levels 1-3 (rev 243), and level 4's arrival (StrictWalkHauntedMineTest). */
        val TUNNEL_LADDER = CoordGrid(3422, 9625, 0)
        val LEVEL2_LADDER = CoordGrid(2798, 4567, 0)
        val LEVEL3_LADDER = CoordGrid(2725, 4486, 0)
        val LEVEL4_ARRIVAL = CoordGrid(2790, 4486, 0)
        /** Up again: the ladders by the fungus spawn, north then east, and west (rev 243 map). */
        val LEVEL4_UP = CoordGrid(2789, 4486, 0)
        val LEVEL3_UP = CoordGrid(2734, 4503, 0)
        val LEVEL2_UP = CoordGrid(2782, 4569, 0)
        /** Down to the end cart: by the north cart tunnel, by the door, and west then north. */
        val NORTH_TUNNEL_LADDER = CoordGrid(3413, 9633, 0)
        val DOOR_LADDER = CoordGrid(2797, 4599, 0)
        val CART_LADDER = CoordGrid(2710, 4540, 0)
        val START_CART = CoordGrid(2778, 4506, 0)
        val END_CART = CoordGrid(2774, 4537, 0)
        val LEVERS = CoordGrid(2777, 4525, 0)
        val POINTS_INFO = CoordGrid(2769, 4522, 0)
        val LIFT_VALVE = CoordGrid(2808, 4496, 0)
        val BOSS_DOOR = CoordGrid(2799, 4453, 0)
        /** The boss's stairs down (rev 243 map) and up again. */
        val BOSS_STAIRS = CoordGrid(2746, 4436, 0)
        val BOSS_STAIRS_UP = CoordGrid(2812, 4452, 0)
        val BOSS_KEY = coords("0_43_69_36_39")
        val REWARD_DOORS = CoordGrid(2773, 4450, 0)
        val DARK_STAIRS = CoordGrid(2692, 4436, 0)
        val CRYSTALS = CoordGrid(2789, 4427, 0)
    }
}
