package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Dragon Slayer II, chapter 1 (Wiki walkthrough "Starting off"): Alec Kincade refuses without the
 * requirements, then starts it; Dallas Jones at Musa Point, then in Elvarg's lair; the blockage
 * (Investigate, then mined with a pickaxe); the dragonkin laboratory's scene; the machinery's notes;
 * the mural lets the Spawn out (killed); the mural again; Dallas sends you to Fossil Island.
 *
 * Chapter 2 ("The House on the Hill"): Dallas in the basement; the 24 map pieces from the two stone
 * chests, the fungi, the hook briar and the mushtree (handed to Dallas on the way); the map puzzle
 * (a fixed layout two turns from solved: Rotate-right and Rotate-left); "Finishing the map".
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DragonSlayerIIPlaythroughTest {
    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
    }

    @Test
    fun GameTestState.`dragon slayer ii chapter 1`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                // Without the requirements: Alec turns you away.
                standAt(ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?"))
                expectHeard("You do not meet all of the requirements to start the Dragon Slayer II quest.")
                expectState(0)

                // The requirements (Wiki): quests, skills, 200 QP and Otto's pyre lesson.
                requirements()

                talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?", "Yes."))
                expectHeard("Head to Karamja Wines, Spirits, and Beers at Musa Point.")
                expectState(DragonSlayerII.STARTED)

                standAt(DALLAS_MUSA.translate(0, -1), teleport = true)
                talk("dallas_jones_musa", at = DALLAS_MUSA, options = listOf("Yes I know it well."))
                expectHeard("Meet me in Elvarg's Lair beneath Crandor when you're ready to begin.")
                expectState(DragonSlayerII.LAIR)

                standAt(DALLAS_LAIR.translate(0, -1), teleport = true)
                talk("dallas_jones_crandor_lair", at = DALLAS_LAIR)
                expectHeard("Elvarg's attack on Crandor is a bit of an anomaly. We're here to work out why.")
                expectState(DragonSlayerII.LOOK_AROUND)

                // The blockage: Investigate, then mine through it (a pickaxe first).
                locOp("dragon_slayer_mine_tunnel_right", "Investigate", near = BLOCKAGE)
                expectState(DragonSlayerII.BLOCKAGE)
                talk("dallas_jones_crandor_lair", at = DALLAS_LAIR, options = listOf("Let's talk about the investigation."))
                expectHeard("Good work. I'm afraid you'll need to be the one to do the mining.")
                locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
                expectMessage("You need a pickaxe to mine through the blockage.")
                expectState(DragonSlayerII.BLOCKAGE)
                give("bronze_pickaxe")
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

                // The mural lets the Spawn out of the strange egg; killed, the mural again.
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL)
                expectState(DragonSlayerII.SPAWN)
                killSpawned("strange_spawn", near = DragonSlayerII.SPAWN_AT)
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
        )

    @Test
    fun GameTestState.`dragon slayer ii chapter 2`() {
        // Solved but for two pieces' turns: slot 0 a quarter left (Rotate-right fixes it), slot 1 a
        // quarter right (Rotate-left).
        Ds2FossilMap.testLayout =
            Ds2FossilMap.solved().also {
                it.angles[0] = 3
                it.angles[1] = 1
            }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.FOSSIL)

                // The basement (where the trapdoor lands).
                standAt(BASEMENT, teleport = true)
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

                // The puzzle, from the grid.
                locOp("fossil_dragonkin_map", "Complete", near = MAP)
                ifButton("ds2_fossil_map:grid", sub = 0, op = 1)
                expectState(DragonSlayerII.PUZZLE)
                ifButton("ds2_fossil_map:grid", sub = 1, op = 2)
                expectState(DragonSlayerII.MAP_SOLVED)

                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
                expectHeard("I do believe you've got it! Yes, we should be able to find Lithkren now.")
                expectState(DragonSlayerII.JARDRIC)
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
                expectHeard("We'll need a boat to get to Lithkren. Jardric should be able to help us. See if you can find him. He should be somewhere on the island.")
            }
        )
    }

    /** The Wiki's requirements: quests, skills, 200 QP, A Tail of Two Cats and Otto's pyre lesson. */
    private fun PlaythroughBuilder.requirements() {
        for (quest in listOf(LEGENDS_QUEST, DREAM_MENTOR, ANIMAL_MAGNETISM, GHOSTS_AHOY, BONE_VOYAGE, CLIENT_OF_KOUREND, TOTC)) {
            completeOtherQuest(quest)
        }
        // TODO(final): Otto's pyre lesson through Barbarian Training's own steps, not set.
        setVarbit("brut_craft_ship", 1)
        for ((stat, level) in SKILLS) setLevel(stat, level)
        setQuestPoints(DragonSlayerII.REQUIRED_QP)
    }

    private companion object {
        /** The Spawn's kill needs the npc hit/death scripts (NpcKilledEvent, TempSpawns' onKilled). */
        val SCRIPTS = arrayOf<KClass<out PluginScript>>(DragonSlayerII::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class)

        val ALEC = CoordGrid(2457, 2868, 0)
        val DALLAS_MUSA = CoordGrid(2920, 3145, 0)
        val DALLAS_LAIR = CoordGrid(2856, 9645, 0)
        val DALLAS_LAB = CoordGrid(2868, 9677, 0)
        val BLOCKAGE = CoordGrid(2860, 9648, 0)
        val MACHINERY = CoordGrid(2872, 9675, 0)
        val MURAL = CoordGrid(2866, 9680, 0)

        // The House on the Hill (transports: Shortest Path's data; locs: the rev 243 map).
        val BASEMENT = CoordGrid(3768, 3868, 0)
        val DALLAS_HOUSE = CoordGrid(3762, 3868, 0)
        val CHEST_1 = CoordGrid(3764, 3872, 0)
        val MAP = CoordGrid(3763, 3868, 0)
        val LADDER = CoordGrid(3767, 3866, 0)
        val TRAPDOOR = CoordGrid(3767, 3866, 1)
        val CHEST_2 = CoordGrid(3766, 3873, 1)
        val STAIRS_TOP = CoordGrid(3754, 3868, 1)
        val STAIRS = CoordGrid(3754, 3868, 0)
        val FUNGI = CoordGrid(3755, 3873, 0)
        val BRIAR = CoordGrid(3764, 3861, 0)
        val MUSHTREE = CoordGrid(3790, 3876, 0)
        val SKILLS =
            listOf(
                "magic" to 75,
                "smithing" to 70,
                "mining" to 68,
                "crafting" to 62,
                "agility" to 60,
                "thieving" to 60,
                "construction" to 50,
                "hitpoints" to 50,
            )
    }
}
