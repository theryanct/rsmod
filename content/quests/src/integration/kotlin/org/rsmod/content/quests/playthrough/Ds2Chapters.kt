package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BLOCKAGE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAIR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_MUSA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MACHINERY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MURAL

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
}
