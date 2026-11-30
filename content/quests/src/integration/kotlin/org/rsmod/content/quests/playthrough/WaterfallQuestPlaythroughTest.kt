package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.waterfall.WaterfallQuest
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.map.CoordGrid

/**
 * Waterfall Quest, one step per OSRS Wiki Quick guide step: Almera, the raft to Hudon's island, the
 * barrel down the falls, Hadley's book, Golrie's pebble, Glarial's tomb, the waterfall dungeon, the
 * six pillars, her statue and the chalice. Loc coords are the Wiki map's (the runner takes the
 * closest loc of that name in the real map).
 *
 * Glarial's tomb turns away runes, arrows and wearables other than her amulet, so the rope and
 * runes are only given after it.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WaterfallQuestPlaythroughTest {
    @Test
    fun GameTestState.`waterfall quest playthrough`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                toBookRead()
                // Quick guide 6: Golrie's key from the crate, then his pebble.
                locOp("golrie_crate_waterfall_quest", "Search", near = GOLRIE_CRATE, radius = 3)
                expectCarrying("golrie_key_waterfall_quest")
                talk("golrie_waterfall_quest", at = GOLRIE)
                expectCarrying("glarials_pebble_waterfall_quest")
                expectNotCarrying("golrie_key_waterfall_quest")
                tombAndDungeon()
            }
        )

    /** Interruption: walking off from Golrie keeps his key; talking again trades it once. */
    @Test
    fun GameTestState.`waterfall quest close golrie then talk again`() =
        runPlaythrough(
            playthrough(WATERFALL_QUEST, WaterfallQuest::class) {
                toBookRead()
                locOp("golrie_crate_waterfall_quest", "Search", near = GOLRIE_CRATE, radius = 3)
                talkAndClose("golrie_waterfall_quest", closeAfter = 1, at = GOLRIE)
                expectCarrying("golrie_key_waterfall_quest")
                talk("golrie_waterfall_quest")
                expectCarrying("glarials_pebble_waterfall_quest")
                expectNotCarrying("golrie_key_waterfall_quest")
            }
        )

    /** Quick guide 1-5: Almera, the raft, Hudon, the barrel, Hadley and the book. */
    private fun PlaythroughBuilder.toBookRead() {
        // Quick guide 1: Almera, by Baxtorian Falls.
        talk("almera_waterfall_quest", at = ALMERA, options = listOf("Yes."))
        expectState(WaterfallQuest.real(WaterfallQuest.STARTED))
        // Quick guide 2: the log raft down to Hudon's island.
        locOp("lograft_waterfall_quest", "Board", near = ALMERA, radius = 16)
        expectState(WaterfallQuest.real(WaterfallQuest.HUDON))
        talk("hudon_waterfall_quest", at = HUDON)
        // Quick guide 3: the barrel over the falls; Gerald finds you ashore.
        locOp("barrel_waterfall_quest", "Get in", near = BARREL, radius = 3)
        expectState(WaterfallQuest.real(WaterfallQuest.GERALD))
        // Quick guide 4: Hadley's house, the book on Baxtorian.
        talk("hadley_waterfall_quest", at = HADLEY, options = listOf("Thanks, goodbye."))
        // Hadley's bookcase is upstairs (real map 2520,3426 L1).
        locOp("bookcase_waterfall_quest", "Search", near = CoordGrid(2520, 3426, 1), radius = 3)
        expectCarrying("baxtorian_book_waterfall_quest")
        heldOp("baxtorian_book_waterfall_quest", "Read")
        expectState(WaterfallQuest.real(WaterfallQuest.BOOK_READ))
    }

    /** Quick guide 7-12: the tomb, the dungeon, the pillars, the statue and the chalice. */
    private fun PlaythroughBuilder.tombAndDungeon() {
        // Quick guide 7: the pebble on Glarial's tombstone; her amulet and urn inside.
        useOnLoc("glarials_pebble_waterfall_quest", "glarials_tombstone_waterfall_quest", TOMBSTONE)
        expectState(WaterfallQuest.real(WaterfallQuest.TOMB))
        locOp("glarials_chest_closed_waterfall_quest", "Open", near = CHEST, radius = 3)
        locOp("glarials_chest_open_waterfall_quest", "Search", near = CHEST, radius = 3)
        expectCarrying("glarials_amulet_waterfall_quest")
        // Glarial's tomb (real map 2542,9811), south-west of the ladder.
        locOp("glarials_tomb_waterfall_quest", "Search", near = CoordGrid(2542, 9811, 0), radius = 3)
        expectCarrying("glarials_urn_full_waterfall_quest")
        // Quick guide 8: a rope across to the rock, then the dead tree down to the ledge.
        give("rope")
        useOnLoc("rope", "crossing_rock_waterfall_quest", near = ROCK)
        useOnLoc("rope", "overhanging_tree1_waterfall_quest", near = ROCK, radius = 10)
        expectCarrying("rope")
        // Quick guide 9: wearing Glarial's amulet, the ledge door opens.
        wear("glarials_amulet_waterfall_quest")
        locOp("waterfall_ledge_door", "Open", near = LEDGE)
        expectState(WaterfallQuest.real(WaterfallQuest.DUNGEON_IN))
        // Quick guide 10: the key from the dungeon's crate opens Baxtorian's door.
        locOp("baxtorian_crate_waterfall_quest", "Search", near = CRATE, radius = 3)
        expectCarrying("baxtorian_key_waterfall_quest")
        locOp("baxtorian_door_2_waterfall_quest", "Open", near = STATUE, radius = 24)
        // Quick guide 11: an air, water and earth rune on each of the six pillars.
        for (rune in RUNES) {
            give(rune, 2 * PILLARS)
            useOnEachLoc(
                rune,
                "stonepillar_small_waterfall_quest",
                near = STATUE,
                radius = 12,
                expected = PILLARS,
            )
            expectCarrying(rune, PILLARS)
        }
        // Quick guide 12: the amulet on the statue, then the urn in the chalice.
        unequip("glarials_amulet_waterfall_quest")
        useOnLoc("glarials_amulet_waterfall_quest", "statue_queen_waterfall_quest", STATUE)
        expectNotCarrying("glarials_amulet_waterfall_quest")
        useOnLoc(
            "glarials_urn_full_waterfall_quest",
            "baxtorian_chalice_waterfall_quest",
            // Upstairs, after the statue (real map 2565,9911 L1).
            near = CoordGrid(2565, 9911, 1),
            radius = 3,
        )
        expectComplete()
        expectNotCarrying("glarials_urn_full_waterfall_quest")
        expectCarrying("diamond", 2)
        expectCarrying("gold_bar", 2)
        expectCarrying("mithril_seed", 40)
    }

    private companion object {
        val ALMERA = coords("0_39_54_26_42")
        val HUDON = coords("0_39_54_14_28")
        val HADLEY = coords("0_39_53_23_37")
        val GOLRIE = coords("0_39_149_19_45")
        /** Where the raft lands on Hudon's island. */
        val ISLAND = CoordGrid(2512, 3481, 0)
        /** Hudon's barrel on the river bank (real map). */
        val BARREL = CoordGrid(2512, 3463, 0)
        /** The crate with the key, in the dungeon east of Golrie (real map, the only one). */
        val GOLRIE_CRATE = CoordGrid(2548, 9565, 0)
        val ROCK = CoordGrid(2512, 3467, 0)
        val LEDGE = CoordGrid(2511, 3463, 0)
        val TOMBSTONE = CoordGrid(2558, 3445, 0)
        /** The foot of the tomb's ladder. */
        val TOMB = CoordGrid(2556, 9843, 0)
        /** Glarial's west chest (Wiki map of Glarial's Tomb): 26 tiles west of the ladder. */
        val CHEST = CoordGrid(2530, 9844, 0)
        /** The crate holding Baxtorian's key (real map; the runner's nearest-loc hint). */
        val CRATE = CoordGrid(2589, 9888, 0)
        val DUNGEON = CoordGrid(2575, 9860, 0)
        /** The Statue of Glarial, in the chalice room (OSRS Wiki map). */
        val STATUE = CoordGrid(2565, 9916, 0)
        const val PILLARS = 6
        val RUNES = listOf("airrune", "waterrune", "earthrune")
    }
}
