package org.rsmod.content.quests.playthrough

import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BLOCKAGE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BRIAR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CHEST_1
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CHEST_2
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_BOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_DOORS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_HOUSE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAIR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_MUSA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.FUNGI
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_BOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_CAMP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LADDER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_DUNGEON
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS_DOWN
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MACHINERY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MAP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MURAL
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MUSHTREE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROWBOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SKELETON
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.STAIRS_TOP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TRAPDOOR
import org.rsmod.content.quests.playthrough.Ds2Picks.fossilMap

/**
 * Dragon Slayer II's chapter steps, from where each part starts to where it ends: shared by the chapter tests in
 * [DragonSlayerIIPlaythroughTest] (each with its own start, the stage set and the player put there) and the whole
 * quest's playthrough ([Ds2WholeQuestPlaythroughTest]: the player travels there and brings what the step needs).
 * `staged = true` is the chapter test's way: the item is handed over where the step needs it, after the refusal
 * without it. `staged = false`: the player already carries it, brought from the bank or earned before.
 */
internal object Ds2Chapters {
    /** Chapter 1: Alec Kincade, the requirements met, starts the quest. */
    fun PlaythroughBuilder.alecStarts() {
        talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?", "Yes."))
        expectHeard("Head to Karamja Wines, Spirits, and Beers at Musa Point.")
        expectState(DragonSlayerII.STARTED)
    }

    /** Chapter 1: Dallas Jones at Musa Point. */
    fun PlaythroughBuilder.dallasAtMusa() {
        talk("dallas_jones_musa", at = DALLAS_MUSA, options = listOf("Yes I know it well."))
        expectHeard("Meet me in Elvarg's Lair beneath Crandor when you're ready to begin.")
        expectState(DragonSlayerII.LAIR)
    }

    /** Chapter 1: Dallas in Elvarg's lair, the blockage (Investigate, then mined) and the laboratory's notes. */
    fun PlaythroughBuilder.lairToLab(staged: Boolean) {
        talk("dallas_jones_crandor_lair", at = DALLAS_LAIR)
        expectHeard("Elvarg's attack on Crandor is a bit of an anomaly. We're here to work out why.")
        expectState(DragonSlayerII.LOOK_AROUND)

        // The blockage: Investigate, then mine through it (a pickaxe first).
        locOp("dragon_slayer_mine_tunnel_right", "Investigate", near = BLOCKAGE)
        expectState(DragonSlayerII.BLOCKAGE)
        talk("dallas_jones_crandor_lair", at = DALLAS_LAIR, options = listOf("Let's talk about the investigation."))
        expectHeard("Good work. I'm afraid you'll need to be the one to do the mining.")
        if (staged) {
            locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
            expectMessage("You need a pickaxe to mine through the blockage.")
            expectState(DragonSlayerII.BLOCKAGE)
            give("bronze_pickaxe")
        }
        locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
        expectState(DragonSlayerII.TUNNEL)

        // The laboratory.
        locOp("dragon_slayer_mine_tunnel_right", "Enter", near = BLOCKAGE, expectDialogue = true)
        expectHeard("Goodness me! What is this place?")
        expectNear(DragonSlayerII.LAB_ARRIVAL, radius = 2, walkable = true)
        expectState(DragonSlayerII.LAB_FOUND)
        locOp("crandor_lab_machine_notes", "Inspect", near = MACHINERY, expectDialogue = true)
        expectHeard("You find some notes next to the machinery.")
        expectCarrying("ds2_crandor_notes")
    }

    /** Chapter 1: the mural lets the Spawn out (fought to death), the mural again, Dallas sends you to Fossil Island. */
    fun PlaythroughBuilder.spawnAndMural(staged: Boolean) {
        // The mural lets the Spawn out of the strange egg, and it strikes first; killed, the mural again.
        if (staged) {
            setCombatStats(CombatStats.END_GAME)
            give("dragon_scimitar")
            wear("dragon_scimitar")
        }
        locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL)
        expectState(DragonSlayerII.SPAWN)
        // The real fight (b229): the game's own Spawn, fought to death.
        fightToDeath("strange_spawn", CombatStats.END_GAME, at = DragonSlayerII.SPAWN_AT, spawned = true)
        expectState(DragonSlayerII.SPAWN_KILLED)
        talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
        expectHeard("What was that creature?")
        locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL, expectDialogue = true)
        expectHeard("The mural has images of dragons and fungi along with the word 'Lithkren'.")
        expectState(DragonSlayerII.MURAL_SEEN)

        talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
        expectHeard("Of course! Fossil Island!")
        expectState(DragonSlayerII.FOSSIL)
        talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
        expectHeard("It looks like we've found everything here.")
    }

    /**
     * Chapter 2, from the basement: Dallas, the 24 map pieces (handed to him on the way), the puzzle as the game
     * shuffled it, "Finishing the map".
     */
    fun PlaythroughBuilder.houseOnTheHill(world: () -> GameTestScope, mapLocs: LocRegistry?) {
        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
        expectHeard("Good luck. Once you have all of the pieces, bring them here and we'll see about putting this map together.")
        expectState(DragonSlayerII.PIECES)

        // The basement's chest: five pieces, handed to Dallas.
        locOp("ds2_map_chest_1", "Search", near = CHEST_1)
        expectMessage("You find 5 map pieces.")
        expectCarrying("fossil_map_piece_a1")
        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE, options = listOf("Let's talk about the investigation."))
        expectHeard("Not yet. We have 19 pieces left to find. I suspect they'll either be in this building or very close by.")
        expectNotCarrying("fossil_map_piece_a1")
        expectVarbit("fossil_map_piece_a1", 1)
        locOp("ds2_map_chest_1", "Search", near = CHEST_1)
        expectMessage("You find nothing else of interest.")

        // Upstairs, then outside.
        locOp("fossil_dkl_trapdoor_ladder", "Climb-up", near = LADDER)
        expectLevel(1)
        locOp("ds2_map_chest_2", "Search", near = CHEST_2)
        expectMessage("You find 3 map pieces.")
        locOp("fossil_dkl_staircase_top", "Descend", near = STAIRS_TOP)
        expectLevel(0)
        locOp("ds2_map_fungi", "Search", near = FUNGI)
        expectMessage("You find 4 map pieces.")
        locOp("ds2_map_bush", "Search", near = BRIAR)
        expectMessage("You find 7 map pieces.")
        locOp("ds2_map_tree", "Search", near = MUSHTREE)
        expectMessage("You find 5 map pieces.")
        expectCarrying("fossil_map_piece_f6")

        // Back down to Dallas with the rest.
        locOp("fossil_dkl_staircase", "Climb", near = STAIRS)
        expectLevel(1)
        locOp("fossil_dkl_trapdoor_open", "Climb-down", near = TRAPDOOR)
        expectLevel(0)
        talk(
            "dallas_jones_fossil_island",
            at = DALLAS_HOUSE,
            options = listOf("Let's talk about the investigation.", "Not right now."),
        )
        expectHeard("Now then, shall we see about finishing this map?")
        expectNotCarrying("fossil_map_piece_f6")
        expectVarbit("fossil_map_piece_f6", 1)
        expectState(DragonSlayerII.PUZZLE)

        // The puzzle as the game shuffled it (a random pick), from the grid.
        locOp("fossil_dragonkin_map", "Complete", near = MAP)
        fossilMap(world, mapLocs)
        expectState(DragonSlayerII.MAP_SOLVED)

        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
        expectHeard("I do believe you've got it! Yes, we should be able to find Lithkren now.")
        expectState(DragonSlayerII.JARDRIC)
        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
        expectHeard("We'll need a boat to get to Lithkren. Jardric should be able to help us. See if you can find him. He should be somewhere on the island.")
    }

    /** Chapter 3: Jardric at the museum camp. */
    fun PlaythroughBuilder.jardricAtCamp() {
        talk("jardric_camp", at = JARDRIC_CAMP)
        expectHeard("There should be a good spot to build the boat on the west side of the island, near the mushroom forest.")
        expectState(DragonSlayerII.BUILD_BOAT)
    }

    /** The rowboat's materials (Jardric's list): a hammer, a saw, 8 oak planks, 10 swamp paste, 12 nails. */
    val BOAT_KIT = listOf("hammer" to 1, "poh_saw" to 1, "plank_oak" to 8, "swamppaste" to 10, "nails_iron" to 12)

    /** Chapter 3: the rowboat built at its space ("Not yet.", then "I'm ready." with Dallas) and rowed to Lithkren. */
    fun PlaythroughBuilder.rowboatToLithkren(staged: Boolean) {
        // The rowboat space: nothing to build with, then Jardric's list.
        if (staged) {
            locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT)
            expectMessage("You need a hammer, a saw, 8 oak planks, 10 swamp paste, 12 nails to build the boat.")
        }
        talk("jardric_boat", at = JARDRIC_BOAT)
        expectHeard("Hello again. This should be a good place to build the boat.")
        if (staged) for ((obj, count) in BOAT_KIT) give(obj, count)
        locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT, expectDialogue = true, options = listOf("Not yet."))
        expectHeard("Well don't take too long. We've had to wait years for this. I don't want to wait much longer.")
        expectState(DragonSlayerII.BOAT_BUILT)
        expectNotCarrying("plank_oak")
        expectNotCarrying("nails_iron")
        talk("dallas_jones_fossil_boat", at = DALLAS_BOAT, options = listOf("I'm ready."))
        expectHeard("Look at this place! I'm going to explore and see what I can find.")
        expectNear(DragonSlayerII.LITHKREN_LANDING, radius = 2)
        expectState(DragonSlayerII.DOORS)
    }

    /** Chapter 3: Lithkren's way down, Dallas at the Ancient Doors, the charred skeleton's diary; Dallas sends you to Bob. */
    fun PlaythroughBuilder.lithkrenDoors() {
        // Lithkren: up the courtyard stairs, down the trapdoor, down the north staircase.
        locOp("ds2_lithkren_surface_staircase_1", "Climb-up", near = LITHKREN_STAIRS)
        expectLevel(1)
        locOp("ds2_lithkren_surface_trapdoor_1", "Climb-down", near = LITHKREN_TRAPDOOR)
        expectLevel(0)
        locOp("ds2_lithkren_surface_staircase_down", "Climb-down", near = LITHKREN_STAIRS_DOWN)
        expectNear(LITHKREN_DUNGEON, radius = 3)

        talk("dallas_jones_dungeon", at = DALLAS_DOORS)
        expectHeard("Well a keyhole isn't much good if there isn't a key. We should look around and see if there are any clues nearby.")
        expectState(DragonSlayerII.LOOK_AROUND_DOORS)
        talk("dallas_jones_dungeon", at = DALLAS_DOORS)
        expectHeard("Me neither.")

        locOp("lithkren_dungeon_skeleton", "Search", near = SKELETON, expectDialogue = true)
        expectHeard("You find an old book next to the skeleton.")
        expectCarrying("lithkren_diary")
        expectState(DragonSlayerII.DIARY_FOUND)
        talk("dallas_jones_dungeon", at = DALLAS_DOORS)
        expectHeard("Well read it and see what it says. It could well contain the information we need.")
        heldOp("lithkren_diary", "Read", expectDialogue = true)
        expectState(DragonSlayerII.DIARY_READ)
        talk("dallas_jones_dungeon", at = DALLAS_DOORS)
        expectHeard("This is all very confusing. You go find this cat of yours. I need to sit down and clear my head of all this weirdness.")
        expectState(DragonSlayerII.FIND_BOB)
        talk("dallas_jones_dungeon", at = DALLAS_DOORS)
        expectHeard("Well keep at it. We need to get through these doors.")
    }
}
