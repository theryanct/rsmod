package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.olafsquest.OlafsQuest
import org.rsmod.content.quests.olafsquest.OlafsQuest.Companion.OLAFS_QUEST
import org.rsmod.map.CoordGrid

/**
 * Olaf's Quest, one step per OSRS Wiki Quick guide step: Olaf, the windswept tree, Ingrid and Volf
 * in Rellekka, the damp planks on the embers, Sven's map, the dig into the Brine Rat Cavern, the
 * skeleton's key, the picture wall's levers (right, up, left, down, then the bottom one), the
 * rotten walkway's barrels, the gate's lock, Ulfric and Sven's chest. Loc coords are the real map's
 * (the runner takes the closest loc of that name).
 *
 * The skeleton's key shape is random, so the test hands the player the square key for the lock (the
 * kill itself still runs through the quest's kill handler). Agility 99 makes every walkway tile
 * safe (Wiki: 117.6% at 99); fights aren't simulated (`npcKilled`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OlafsQuestPlaythroughTest {
    @Test
    fun GameTestState.`olafs quest playthrough`() =
        runPlaythrough(
            playthrough(OLAFS_QUEST, OlafsQuest::class, SpadeDig::class) {
                completeOtherQuest(FREMENNIK_TRIALS)
                toMap()
                cavern()
            }
        )

    /**
     * Interruption: closing the chat before each hand-in (the logs, Ingrid's carving, Sven's map)
     * keeps the items and the state; talking again finishes the hand-in.
     */
    @Test
    fun GameTestState.`olafs quest close at each hand-in`() =
        runPlaythrough(
            playthrough(OLAFS_QUEST, OlafsQuest::class) {
                completeOtherQuest(FREMENNIK_TRIALS)
                start()
                chopLogs()
                talkAndClose("olaf_camp", closeAfter = 1, at = OLAF)
                expectState(OlafsQuest.STARTED)
                expectCarrying("olaf_windswept_logs")
                talk("olaf_camp")
                expectState(OlafsQuest.CARVINGS)
                talkAndClose("olaf_ingrid", closeAfter = 2, at = INGRID)
                expectCarrying("olaf_woodcarvinga")
                expectNotCarrying("bread")
                talk("olaf_ingrid")
                expectNotCarrying("olaf_woodcarvinga")
                expectCarrying("bread")
                talk("olaf_volf_multi", at = VOLF)
                expectState(OlafsQuest.PRESENTS)
                talk("olaf_camp")
                expectState(OlafsQuest.PLANKS)
                lightFire()
                talkAndClose("olaf_camp", closeAfter = 1)
                expectState(OlafsQuest.FIRE_LIT)
                expectNotCarrying("olaf_treasuremap")
                talk("olaf_camp", options = listOf("Not a chance."))
                expectState(OlafsQuest.MAP)
                expectCarrying("olaf_treasuremap")
            }
        )

    /**
     * Dialogue branches the playthrough skips: "No." at the start, Olaf asked about the presents
     * before and after Ingrid's, and feeding him before he hands over the map (he takes one piece:
     * the bread, the first food carried).
     */
    @Test
    fun GameTestState.`olafs quest dialogue branches`() =
        runPlaythrough(
            playthrough(OLAFS_QUEST, OlafsQuest::class) {
                completeOtherQuest(FREMENNIK_TRIALS)
                talk("olaf_camp", at = OLAF, options = listOf("No."))
                expectState(0)
                start()
                chopLogs()
                talk("olaf_camp")
                expectState(OlafsQuest.CARVINGS)
                talk("olaf_camp")
                expectState(OlafsQuest.CARVINGS)
                talk("olaf_ingrid", at = INGRID)
                talk("olaf_camp", at = OLAF)
                expectState(OlafsQuest.CARVINGS)
                expectCarrying("olaf_woodcarvingb")
                talk("olaf_volf_multi", at = VOLF)
                talk("olaf_camp", at = OLAF)
                expectState(OlafsQuest.PLANKS)
                lightFire()
                talk(
                    "olaf_camp",
                    options = listOf("Alright, here, have some food. Now give me the map."),
                )
                expectState(OlafsQuest.MAP)
                expectCarrying("olaf_treasuremap")
                expectNotCarrying("bread")
                expectCarrying("shark")
                talk("olaf_camp")
                expectState(OlafsQuest.MAP)
            }
        )

    /**
     * Requirements: Olaf turns you away before The Fremennik Trials; the windswept tree needs 50
     * Woodcutting and the fire 40 Firemaking.
     */
    @Test
    fun GameTestState.`olafs quest requirements`() =
        runPlaythrough(
            playthrough(OLAFS_QUEST, OlafsQuest::class) {
                talk("olaf_camp", at = OLAF)
                expectState(0)
                completeOtherQuest(FREMENNIK_TRIALS)
                start()
                give("bronze_axe")
                setLevel("woodcutting", 49)
                locOp("olaf_windswept_tree", "Chop down", near = TREE)
                expectNotCarrying("olaf_windswept_logs")
                setLevel("woodcutting", 50)
                locOp("olaf_windswept_tree", "Chop down", near = TREE)
                expectCarrying("olaf_windswept_logs")
                talk("olaf_camp", at = OLAF)
                talk("olaf_ingrid", at = INGRID)
                talk("olaf_volf_multi", at = VOLF)
                talk("olaf_camp", at = OLAF)
                expectState(OlafsQuest.PLANKS)
                give("tinderbox")
                setLevel("firemaking", 39)
                useOnLoc("olaf_woodplank", "olaf_embers", near = FIRE, radius = 2)
                expectState(OlafsQuest.PLANKS)
                setLevel("firemaking", 40)
                useOnLoc("olaf_woodplank", "olaf_embers", near = FIRE, radius = 2)
                expectState(OlafsQuest.FIRE_LIT)
            }
        )

    /** Quick guide 1: Olaf, west of fairy ring DKS (needs The Fremennik Trials). */
    private fun PlaythroughBuilder.start() {
        talk("olaf_camp", at = OLAF, options = listOf("Yes."))
        expectState(OlafsQuest.STARTED)
    }

    /** Quick guide 2: the windswept tree up the mountain to the east (any axe, 50 Woodcutting). */
    private fun PlaythroughBuilder.chopLogs() {
        give("bronze_axe")
        setLevel("woodcutting", 50)
        locOp("olaf_windswept_tree", "Chop down", near = TREE)
        expectCarrying("olaf_windswept_logs")
    }

    /** Quick guide 6-7: the damp planks on the embers, lit with a tinderbox (40 Firemaking). */
    private fun PlaythroughBuilder.lightFire() {
        give("tinderbox")
        setLevel("firemaking", 40)
        useOnLoc("olaf_woodplank", "olaf_embers", near = FIRE, radius = 2)
        expectState(OlafsQuest.FIRE_LIT)
        expectNotCarrying("olaf_woodplank")
    }

    /** Quick guide 1-8: from Olaf to Sven's last map. */
    private fun PlaythroughBuilder.toMap() {
        start()
        chopLogs()
        // Quick guide 3: Olaf carves the logs into two presents.
        talk("olaf_camp", at = OLAF)
        expectState(OlafsQuest.CARVINGS)
        expectNotCarrying("olaf_windswept_logs")
        expectCarrying("olaf_woodcarvinga")
        expectCarrying("olaf_woodcarvingb")
        // Quick guide 4: Ingrid by the well in Rellekka (gives bread).
        talk("olaf_ingrid", at = INGRID)
        expectVarbit("olaf_ingrid_quest", 1)
        expectCarrying("bread")
        // Quick guide 5: Volf outside the helmet shop (gives a shark).
        talk("olaf_volf_multi", at = VOLF)
        expectState(OlafsQuest.PRESENTS)
        expectCarrying("shark")
        // Quick guide 6: back to Olaf, freezing by his dead fire: the damp planks.
        talk("olaf_camp", at = OLAF)
        expectState(OlafsQuest.PLANKS)
        expectCarrying("olaf_woodplank")
        lightFire()
        // Quick guide 8: talk to Olaf again; he gets no food and hands over Sven's map.
        talk("olaf_camp", options = listOf("Not a chance."))
        expectState(OlafsQuest.MAP)
        expectCarrying("olaf_treasuremap")
        expectCarrying("bread")
        expectCarrying("shark")
    }

    /** Quick guide 9-19: the Brine Rat Cavern, from the dig to Sven's treasure. */
    private fun PlaythroughBuilder.cavern() {
        // Quick guide 9: dig next to the windswept tree.
        give("spade")
        standAt(DIG)
        heldOp("spade", "Dig")
        expectNear(LANDING)
        // Quick guide 12: a skeleton fremennik's key (its shape is random; see the class doc).
        npcKilled("olaf2_undead_viking_lvl40", at = SKELETON)
        give("olaf2_gate_key_2")
        // Quick guide 13: the picture wall: right, up, left, down, then the bottom lever.
        locOp("olaf2_skull_puzzle_wall", "Search", near = PICTURE_WALL, from = PICTURE_WALL)
        ifButton("olaf2_skull_puzzle:olaf2_lever_right")
        ifButton("olaf2_skull_puzzle:olaf2_lever_top")
        ifButton("olaf2_skull_puzzle:olaf2_lever_left")
        ifButton("olaf2_skull_puzzle:olaf2_lever_bottom")
        ifButton("olaf2_skull_puzzle:olaf2_lever_confirm")
        expectVarbit("olaf2_gate_completed", 1)
        // Quick guide 14: search the wall again to walk through (west).
        locOp("olaf2_skull_puzzle_wall", "Search", near = PICTURE_WALL, from = PICTURE_WALL)
        expectNear(CoordGrid(2706, 10147, 0), radius = 0)
        // Quick guide 15-16: two barrels and six ropes repair the walkway's two gaps.
        give("olaf2_walkway_repair_barrel_inv", 2)
        give("rope", 6)
        setLevel("agility", 99)
        useOnLoc(
            "olaf2_walkway_repair_barrel_inv",
            "olaf2_invis_hotspot_barrel1",
            GAP_1,
            radius = 1,
        )
        expectVarbit("olaf2_walkway_1", 1)
        useOnLoc(
            "olaf2_walkway_repair_barrel_inv",
            "olaf2_invis_hotspot_barrel2",
            GAP_2,
            radius = 1,
        )
        expectVarbit("olaf2_walkway_2", 1)
        expectNotCarrying("rope")
        // Quick guide 17: the gate's lock; the square lock fits the square key.
        locOp("olaf2_rusty_gate_puzzle", "Open", near = GATE, radius = 1, from = GATE)
        ifButton("olaf2_lock_gate:olaf2_square_lock_button")
        expectNotCarrying("olaf2_gate_key_2")
        expectNear(EAST_LANDING, radius = 0)
        // Quick guide 18: Sven's chest raises Ulfric (level 100).
        locOp("olaf2_chest_closed", "Open", near = CHEST, radius = 2)
        npcKilled("olaf2_ulfric", at = ULFRIC, scripted = true)
        expectVarbit("olaf2_killed_ulfric", 1)
        // Quick guide 19: the chest again: the treasure.
        locOp("olaf2_chest_closed", "Open", near = CHEST, radius = 2)
        expectComplete()
        expectCarrying("coins", 20000)
        expectCarrying("ruby", 4)
        expectCarrying("olaf2_ulfric_note")
    }

    private companion object {
        /** World spawns (`olaf_camp`, `olaf_ingrid`, `olaf_volf_multi`). */
        val OLAF = coords("0_42_58_36_17")
        val INGRID = coords("0_41_57_45_12")
        val VOLF = coords("0_41_57_41_45")
        /** Real map: the windswept tree (2x2) and Olaf's fire (the multiloc). */
        val TREE = CoordGrid(2748, 3734, 0)
        val FIRE = CoordGrid(2724, 3728, 0)
        /** The Wiki map's dig spot, south of the tree. */
        val DIG = CoordGrid(2748, 3732, 0)
        val LANDING = CoordGrid(2697, 10120, 0)
        val SKELETON = CoordGrid(2708, 10146, 0)
        /** Real map: the picture wall (on the west edge of this tile). */
        val PICTURE_WALL = CoordGrid(2707, 10147, 0)
        /** Real map: the walkway's gaps and the gate (east edge of 2725), bridge level 0. */
        val GAP_1 = CoordGrid(2722, 10168, 0)
        val GAP_2 = CoordGrid(2724, 10168, 0)
        val GATE = CoordGrid(2725, 10168, 0)
        val EAST_LANDING = CoordGrid(2732, 10167, 0)
        val CHEST = CoordGrid(2740, 10164, 0)
        val ULFRIC = CoordGrid(2740, 10159, 0)
    }
}
