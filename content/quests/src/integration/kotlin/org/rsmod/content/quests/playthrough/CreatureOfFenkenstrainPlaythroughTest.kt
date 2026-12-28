package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain
import org.rsmod.content.quests.fenkenstrain.CreatureOfFenkenstrain.Companion.CREATURE_OF_FENKENSTRAIN
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Creature of Fenkenstrain, one step per OSRS Wiki Quick guide step, from state 0 to complete
 * through the real ops: the Canifis signpost, the pickled brain, Dr Fenkenstrain's interview, the
 * two upstairs bookcases and the star amulet, the Haunted Woods grave (the head) and the brain, the
 * easternmost memorial and the experiment cave's chest, the mausoleum's three graves, the parts and
 * the needle and thread, the Gardener Ghost's shed key, the shed cupboard, three canes and the
 * extended brush, the west chimney's mould, the conductor cast at the Port Phasmatys furnace, the
 * roof's lightning conductor, the tower key, the monster and the pickpocket. Every Quest Helper
 * value the quest writes is asserted in order (1-6, then the end state 9), with a relog after each
 * stage. 7 and 8 are never written (QH ends at 6; the theft completes the quest).
 *
 * Not driven (the quest's documented simplifications): the cave's level 51 Experiment (the chest
 * hands over the cavern key) and the Gardener following you to his grave. Items obtained outside
 * the quest are given: the spade, the ghostspeak amulet (The Restless Ghost), a needle and five
 * thread, three bronze wire and a silver bar.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CreatureOfFenkenstrainPlaythroughTest {
    @Test
    fun GameTestState.`creature of fenkenstrain full playthrough`() =
        runPlaythrough(
            playthrough(CREATURE_OF_FENKENSTRAIN, CreatureOfFenkenstrain::class) {
                requirements()
                give("spade")

                // Read the signpost in the centre of Canifis: it points to Dr Fenkenstrain.
                locOp("fenk_signpost", "Read", near = SIGNPOST, radius = 1, options = listOf("Yes."), expectDialogue = true)
                expectVarbit("fenk_read_signpost", 1)
                expectState(0)
                // The pickled brain on the Hair of the Dog's table.
                pickUp("fenk_brain", near = BRAIN, radius = 2)
                expectCarrying("fenk_brain")
                // Dr Fenkenstrain: Yes., Braindead, Grave-digging.
                talk("fenk_fenkenstrain_model", at = FENK, options = listOf("Yes.", "Braindead", "Grave-digging"))
                expectState(CreatureOfFenkenstrain.HIRED)
                // Wiki transcript: a zombie head won't do ("It's still moving!").
                give("zombie_head")
                useOnNpc("zombie_head", "fenk_fenkenstrain_model")
                expectHeard("I can't use that head!")
                expectCarrying("zombie_head")
                expectState(CreatureOfFenkenstrain.HIRED)
                relog()

                // Upstairs: the two bookcases, then the star amulet.
                locOp(
                    "fenk_bookcase",
                    "Search",
                    near = BOOKCASE_WEST,
                    radius = 0,
                    options = listOf("The Joy of Gravedigging"),
                    expectDialogue = true,
                )
                expectCarrying("fenk_marble_amulet")
                locOp(
                    "fenk_bookcase",
                    "Search",
                    near = BOOKCASE_EAST,
                    radius = 0,
                    options = listOf("Handy Maggot Avoidance Techniques"),
                    expectDialogue = true,
                )
                expectCarrying("fenk_obsidian_amulet")
                useOnHeld("fenk_marble_amulet", "fenk_obsidian_amulet", expectDialogue = true)
                expectCarrying("fenk_star_amulet")
                relog()
                // The grave east of fairy ring ALQ: the decapitated head; the brain goes in it.
                locOp("fenk_grave_poor", "Dig", near = HEAD_GRAVE, radius = 0, expectDialogue = true)
                expectCarrying("fenk_head_empty")
                useOnHeld("fenk_head_empty", "fenk_brain", expectDialogue = true)
                expectCarrying("fenk_head_full")
                expectNotCarrying("fenk_brain")
                relog()
                // The star amulet in the easternmost memorial; push it into the experiment cave.
                useOnLoc("fenk_star_amulet", "fenk_coffin", near = STAR_MEMORIAL, radius = 0, expectDialogue = true)
                expectVarbit("fenk_unlocked_cavern", 1)
                expectNotCarrying("fenk_star_amulet")
                locOp("fenk_coffin", "Push", near = STAR_MEMORIAL, radius = 0)
                expectNear(CAVE_ARRIVE, radius = 2)
                relog()
                // The chest by the mausoleum entrance (the cavern key), then up to the island.
                locOp("fenk_chest_open", "Search", near = CHEST, radius = 1, expectDialogue = true)
                expectCarrying("fenk_mausoleum_key")
                locOp("fenk_mausoleum_door", "Open", near = MAUSOLEUM_DOOR, radius = 1)
                expectNear(ISLAND_ARRIVE, radius = 2)
                // The three Lords' graves: torso, arms, legs.
                locOp("fenk_grave", "Dig", near = GRAVE_TORSO, radius = 0, expectDialogue = true)
                expectCarrying("fenk_torso")
                locOp("fenk_grave", "Dig", near = GRAVE_ARMS, radius = 0, expectDialogue = true)
                expectCarrying("fenk_arms")
                locOp("fenk_grave", "Dig", near = GRAVE_LEGS, radius = 0, expectDialogue = true)
                expectCarrying("fenk_legs")
                expectState(CreatureOfFenkenstrain.HIRED)
                relog()

                // The body parts to Dr Fenkenstrain.
                talk("fenk_fenkenstrain_model", at = FENK, options = listOf("I have some body parts for you."))
                expectState(CreatureOfFenkenstrain.PARTS)
                expectNotCarrying("fenk_head_full")
                expectNotCarrying("fenk_torso")
                expectNotCarrying("fenk_arms")
                expectNotCarrying("fenk_legs")
                relog()
                // Then the needle and five thread: he sews the creature together.
                give("needle")
                give("thread", THREAD)
                talk("fenk_fenkenstrain_model", at = FENK)
                expectState(CreatureOfFenkenstrain.SEWN)
                expectNotCarrying("needle")
                expectNotCarrying("thread")
                relog()

                // The Gardener Ghost (ghostspeak amulet worn): the shed key.
                give("amulet_of_ghostspeak")
                wear("amulet_of_ghostspeak")
                talk("fenk_gardener", at = GARDENER, options = listOf("Do you know where the key to the shed is?"))
                expectCarrying("fenk_shed_key")
                // The shed (the key unlocks it), its cupboard's brush, three canes and the wire.
                locOp("fenk_shed_door", "Open", near = SHED_DOOR, radius = 0)
                expectVarbit("fenk_unlocked_shed", 1)
                locOp("fenk_broomcupboard", "Open", near = CUPBOARD, radius = 1, expectDialogue = true)
                expectCarrying("fenk_brush0")
                repeat(CANES) {
                    locOp("fenk_canepile", "Take-from", near = CANES_PILE, radius = 1, expectDialogue = true)
                }
                expectCarrying("fenk_cane", CANES)
                give("bronzecraftwire", CANES)
                useOnHeld("fenk_cane", "fenk_brush0", expectDialogue = true)
                useOnHeld("fenk_cane", "fenk_brush1", expectDialogue = true)
                useOnHeld("fenk_cane", "fenk_brush2", expectDialogue = true)
                expectCarrying("fenk_brush3")
                expectNotCarrying("fenk_cane")
                expectNotCarrying("bronzecraftwire")
                relog()
                // The extended brush up the upstairs west chimney: the conductor mould.
                useOnLoc("fenk_brush3", "fenk_fireplace", near = WEST_CHIMNEY, radius = 0, expectDialogue = true)
                expectCarrying("fenk_lightning_mould")
                // A silver bar cast at the Port Phasmatys furnace.
                give("silver_bar")
                useOnLoc("fenk_lightning_mould", "fai_falador_furnace", near = FURNACE, radius = 1)
                expectCarrying("fenk_conductor")
                expectNotCarrying("silver_bar")
                relog()
                // The roof's lightning conductor.
                locOp("fenk_conductor_broken", "Repair", near = CONDUCTOR, radius = 1, expectDialogue = true)
                expectState(CreatureOfFenkenstrain.LIGHTNING)
                expectVarbit("fenk_conductor_repaired", 1)
                expectNotCarrying("fenk_conductor")
                relog()

                // Dr Fenkenstrain: the tower key.
                talk("fenk_fenkenstrain_model", at = FENK)
                expectState(CreatureOfFenkenstrain.TOWER_KEY)
                expectCarrying("fenk_tower_key")
                relog()
                // Through the tower door to his monster.
                locOp("fenk_tower_door", "Open", near = TOWER_DOOR, radius = 0)
                talk("fenk_creature_model", at = CREATURE)
                expectState(CreatureOfFenkenstrain.MET_CREATURE)
                relog()
                // Downstairs: pickpocket the doctor for the Ring of Charos.
                npcOp("fenk_fenkenstrain_model", "Pickpocket", at = FENK)
                expectComplete()
                expectCarrying("ring_of_charos")
                relog()
                expectComplete()
            }
        )

    /**
     * Requirements: Dr Fenkenstrain won't hire you without Priest in Peril and The Restless Ghost,
     * nor below 25 Thieving; at them he does.
     */
    @Test
    fun GameTestState.`creature of fenkenstrain needs its quests and skills`() =
        runPlaythrough(
            playthrough(CREATURE_OF_FENKENSTRAIN, CreatureOfFenkenstrain::class) {
                setLevel("thieving", THIEVING)
                setLevel("crafting", CRAFTING)
                npcOp("fenk_fenkenstrain_model", "Talk-to", at = FENK, expectDialogue = false)
                expectState(0)
                completeOtherQuest(PRIEST_IN_PERIL)
                completeOtherQuest(RESTLESS_GHOST)
                setLevel("thieving", THIEVING - 1)
                npcOp("fenk_fenkenstrain_model", "Talk-to", expectDialogue = false)
                expectState(0)
                setLevel("thieving", THIEVING)
                talk("fenk_fenkenstrain_model", options = listOf("Yes.", "Braindead", "Grave-digging"))
                expectState(CreatureOfFenkenstrain.HIRED)
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(PRIEST_IN_PERIL)
        completeOtherQuest(RESTLESS_GHOST)
        setLevel("thieving", THIEVING)
        setLevel("crafting", CRAFTING)
    }

    private companion object {
        const val THIEVING = 25
        const val CRAFTING = 20
        const val THREAD = 5
        const val CANES = 3

        /** World spawns (the castle's multinpc bases). */
        val FENK = coords("0_55_55_31_27")
        val GARDENER = coords("0_55_55_28_42") // 3548,3562, in the garden outside the shed (#1561)
        val CREATURE = coords("2_55_55_31_37")
        /** The pickled brain's ground spawn in the Hair of the Dog. */
        val BRAIN = coords("0_54_54_36_18")

        /** Map locs (cache map squares). */
        val SIGNPOST = CoordGrid(3488, 3485, 0)
        val BOOKCASE_WEST = CoordGrid(3542, 3558, 1)
        val BOOKCASE_EAST = CoordGrid(3555, 3558, 1)
        val HEAD_GRAVE = CoordGrid(3608, 3491, 0)
        val STAR_MEMORIAL = CoordGrid(3578, 3527, 0)
        val CHEST = CoordGrid(3500, 9967, 0)
        val MAUSOLEUM_DOOR = CoordGrid(3510, 9957, 0)
        val GRAVE_TORSO = CoordGrid(3502, 3576, 0)
        val GRAVE_ARMS = CoordGrid(3504, 3577, 0)
        val GRAVE_LEGS = CoordGrid(3506, 3576, 0)
        val SHED_DOOR = CoordGrid(3548, 3565, 0)
        val CUPBOARD = CoordGrid(3546, 3563, 0)
        val CANES_PILE = CoordGrid(3551, 3564, 0)
        val WEST_CHIMNEY = CoordGrid(3544, 3555, 1)
        val FURNACE = CoordGrid(3688, 3478, 0)
        val CONDUCTOR = CoordGrid(3548, 3536, 2)
        val TOWER_DOOR = CoordGrid(3548, 3551, 1)

        /** CreatureOfFenkenstrain's arrival tiles (the cave, the mausoleum island). */
        val CAVE_ARRIVE = CoordGrid(3577, 9927, 0)
        val ISLAND_ARRIVE = CoordGrid(3504, 3573, 0)
    }
}
