package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II, chapter 1 (Wiki walkthrough "Starting off"): Alec Kincade refuses without the
 * requirements, then starts it; Dallas Jones at Musa Point, then in Elvarg's lair; the blockage
 * (Investigate, then mined with a pickaxe); the dragonkin laboratory's scene; the machinery's notes;
 * the mural lets the Spawn out (killed); the mural again; Dallas sends you to Fossil Island.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DragonSlayerIIPlaythroughTest {
    @Test
    fun GameTestState.`dragon slayer ii chapter 1`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, DragonSlayerII::class, TempSpawnsScript::class) {
                // Without the requirements: Alec turns you away.
                standAt(ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?"))
                expectHeard("You do not meet all of the requirements to start the Dragon Slayer II quest.")
                expectState(0)

                // The requirements (Wiki): quests, skills, 200 QP, A Tail of Two Cats (its cache
                // state until it's built here) and Otto's pyre lesson.
                for (quest in listOf(LEGENDS_QUEST, DREAM_MENTOR, ANIMAL_MAGNETISM, GHOSTS_AHOY, BONE_VOYAGE, CLIENT_OF_KOUREND)) {
                    completeOtherQuest(quest)
                }
                setVarbit("twocats_quest", 70)
                setVarbit("brut_craft_ship", 1)
                for ((stat, level) in SKILLS) setLevel(stat, level)
                setQuestPoints(DragonSlayerII.REQUIRED_QP)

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

    private companion object {
        val ALEC = CoordGrid(2457, 2868, 0)
        val DALLAS_MUSA = CoordGrid(2920, 3145, 0)
        val DALLAS_LAIR = CoordGrid(2856, 9645, 0)
        val DALLAS_LAB = CoordGrid(2868, 9677, 0)
        val BLOCKAGE = CoordGrid(2860, 9648, 0)
        val MACHINERY = CoordGrid(2872, 9675, 0)
        val MURAL = CoordGrid(2866, 9680, 0)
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
