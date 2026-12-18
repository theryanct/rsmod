package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI.Companion.RAG_AND_BONE_MAN_I

/**
 * Rag and Bone Man I. The eight bones are given raw (their monsters' guaranteed drops are not
 * under test); each is potted in a pot of vinegar the test makes (a jug of vinegar poured into an
 * empty pot: the quest's own step, so no ready pot of vinegar is given), then all
 * boiled on a fire by the Odd Old Man and handed in: a partial hand-in, then the rest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RagAndBoneManPlaythroughTest {
    @Test
    fun GameTestState.`rag and bone man i playthrough`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_I, RagAndBoneManI::class) {
                val oldMan = coords("0_52_54_32_48") // 3360,3504
                val fire = coords("0_52_54_32_49") // the fire where the pot-boiler stood
                // Quick guide 1: the Odd Old Man east of Varrock.
                talk("rag_odd_old_man", at = oldMan, options = listOf("Anything I can do to help?", "Yes"))
                expectState(1)
                // Vinegar into a pot, the goblin bone in, boiled on a fire (Wiki: fire or range).
                give("rag_vinegar")
                give("pot_empty")
                useOnHeld("rag_vinegar", "pot_empty", expectDialogue = false)
                expectCarrying("rag_pot_vinegar")
                give("rag_goblin_bone")
                useOnHeld("rag_goblin_bone", "rag_pot_vinegar", expectDialogue = false)
                expectCarrying("rag_pot_goblin_bone")
                useOnLoc("rag_pot_goblin_bone", "fire", near = fire, radius = 0)
                expectCarrying("rag_polished_goblin_bone")
                // A partial hand-in keeps the quest going.
                talk("rag_odd_old_man", at = oldMan)
                expectState(1)
                expectNotCarrying("rag_polished_goblin_bone")
                // The other seven, potted, then one use on the fire cleans them one by one.
                val rest = listOf("bear", "medium_frog", "ram", "unicorn", "monkey", "giant_rat", "giant_bat")
                for (bone in rest) {
                    // Each pot of vinegar is made for real: a jug of vinegar into an empty pot.
                    give("rag_vinegar")
                    give("pot_empty")
                    useOnHeld("rag_vinegar", "pot_empty", expectDialogue = false)
                    expectCarrying("rag_pot_vinegar")
                    give("rag_${bone}_bone")
                    useOnHeld("rag_${bone}_bone", "rag_pot_vinegar", expectDialogue = false)
                }
                useOnLoc("rag_pot_bear_bone", "fire", near = fire, radius = 0)
                for (bone in rest) expectCarrying("rag_polished_${bone}_bone")
                talk("rag_odd_old_man", at = oldMan)
                expectComplete()
            }
        )
}
