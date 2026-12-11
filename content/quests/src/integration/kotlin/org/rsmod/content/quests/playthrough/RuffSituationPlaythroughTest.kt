package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.FollowerVarps
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.ruffsituation.RuffSituation
import org.rsmod.content.quests.ruffsituation.RuffSituation.Companion.A_RUFF_SITUATION
import org.rsmod.map.CoordGrid

/**
 * A Ruff Situation, one step per OSRS Wiki Quick guide step, from state 0 to complete through the
 * real ops: Talia (twice), Gertrude, the stray dog by the guard, the den's three clues, the dog at
 * the Cooks' Guild and Picklenose's cutscene (puppy one), the goblins and the stuffed dog (puppy
 * two), the dog at the wall gap and the outlaws (puppy three), the dog back at her den and Talia.
 * Every Quest Helper value the quest writes is asserted in order (5, 10, 15, 25, 30, 40, 45, 50,
 * 55, 60, 65, 66, 70, 75, 85, 90, 95, 100, 105, 110, 115, 120), with a relog after each stage (not
 * while the outlaws are up: they live in the script's memory). 20, 35 and 80 (following the dog)
 * are never written: the quest has her wait at each next spot (its documented simplification).
 *
 * Npcs are the world spawns of the cache's multinpcs (the dog, the guard, the goblins, the
 * puppies). The outlaws are the quest's own spawns, killed with `killSpawned`. The Talia-to-goblins
 * part (and its interruption cases) is also in [UiPlaythroughTest]; this is the full route.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RuffSituationPlaythroughTest {
    @Test
    fun GameTestState.`a ruff situation full playthrough`() =
        runPlaythrough(
            playthrough(A_RUFF_SITUATION, RuffSituation::class, TempSpawnsScript::class, FollowersScript::class) {
                setLevel("crafting", CRAFTING)
                // The outlaws attack at once: enough hitpoints for the one-hit kills.
                setLevel("hitpoints", 99)

                // Talia at the dog shelter, twice.
                talk("dogq_talia", at = TALIA, options = listOf("Yes."))
                expectState(RuffSituation.STARTED)
                relog()
                talk("dogq_talia")
                expectState(RuffSituation.TALIA_AGAIN)
                relog()
                // Gertrude, west of Varrock.
                talk("gertrude", at = GERTRUDE, options = listOf("Ask about lost dogs."))
                expectState(RuffSituation.STRAY)
                relog()
                // The stray dog barking at the guard south of the west Varrock bank.
                npcOp("dogq_varrock_stray_dog_multi_quest", "Interact", at = DOG_GUARD)
                expectState(RuffSituation.DEN)
                relog()
                // The den: the newspaper, box and bedding.
                locOp("dogq_den_scraps", "Inspect", near = DEN, radius = 10, expectDialogue = true)
                locOp("dogq_den_box", "Inspect", near = DEN, radius = 10, expectDialogue = true)
                expectState(RuffSituation.DEN)
                locOp("dogq_den_bed", "Inspect", near = DEN, radius = 10, expectDialogue = true)
                expectState(RuffSituation.DEN_DONE)
                relog()
                // She picks up the puppies' scent and leads you north of the Cooks' Guild.
                npcOp("dogq_varrock_stray_dog_multi_quest_den", "Interact", at = DEN)
                expectState(RuffSituation.DOG_AT_GUILD)
                relog()
                // The cutscene: Picklenose drops a puppy.
                npcOp("dogq_varrock_stray_dog_multi_quest_goblin", "Interact", at = GUILD)
                expectState(RuffSituation.GOBLINS)
                relog()
                npcOp("dogq_puppy_one_multi", "Pick-up", at = PUPPY_ONE, expectDialogue = false)
                expectState(RuffSituation.PUPPY_ONE)
                expectCarrying("dogq_puppy_one_object")
                relog()
                // She follows you (no pet out), then Picklenose south-west of the guild.
                npcOp("dogq_varrock_stray_dog_multi_quest_goblin", "Interact", at = GUILD)
                expectState(RuffSituation.DOG_FOLLOWS)
                expectDogFollowing(true)
                relog()
                expectDogFollowing(true)
                // Dismissed, she waits at her den (QH talkToStrayDogInDen); there she follows again.
                npcOp("dogq_stray_dog_follower", "Dismiss", at = GUILD, scripted = true)
                expectVarbit("dogq_stray_follower", 1)
                expectDogFollowing(false)
                relog()
                expectDogFollowing(false)
                npcOp("dogq_varrock_stray_dog_multi_quest_follower", "Interact", at = DEN_FOLLOWER)
                expectVarbit("dogq_stray_follower", 0)
                expectDogFollowing(true)
                talk("dogq_goblin_picklenose_multi", at = PICKLENOSE)
                expectState(RuffSituation.GOBLINS_MET)
                expectDogFollowing(true)
                relog()

                // The stuffed dog: grain on fur, a needle and thread held.
                give("grain")
                give("fur")
                give("needle")
                give("thread")
                useOnHeld("grain", "fur", options = listOf("Yes."), expectDialogue = true)
                expectState(RuffSituation.STUFFED)
                expectCarrying("dogq_stuffed_dog")
                expectCarrying("needle")
                expectNotCarrying("thread")
                relog()
                expectDogFollowing(true)
                // Picklenose again: the trade (66), then the second puppy goes free (70).
                talk("dogq_goblin_picklenose_multi", at = PICKLENOSE)
                expectState(RuffSituation.TRADED)
                expectNotCarrying("dogq_stuffed_dog")
                relog()
                expectDogFollowing(true)
                talk("dogq_goblin_picklenose_multi")
                expectState(RuffSituation.PUPPY_TWO_FREE)
                // She stays with the goblins (dogq_varrock_stray_dog_multi_quest_goblin_post).
                expectDogFollowing(false)
                relog()
                npcOp("dogq_puppy_two_multi", "Pick-up", at = PUPPY_TWO, expectDialogue = false)
                expectState(RuffSituation.PUPPY_TWO)
                expectCarrying("dogq_puppy_two_object")
                relog()

                // The dog sniffs out the last puppy: the gap in the wall north of the guild.
                npcOp("dogq_varrock_stray_dog_multi_quest_goblin_post", "Interact", at = DOG_GOBLIN_POST)
                expectState(RuffSituation.OUTLAWS)
                relog()
                npcOp("dogq_varrock_stray_dog_multi_quest_outlaw", "Interact", at = DOG_OUTLAW)
                expectState(RuffSituation.FIGHTING)
                relog()
                // Ready to fight: the outlaws attack; both killed.
                npcOp("dogq_varrock_stray_dog_multi_quest_outlaw", "Interact", at = DOG_OUTLAW)
                expectNpc("dogq_outlaw1", near = OUTLAW_ONE)
                expectNpc("dogq_outlaw2", near = OUTLAW_TWO)
                killSpawned("dogq_outlaw1", near = OUTLAW_ONE)
                expectVarbit("dogq_stray_dog_hunt", 1)
                expectState(RuffSituation.FIGHTING)
                killSpawned("dogq_outlaw2", near = OUTLAW_TWO)
                expectState(RuffSituation.BEATEN)
                relog()
                // After the fight: the last puppy appears; picked up.
                npcOp("dogq_varrock_stray_dog_multi_quest_outlaw", "Interact", at = DOG_OUTLAW, expectDialogue = false)
                expectState(RuffSituation.RESCUED)
                relog()
                npcOp("dogq_puppy_three_multi", "Pick-up", at = PUPPY_THREE, expectDialogue = false)
                expectState(RuffSituation.PUPPY_THREE)
                expectCarrying("dogq_puppy_three_object")
                relog()
                // The dog by the camp, then back at her den with all three.
                npcOp("dogq_varrock_stray_dog_multi_quest_outlaw_post", "Interact", at = DOG_OUTLAW_POST)
                expectState(RuffSituation.TO_DEN)
                relog()
                npcOp("dogq_varrock_stray_dog_multi_quest_den", "Interact", at = DEN)
                expectState(RuffSituation.TO_TALIA)
                relog()
                // Talia takes the puppies.
                talk("dogq_talia", at = TALIA)
                expectComplete()
                expectNotCarrying("dogq_puppy_one_object")
                expectNotCarrying("dogq_puppy_two_object")
                expectNotCarrying("dogq_puppy_three_object")
                relog()
                expectComplete()
            }
        )

    /** Requirements: Talia has no quest for you below 15 Crafting; at 15 she starts it. */
    @Test
    fun GameTestState.`a ruff situation needs 15 crafting`() =
        runPlaythrough(
            playthrough(A_RUFF_SITUATION, RuffSituation::class, TempSpawnsScript::class, FollowersScript::class) {
                setLevel("crafting", CRAFTING - 1)
                talk("dogq_talia", at = TALIA)
                expectHeard("Sadly not.")
                expectState(0)
                setLevel("crafting", CRAFTING)
                talk("dogq_talia", options = listOf("Yes."))
                expectState(RuffSituation.STARTED)
            }
        )

    /**
     * Quest Helper's strayDogFollowing, as written: VarplayerRequirement(FOLLOWER_NPC, 16505, 16),
     * i.e. `follower_npc >> 16 == 16505` (dogq_stray_dog_follower). It gates every Picklenose step
     * at 55, 65 and 66; without it QH shows "Talk to the stray dog".
     */
    private fun PlaythroughBuilder.expectDogFollowing(following: Boolean) {
        server("QH strayDogFollowing = $following") { p ->
            val value = p.vars[FollowerVarps.follower_npc]
            assertEquals(following, (value shr 16) == STRAY_DOG_FOLLOWER, "follower_npc = $value")
        }
    }

    private companion object {
        const val CRAFTING = 15
        const val STRAY_DOG_FOLLOWER = 16505

        /** World spawns (the quest's multinpc bases). */
        val TALIA = coords("0_47_54_29_1")
        val GERTRUDE = coords("0_49_53_15_17")
        val DOG_GUARD = coords("0_49_53_45_33")
        val DEN = coords("0_49_53_60_23")
        val DEN_FOLLOWER = coords("0_49_53_61_23")
        val GUILD = coords("0_48_53_62_45")
        val PUPPY_ONE = coords("0_49_53_9_63")
        val PICKLENOSE = coords("0_48_53_60_44")
        val PUPPY_TWO = coords("0_48_53_59_46")
        val DOG_GOBLIN_POST = coords("0_48_53_63_46")
        val DOG_OUTLAW = coords("0_49_54_0_11")
        val PUPPY_THREE = coords("0_48_54_63_20")
        val DOG_OUTLAW_POST = coords("0_49_54_0_21")

        /** RuffSituation's OUTLAW_SPOTS. */
        val OUTLAW_ONE = CoordGrid(3134, 3475, 0)
        val OUTLAW_TWO = CoordGrid(3136, 3475, 0)
    }
}
