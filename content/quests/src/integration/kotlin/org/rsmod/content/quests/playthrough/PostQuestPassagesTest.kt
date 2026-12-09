package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.naturespirit.NatureSpirit
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.undergroundpass.UndergroundPass
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.map.CoordGrid

/**
 * Passages a quest unlocks, used after it is complete through their real ops (Ryan, live: Priest
 * in Peril's holy barrier did nothing once the quest was done). Each landing is asserted on its
 * tile and checked against the real map's collision (`walkable`), which the test world itself
 * lacks. Priest in Peril's barrier and east trapdoor are in PriestInPerilPlaythroughTest.
 *
 * Each test sets the quest's end state directly: the quests themselves are played in their own
 * playthrough tests; this only checks what the finished quest leaves open.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PostQuestPassagesTest {
    /** Lost City: the Lumbridge Swamp shed with a Dramen staff wielded leads to Zanaris. */
    @Test
    fun GameTestState.`lost city zanaris shed after the quest`() =
        runPlaythrough(
            playthrough(LOST_CITY, LostCity::class) {
                // Post-completion check: the quest is played in LostCityPlaythroughTest.
                forceState(LostCity.COMPLETE)
                give("dramen_staff")
                wear("dramen_staff")
                locOp("zanarisdoor", "Open", near = SHED_DOOR, radius = 2)
                expectNear(ZANARIS, radius = 0, walkable = true)
                expectComplete()
            }
        )

    /** Nature Spirit: the grotto after the quest goes to the altar, and its exit back out. */
    @Test
    fun GameTestState.`nature spirit grotto after the quest`() =
        runPlaythrough(
            playthrough(NATURE_SPIRIT, NatureSpirit::class) {
                // Post-completion check: the quest is played in NatureSpiritPlaythroughTest.
                forceState(NatureSpirit.COMPLETE)
                locOp("grotto_door_druidicspirit", "Enter", near = GROTTO_DOOR, radius = 2)
                expectNear(GROTTO_ALTAR, radius = 0, walkable = true)
                locOp("underground_rootwall_door_green", "Exit", near = GROTTO_EXIT, radius = 2)
                expectNear(OUTSIDE_GROTTO, radius = 0, walkable = true)
            }
        )

    /** The Mort Myre gate (Nature Spirit's swamp): into the swamp past the warning, and back out. */
    @Test
    fun GameTestState.`mort myre gate both ways`() =
        runPlaythrough(
            playthrough(NATURE_SPIRIT, NatureSpirit::class) {
                // Post-completion check: the quest is played in NatureSpiritPlaythroughTest.
                forceState(NatureSpirit.COMPLETE)
                locOp(
                    "mortmyre_metalgateclosed_l",
                    "Open",
                    near = MORT_MYRE_GATE,
                    radius = 1,
                    options = listOf("Enter the swamp."),
                    expectDialogue = true,
                    side = Side.North,
                )
                expectNear(MORT_MYRE_SOUTH, radius = 0, walkable = true)
                locOp("mortmyre_metalgateclosed_l", "Open", near = MORT_MYRE_GATE, radius = 1, side = Side.South)
                expectNear(MORT_MYRE_GATE, radius = 0, walkable = true)
            }
        )

    /** Underground Pass: the cave entrance west of Ardougne still leads into the pass. */
    @Test
    fun GameTestState.`underground pass re-entry after the quest`() =
        runPlaythrough(
            playthrough(UNDERGROUND_PASS, UndergroundPass::class) {
                // Post-completion check: the quest is played in UndergroundPassPlaythroughTest.
                forceState(UndergroundPass.COMPLETE)
                locOp("upass_caveentrance2", "Enter", near = UPASS_ENTRANCE, radius = 1)
                expectNear(UPASS_START, radius = 0, walkable = true)
            }
        )

    /** Waterfall Quest: the ledge door with Glarial's amulet worn leads into the dungeon. */
    @Test
    fun GameTestState.`waterfall dungeon door after the quest`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                // Post-completion check: the quest is played in WaterfallQuestPlaythroughTest.
                forceState(WaterfallQuest.COMPLETE)
                give("glarials_amulet_waterfall_quest")
                wear("glarials_amulet_waterfall_quest")
                locOp("waterfall_ledge_door", "Open", near = WATERFALL_LEDGE, expectDialogue = true)
                expectNear(WATERFALL_DUNGEON, radius = 3, walkable = true)
            }
        )

    /** Wiki (Waterfall Dungeon): "it is not needed after the quest": no amulet, still let in. */
    @Test
    fun GameTestState.`waterfall dungeon door without the amulet after the quest`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                forceState(WaterfallQuest.COMPLETE)
                locOp("waterfall_ledge_door", "Open", near = WATERFALL_LEDGE, expectDialogue = true)
                expectNear(WATERFALL_DUNGEON, radius = 3, walkable = true)
            }
        )

    /** Mid-quest with no amulet (worn or carried): the current washes you out to the riverbank. */
    @Test
    fun GameTestState.`waterfall dungeon door without the amulet mid-quest washes you out`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                forceState(WaterfallQuest.TOMB)
                locOp("waterfall_ledge_door", "Open", near = WATERFALL_LEDGE, expectDialogue = true)
                expectNear(WATERFALL_RIVERBANK, radius = 2)
                expectState(WaterfallQuest.TOMB)
            }
        )

    /** Mid-quest, the amulet only carried (Wiki: worn or carried) lets you in. */
    @Test
    fun GameTestState.`waterfall dungeon door with the amulet carried mid-quest`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                forceState(WaterfallQuest.TOMB)
                give("glarials_amulet_waterfall_quest")
                locOp("waterfall_ledge_door", "Open", near = WATERFALL_LEDGE, expectDialogue = true)
                expectNear(WATERFALL_DUNGEON, radius = 3, walkable = true)
            }
        )

    private companion object {
        val SHED_DOOR = CoordGrid(3202, 3169, 0)
        val ZANARIS = CoordGrid(2452, 4473, 0)
        val GROTTO_DOOR = CoordGrid(3440, 3337, 0)
        val GROTTO_ALTAR = CoordGrid(3442, 9734, 1)
        val GROTTO_EXIT = CoordGrid(3442, 9733, 1)
        val OUTSIDE_GROTTO = CoordGrid(3440, 3336, 0)
        /** The gate's wall is on the south edge of this tile; the swamp is south. */
        val MORT_MYRE_GATE = CoordGrid(3444, 3458, 0)
        val MORT_MYRE_SOUTH = CoordGrid(3444, 3457, 0)
        val UPASS_ENTRANCE = CoordGrid(2433, 3313, 0)
        val UPASS_START = CoordGrid(2495, 9714, 0)
        val WATERFALL_LEDGE = CoordGrid(2511, 3463, 0)
        val WATERFALL_DUNGEON = CoordGrid(2575, 9860, 0)
        val WATERFALL_RIVERBANK = CoordGrid(2527, 3413, 0)
    }
}
