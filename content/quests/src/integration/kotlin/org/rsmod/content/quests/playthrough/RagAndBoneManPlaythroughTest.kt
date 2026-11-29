package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI.Companion.RAG_AND_BONE_MAN_I

/**
 * Rag and Bone Man I. The eight bones are given raw (their monsters' guaranteed drops are not
 * under test); one is potted from a jug of vinegar, the rest from ready pots of vinegar, then all
 * boiled on the Odd Old Man's pot-boiler and handed in: a partial hand-in, then the rest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RagAndBoneManPlaythroughTest {
    @Test
    fun GameTestState.`rag and bone man i playthrough`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_I, RagAndBoneManI::class) {
                val oldMan = coords("0_52_54_32_48") // 3360,3504
                val boiler = coords("0_52_54_32_49")
                // Quick guide 1: the Odd Old Man east of Varrock.
                talk("rag_odd_old_man", at = oldMan, options = listOf("Anything I can do to help?", "Yes"))
                expectState(1)
                // Vinegar into a pot, the goblin bone in, boiled (logs + tinderbox).
                give("rag_vinegar")
                give("pot_empty")
                useOnHeld("rag_vinegar", "pot_empty", expectDialogue = false)
                expectCarrying("rag_pot_vinegar")
                give("rag_goblin_bone")
                useOnHeld("rag_goblin_bone", "rag_pot_vinegar", expectDialogue = false)
                expectCarrying("rag_pot_goblin_bone")
                give("logs")
                give("tinderbox")
                useOnLoc("rag_pot_goblin_bone", "rag_multi_potboiler", near = boiler)
                expectCarrying("rag_polished_goblin_bone")
                // A partial hand-in keeps the quest going.
                talk("rag_odd_old_man", at = oldMan)
                expectState(1)
                expectNotCarrying("rag_polished_goblin_bone")
                // The other seven, potted and boiled in one go.
                val rest = listOf("bear", "medium_frog", "ram", "unicorn", "monkey", "giant_rat", "giant_bat")
                give("logs")
                for (bone in rest) {
                    give("rag_pot_vinegar")
                    give("rag_${bone}_bone")
                    useOnHeld("rag_${bone}_bone", "rag_pot_vinegar", expectDialogue = false)
                }
                useOnLoc("rag_pot_bear_bone", "rag_multi_potboiler", near = boiler)
                for (bone in rest) expectCarrying("rag_polished_${bone}_bone")
                talk("rag_odd_old_man", at = oldMan)
                expectComplete()
            }
        )
}
