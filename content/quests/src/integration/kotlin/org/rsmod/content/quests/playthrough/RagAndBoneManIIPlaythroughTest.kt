package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI
import org.rsmod.content.quests.ragandboneman.RagAndBoneManI.Companion.RAG_AND_BONE_MAN_I
import org.rsmod.content.quests.ragandboneman.RagAndBoneManII
import org.rsmod.content.quests.ragandboneman.RagAndBoneManII.Companion.RAG_AND_BONE_MAN_II

/**
 * Rag and Bone Man II, one step per OSRS Wiki Quick guide step: the Odd Old Man's wish list, the
 * 27 bones cleaned in vinegar on a fire, and the hand-ins (a partial one, then the rest).
 *
 * The bones are given raw (each is a random 1 in 4 drop from its monster while still wanted; the
 * roll isn't under test). The first six go through the real pot-and-boil route, each pot of
 * vinegar made for real (a jug of vinegar poured into an empty pot: [RagAndBoneManI]'s handler,
 * loaded alongside); the other 21 are given polished and handed in over two talks so the
 * inventory (28 slots, plus an empty jug per pot and a pot back per boil) holds them.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RagAndBoneManIIPlaythroughTest {
    @Test
    fun GameTestState.`rag and bone man ii playthrough`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManI::class, RagAndBoneManII::class) {
                start()
                boilFirstBatch()
                // A partial hand-in keeps the quest going; the hand-in bits survive a logout.
                talk("rag_odd_old_man", at = OLD_MAN)
                expectState(RagAndBoneManII.STARTED)
                for (bone in FIRST_BATCH) expectNotCarrying("rag_polished_${bone}_bone")
                relog()
                expectState(RagAndBoneManII.STARTED)
                // The other 21, already cleaned: a second partial hand-in, then the last one
                // finishes the list.
                handInRestUpToLast()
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
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManI::class, RagAndBoneManII::class) {
                start()
                boilFirstBatch()
                talkAndClose("rag_odd_old_man", closeAfter = 1, at = OLD_MAN)
                expectState(RagAndBoneManII.STARTED)
                for (bone in FIRST_BATCH) expectNotCarrying("rag_polished_${bone}_bone")
                relog()
                handInRestUpToLast()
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

    /**
     * The journal mid-quest (Ryan: every step showed done and no bones were listed): with the wolf,
     * bat and rat bones handed in (rb2_progress bits 0-2) and an ogre bone in hand, the current
     * step is Fortunato's vinegar, then the pots once a pot of vinegar is held; the wish list
     * strikes the three handed in and lists the other 24 with their creature and place.
     */
    @Test
    fun GameTestState.`rag and bone man ii journal lists the bones still wanted`() =
        runPlaythrough(
            playthrough(RAG_AND_BONE_MAN_II, RagAndBoneManI::class, RagAndBoneManII::class) {
                start()
                setVarp("rb2_progress", 0b111)
                give("rag_ogre_bone")
                server("journal: Fortunato step, 3 struck, 24 listed") { player ->
                    val lines = QuestJournalText.render(player, RAG_AND_BONE_MAN_II.listRow)
                    check(current(lines).contains("Fortunato")) { "current step '${current(lines)}' in $lines" }
                    val struck = lines.filter { it.startsWith("<str>") && " - " in it }
                    for (want in listOf(
                        "<str>Wolf bone - Wolf (level 64), Feldip Hills or Rellekka</str>",
                        "<str>Bat wing - Bat, the limestone quarry by the Odd Old Man</str>",
                        "<str>Rat bone - Rat, Varrock Sewers or Lumbridge Castle</str>",
                    )) {
                        check(want in struck) { "missing struck '$want' in $struck" }
                    }
                    check(struck.size == 3) { "struck bones $struck" }
                    val listed = lines.filter { it.startsWith("<col=800000>") && "</col><col=000080> - " in it }
                    check(listed.size == 24) { "listed ${listed.size} bones: $listed" }
                    check("<col=800000>Ogre ribs</col><col=000080> - Ogre, Feldip Hills</col>" in listed) { "$listed" }
                    check(listed.any { it.startsWith("<col=800000>Jackal bone</col>") && "Kharidian Desert" in it })
                    check(listed.none { "Wolf bone" in it || "Bat wing" in it || "Rat bone" in it }) { "$listed" }
                }
                fillPot()
                server("journal: the bones into the pots") { player ->
                    val lines = QuestJournalText.render(player, RAG_AND_BONE_MAN_II.listRow)
                    check(current(lines).contains("Use all of the bones with your pots of vinegar")) {
                        "current step '${current(lines)}'"
                    }
                }
            }
        )

    /** The step's current (dark blue) line: the last one above the wish list. */
    private fun current(lines: List<String>): String {
        val list = lines.indexOfFirst { "wish list:" in it }.takeIf { it >= 0 } ?: lines.size
        return lines.take(list).lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "") ?: ""
    }

    /** Quick guide 1: the Odd Old Man (needs Rag and Bone Man I). */
    private fun PlaythroughBuilder.start() {
        completeOtherQuest(RAG_AND_BONE_MAN_I)
        talk("rag_odd_old_man", at = OLD_MAN)
        expectState(RagAndBoneManII.STARTED)
    }

    /** Six raw bones into pots of vinegar, then one use on a fire cleans them one by one (Wiki). */
    private fun PlaythroughBuilder.boilFirstBatch() {
        for (bone in FIRST_BATCH) {
            fillPot()
            give("rag_${bone}_bone")
            useOnHeld("rag_${bone}_bone", "rag_pot_vinegar")
            expectCarrying("rag_pot_${bone}_bone")
        }
        useOnLoc("rag_pot_${FIRST_BATCH.first()}_bone", "fire", near = FIRE, radius = 0)
        for (bone in FIRST_BATCH) expectCarrying("rag_polished_${bone}_bone")
    }

    /** A pot of vinegar made for real: a jug of vinegar (Fortunato's) poured into an empty pot. */
    private fun PlaythroughBuilder.fillPot() {
        give("rag_vinegar")
        give("pot_empty")
        useOnHeld("rag_vinegar", "pot_empty")
        expectCarrying("rag_pot_vinegar")
    }

    /**
     * The first [REST_FIRST_HALF] of [REST], polished, in a partial hand-in (the quest goes on),
     * then the rest given for the caller's final hand-in: 21 at once would overflow 28 slots next
     * to the six jugs and six pots left from [boilFirstBatch].
     */
    private fun PlaythroughBuilder.handInRestUpToLast() {
        for (bone in REST.take(REST_FIRST_HALF)) give("rag_polished_${bone}_bone")
        talk("rag_odd_old_man", at = OLD_MAN)
        expectState(RagAndBoneManII.STARTED)
        for (bone in REST.take(REST_FIRST_HALF)) expectNotCarrying("rag_polished_${bone}_bone")
        for (bone in REST.drop(REST_FIRST_HALF)) give("rag_polished_${bone}_bone")
    }

    private companion object {
        /**
         * World spawn (`rag_odd_old_man`, 3360,3504) and the fire north of him, where his pot-boiler
         * stood until the 18 November 2026 update.
         */
        val OLD_MAN = coords("0_52_54_32_48")
        val FIRE = coords("0_52_54_32_49")

        const val REST_FIRST_HALF = 11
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
