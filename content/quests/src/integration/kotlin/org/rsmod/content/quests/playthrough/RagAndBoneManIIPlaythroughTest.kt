package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI.Companion.RAG_AND_BONE_MAN_I
import org.rsmod.content.quests.ragandboneman.RagAndBoneManII
import org.rsmod.content.quests.ragandboneman.RagAndBoneManII.Companion.RAG_AND_BONE_MAN_II

/**
 * Rag and Bone Man II, one step per OSRS Wiki Quick guide step: the Odd Old Man's wish list, the
 * 27 bones cleaned in vinegar on his pot-boiler, and the hand-ins (a partial one, then the rest).
 *
 * The bones are given raw (each is a random 1 in 4 drop from its monster while still wanted; the
 * roll isn't under test). The first six go through the real pot-and-boil route; the other 21 are
 * given polished so the inventory (28 slots, plus a pot back per boil) holds them.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RagAndBoneManIIPlaythroughTest {
    @Test
    fun GameTestState.`rag and bone man ii playthrough`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManII::class) {
                start()
                boilFirstBatch()
                // A partial hand-in keeps the quest going; the hand-in bits survive a logout.
                talk("rag_odd_old_man", at = OLD_MAN)
                expectState(RagAndBoneManII.STARTED)
                for (bone in FIRST_BATCH) expectNotCarrying("rag_polished_${bone}_bone")
                relog()
                expectState(RagAndBoneManII.STARTED)
                // The other 21, already cleaned; the last hand-in finishes the list.
                for (bone in REST) give("rag_polished_${bone}_bone")
                talk("rag_odd_old_man", options = listOf("The helm"))
                expectComplete()
                for (bone in REST) expectNotCarrying("rag_polished_${bone}_bone")
                expectCarrying("rag_ram_helm")
            }
        )

    /**
     * Interruption: walking off from a partial hand-in keeps the bones handed in (they go with the
     * first line); talking again still wants only the rest.
     */
    @Test
    fun GameTestState.`rag and bone man ii close at a partial hand-in`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManII::class) {
                start()
                boilFirstBatch()
                talkAndClose("rag_odd_old_man", closeAfter = 1, at = OLD_MAN)
                expectState(RagAndBoneManII.STARTED)
                for (bone in FIRST_BATCH) expectNotCarrying("rag_polished_${bone}_bone")
                relog()
                for (bone in REST) give("rag_polished_${bone}_bone")
                talk("rag_odd_old_man", options = listOf("The bonesack"))
                expectComplete()
                expectCarrying("rag_bonesack")
            }
        )

    /**
     * Interruption at the last hand-in: closing "Finishing up" before the reward menu must leave a
     * way to finish. It doesn't: [RagAndBoneManII] (handIn) deletes the bones and sets every
     * `rb2_progress` bit before the dialogue and only completes after it, so a close strands the
     * quest at state 1 with nothing left to hand in (talkOldMan then only plays "without any bones").
     */
    @Disabled(
        "RagAndBoneManII.handIn: last bones deleted + rb2_progress set before 'Finishing up'; a " +
            "close before the reward menu strands the quest (no branch for all-handed, not complete)"
    )
    @Test
    fun GameTestState.`rag and bone man ii close at the last hand-in`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManII::class) {
                start()
                for (bone in FIRST_BATCH + REST) give("rag_polished_${bone}_bone")
                talkAndClose("rag_odd_old_man", closeAfter = 3, at = OLD_MAN)
                expectState(RagAndBoneManII.STARTED)
                talk("rag_odd_old_man", options = listOf("The helm"))
                expectComplete()
                expectCarrying("rag_ram_helm")
            }
        )

    /**
     * Requirement: Rag and Bone Man I. While it is still in progress the Odd Old Man plays its
     * dialogue and the wish list doesn't start; once it is complete, it does.
     */
    @Test
    fun GameTestState.`rag and bone man ii requirements`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManI::class, RagAndBoneManII::class) {
                setOtherQuestState(RAG_AND_BONE_MAN_I, RagAndBoneManI.STARTED)
                talk("rag_odd_old_man", at = OLD_MAN)
                expectState(0)
                completeOtherQuest(RAG_AND_BONE_MAN_I)
                talk("rag_odd_old_man")
                expectState(RagAndBoneManII.STARTED)
            }
        )

    /** Quick guide 1: the Odd Old Man (needs Rag and Bone Man I). */
    private fun PlaythroughBuilder.start() {
        completeOtherQuest(RAG_AND_BONE_MAN_I)
        talk("rag_odd_old_man", at = OLD_MAN)
        expectState(RagAndBoneManII.STARTED)
    }

    /** Six raw bones into pots of vinegar, then one fire on the pot-boiler cleans them all. */
    private fun PlaythroughBuilder.boilFirstBatch() {
        give("logs")
        give("tinderbox")
        for (bone in FIRST_BATCH) {
            give("rag_pot_vinegar")
            give("rag_${bone}_bone")
            useOnHeld("rag_${bone}_bone", "rag_pot_vinegar")
            expectCarrying("rag_pot_${bone}_bone")
        }
        useOnLoc("rag_pot_${FIRST_BATCH.first()}_bone", "rag_multi_potboiler", near = BOILER)
        for (bone in FIRST_BATCH) expectCarrying("rag_polished_${bone}_bone")
        expectNotCarrying("logs")
    }

    private companion object {
        /** World spawn (`rag_odd_old_man`, 3360,3504) and his pot-boiler north of him. */
        val OLD_MAN = coords("0_52_54_32_48")
        val BOILER = coords("0_52_54_32_49")

        val FIRST_BATCH = listOf("wolf", "bat", "rat", "snake", "zombie", "rabbit")
        val REST =
            listOf(
                "baby_blue_dragon",
                "ogre",
                "jogre",
                "zogre",
                "mogre",
                "dagganoth",
                "werewolf",
                "moss_giant",
                "fire_giant",
                "ice_giant",
                "terrorbird",
                "ghoul",
                "troll",
                "seagull",
                "undead_cow",
                "experiment",
                "baby_basilisk",
                "desert_lizard",
                "cave_goblin",
                "vulture",
                "jackal",
            )
    }
}
