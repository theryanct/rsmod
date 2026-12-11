package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid.Companion.SPIRITS_OF_THE_ELID
import org.rsmod.map.CoordGrid

/**
 * Spirits of the Elid, one step per OSRS Wiki Quick guide step, from state 0 to complete through
 * the real ops: Awusah, Ghaslor's ballad, the temple cupboard's torn robes (mended, worn), the
 * ancestral key, the rope on the root, the robe doors, the three golems and their water channels
 * (Thieving, Mining, Ranged), the spirits, Awusah again, the mayor's shoes, the crevice, the genie
 * and the statuette on the plinth. Every Quest Helper value the quest writes is asserted in order
 * (10, 20, 25, 27, 30, 35, 40, 50, 55, 60), with a relog after each stage.
 *
 * The ancestral key is Telekinetic Grabbed off the temple table, as in OSRS. The golem fights are
 * combat (not under test): each golem's kill event is published at its world spawn (`npcKilled`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SpiritsOfTheElidPlaythroughTest {
    @Test
    fun GameTestState.`spirits of the elid playthrough`() =
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                setLevel("magic", 33)
                setLevel("ranged", 37)
                setLevel("mining", 37)
                setLevel("thieving", 37)

                // Getting started 1: Awusah the Mayor (Quick guide 1, 2, 1).
                talk(
                    "elid_mayor",
                    at = MAYOR,
                    options = listOf("I am an adventurer in search of quests.", "Any idea how you got this curse?", "Yes."),
                )
                expectState(SpiritsOfTheElid.STARTED)
                relog()
                // Asking around the town (Wiki transcript): Garai hasn't noticed any curse.
                talk("elid_villager3", at = coords("0_53_45_42_21"))
                expectHeard("Absolutely none.")
                // 2: Ghaslor the Elder: the ballad.
                talk(
                    "elid_ghaslor",
                    at = GHASLOR,
                    options = listOf("I am trying to find out the cause of this town's curse.", "River spirits, what are they?"),
                )
                expectState(SpiritsOfTheElid.BALLAD)
                expectCarrying("elid_ballad")
                relog()
                // 3-4: the temple's north-west cupboard: the torn robes.
                locOp("elid_cupboard_closed_withrobes", "Open", near = CUPBOARD, radius = 2, expectDialogue = true)
                expectCarrying("elid_robetop_torn")
                expectCarrying("elid_robebottoms_torn")
                // 5: needle and thread mend both; wear them.
                give("needle")
                give("thread", 2)
                useOnHeld("needle", "elid_robetop_torn")
                useOnHeld("needle", "elid_robebottoms_torn")
                expectCarrying("elid_robetop")
                expectCarrying("elid_robebottoms")
                wear("elid_robetop")
                wear("elid_robebottoms")
                // 6: Telegrab the ancestral key off the table in the enclosed area (Quick
                // guide), from outside the railing (x=3430) west of it; Take is refused.
                setLevel("magic", 33)
                give("airrune")
                give("lawrune")
                castOnObjFrom(
                    "magic_spellbook:telegrab",
                    "elid_key",
                    near = KEY,
                    from = KEY.translate(-3, 0),
                )
                expectCarrying("elid_key")
                expectState(SpiritsOfTheElid.BALLAD)
                relog()

                // The Golems 1-2: the rope on the root over the waterfall cave.
                give("rope")
                // From the bank tile beside the root's east end (the 3-wide root spans 3369-3371;
                // strict run 48714288457 stopped short at 3372,3130 and was refused).
                useOnLoc(
                    "rope",
                    "desert_water_cave_root",
                    near = ROOT,
                    radius = 2,
                    from = ROOT.translate(3, 0),
                )
                expectState(SpiritsOfTheElid.IN_CAVE)
                expectNear(CAVE_INSIDE, radius = 1)
                relog()
                // 3: the ancestral key on the robe doors (robes worn), from the south side.
                useOnLoc(
                    "elid_key",
                    "elid_underground_robe_door",
                    near = ROBE_DOOR,
                    radius = 1,
                    from = ROBE_DOOR,
                    expectDialogue = true,
                )
                expectState(SpiritsOfTheElid.ROBE_DOOR)
                expectNear(CoordGrid(ROBE_DOOR.x, ROBE_DOOR.z + 1, 0), radius = 0)
                relog()
                // 4-5: the white golem (south), its door, the spike trap (Thieving).
                npcKilled("elid_golem_white", at = WHITE_GOLEM)
                expectVarbit("elid_whitegolem", 1)
                locOp("elid_whitegolem_door", "Open", near = WHITE_DOOR, radius = 1, from = CoordGrid(WHITE_DOOR.x, WHITE_DOOR.z + 1, 0))
                locOp("elid_water_channel_spiketrap", "Clear", near = SPIKES, radius = 2, expectDialogue = true)
                expectVarbit("elid_thievingchannel", 1)
                // 6-7: the grey golem (east), its door, the rocks (a pickaxe).
                npcKilled("elid_golem_grey", at = GREY_GOLEM)
                expectVarbit("elid_greygolem", 1)
                locOp("elid_greygolem_door", "Open", near = GREY_DOOR, radius = 1, from = CoordGrid(GREY_DOOR.x - 1, GREY_DOOR.z, 0))
                give("bronze_pickaxe")
                locOp("elid_water_channel_blocked_rocks", "Clear", near = ROCKS, radius = 2, expectDialogue = true)
                expectVarbit("elid_miningchannel", 1)
                // 8-9: the black golem (north-east), its door, the target (Ranged).
                npcKilled("elid_golem_black", at = BLACK_GOLEM)
                expectVarbit("elid_blackgolem", 1)
                locOp("elid_blackgolem_door", "Open", near = BLACK_DOOR, radius = 1, from = CoordGrid(BLACK_DOOR.x - 1, BLACK_DOOR.z, 0))
                npcOp("elid_ranging_target", "Shoot", at = TARGET)
                expectVarbit("elid_rangingchannel", 1)
                expectState(SpiritsOfTheElid.ROBE_DOOR)
                relog()
                // 10: through the north (lake) doors.
                locOp("elid_underground_lake_door", "Open", near = LAKE_DOOR, radius = 1, from = LAKE_DOOR)
                expectState(SpiritsOfTheElid.LAKE)
                relog()
                // 10: the spirits (Quick guide 4, 1). "Is there anything..." is `below` (the menu
                // re-shows): the Nardarine story ends the chat.
                talk(
                    "elid_waterspirit",
                    at = SPIRITS,
                    options =
                        listOf(
                            "I come as an emissary from the people of Nardah.",
                            "Is there anything they can do to get their fountain working again?",
                            "Don't many other towns not follow Elidinis though?",
                            "Yes I would like to hear this story.",
                        ),
                )
                expectState(SpiritsOfTheElid.SPIRITS)
                relog()

                // The Genie 1: Awusah again.
                talk("elid_mayor", at = MAYOR)
                expectState(SpiritsOfTheElid.CREVICE)
                relog()
                // 2: the shoes by his door; the sole is cut outside the house (below, at the crevice).
                pickUp("elid_shoes", near = SHOES, radius = 1)
                expectCarrying("elid_shoes")
                // 3-4: the crevice west of the general store (a rope), the door to the north.
                useOnLoc("rope", "elid_crevice_clickzone", near = CREVICE, radius = 3)
                expectNear(CREVICE_INSIDE, radius = 1)
                give("knife")
                useOnHeld("knife", "elid_shoes", expectDialogue = true)
                expectCarrying("elid_sole")
                expectNotCarrying("elid_shoes")
                relog()
                locOp("elid_genie_door", "Open", near = GENIE_DOOR, radius = 1)
                // 5: the genie's deal (Quick guide 1, 1, 3).
                talk(
                    "elid_genie",
                    at = GENIE,
                    options =
                        listOf(
                            "I'm after a statue that was thrown down here.",
                            "Maybe I can make a deal for it?",
                            "Ok I agree to the deal.",
                        ),
                )
                expectState(SpiritsOfTheElid.DEAL)
                relog()
                // 6: the genie again: the sole for the statuette.
                talk("elid_genie")
                expectState(SpiritsOfTheElid.STATUETTE)
                expectCarrying("elid_statuette")
                expectNotCarrying("elid_sole")
                relog()
                // 7: up the rope, the statuette on the plinth in the shrine.
                locOp("elid_climbing_rope", "Climb", near = CLIMBING_ROPE, radius = 2)
                useOnLoc("elid_statuette", "elid_statuette_base", near = PLINTH, radius = 2)
                expectComplete()
                expectNotCarrying("elid_statuette")
                relog()
                expectComplete()
            }
        )

    /**
     * Requirements: each water channel needs 37 of its skill (Thieving, Mining, Ranged): blocked at
     * 36, cleared at 37.
     */
    @Test
    fun GameTestState.`spirits of the elid channels need 37 thieving mining and ranged`() =
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                setLevel("thieving", 36)
                locOp("elid_water_channel_spiketrap", "Clear", near = SPIKES, radius = 2)
                expectVarbit("elid_thievingchannel", 0)
                setLevel("thieving", 37)
                locOp("elid_water_channel_spiketrap", "Clear", near = SPIKES, radius = 2, expectDialogue = true)
                expectVarbit("elid_thievingchannel", 1)

                give("bronze_pickaxe")
                setLevel("mining", 36)
                locOp("elid_water_channel_blocked_rocks", "Clear", near = ROCKS, radius = 2)
                expectVarbit("elid_miningchannel", 0)
                setLevel("mining", 37)
                locOp("elid_water_channel_blocked_rocks", "Clear", near = ROCKS, radius = 2, expectDialogue = true)
                expectVarbit("elid_miningchannel", 1)

                setLevel("ranged", 36)
                npcOp("elid_ranging_target", "Shoot", at = TARGET, expectDialogue = false)
                expectVarbit("elid_rangingchannel", 0)
                setLevel("ranged", 37)
                npcOp("elid_ranging_target", "Shoot", at = TARGET)
                expectVarbit("elid_rangingchannel", 1)
            }
        )

    private companion object {
        val MAYOR = coords("0_53_45_52_36")
        val GHASLOR = coords("0_53_45_51_53")
        val SPIRITS = coords("0_52_149_39_50")
        val GENIE = coords("0_52_145_43_38")
        val WHITE_GOLEM = coords("0_52_149_37_9")
        val GREY_GOLEM = coords("0_52_149_43_11")
        val BLACK_GOLEM = coords("0_52_149_41_20")
        /** The elid_ranging_target_multinpc world spawn (child 0: the target). */
        val TARGET = coords("0_52_149_50_22")

        /** World obj spawns: the key on the temple table, the mayor's shoes. */
        val KEY = coords("0_53_45_40_48")
        val SHOES = coords("0_53_45_47_33")

        /** Real map locs. */
        val CUPBOARD = CoordGrid(3420, 2930, 0)
        val ROOT = CoordGrid(3369, 3132, 0)
        /** The robe door's own tile: its wall is on the north edge (the entrance side is here). */
        val ROBE_DOOR = CoordGrid(3353, 9544, 0)
        /** North-edge wall: the corridor is north of it, the Thieving room south. */
        val WHITE_DOOR = CoordGrid(3365, 9542, 0)
        /** West-edge walls: the corridor is west, the rooms east. */
        val GREY_DOOR = CoordGrid(3374, 9547, 0)
        val BLACK_DOOR = CoordGrid(3372, 9556, 0)
        val SPIKES = CoordGrid(3365, 9538, 0)
        val ROCKS = CoordGrid(3378, 9547, 0)
        val LAKE_DOOR = CoordGrid(3354, 9558, 0)
        val CREVICE = CoordGrid(3373, 2905, 0)
        val GENIE_DOOR = CoordGrid(3371, 9312, 0)
        val CLIMBING_ROPE = CoordGrid(3373, 9305, 0)
        val PLINTH = CoordGrid(3426, 2930, 0)

        /** SpiritsOfTheElid's arrival tiles. */
        val CAVE_INSIDE = CoordGrid(3348, 9535, 0)
        val CREVICE_INSIDE = CoordGrid(3373, 9307, 0)
    }
}
