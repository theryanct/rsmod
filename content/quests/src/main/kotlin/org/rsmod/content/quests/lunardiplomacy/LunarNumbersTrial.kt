package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Numerator's number sequences (OSRS Wiki "Communicating
 * in numbers", Quest Helper NumberChallenge). Talk to him for a sequence, then press the floating
 * numbers for its next two terms; six sequences complete the trial and he sends you back to the
 * centre. A wrong press starts a new sequence (no progress lost).
 *
 * Varbits (Quest Helper's): `lunar_num_intro` talked, `lunar_num_curseq` the current sequence
 * (0..15), `lunar_pt3_num_seq_n` which missing term is next (0 first, 1 second), `lunar_num_prog`
 * sequences done (6 = done).
 *
 * Wiki: "any progress made in the Dream World will be saved", so [reset] keeps `lunar_num_prog`
 * (and the current sequence) and only restarts the half-answered sequence from its first term.
 */
@Singleton
class LunarNumbersTrial
@Inject
constructor(private val npcTypes: NpcTypeList, private val locTypes: LocTypeList) : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Numbers
    override val built: Boolean = true

    override fun ScriptContext.bind(dream: LunarHooks) {
        onNpcOpLabel(npcTypes, DreamNpcs.numerator, "Talk-to") { talk(dream, it) }
        NumbersLocs.pads.forEachIndexed { digit, pad ->
            onLocOpLabel(locTypes, pad, "Press") { press(dream, digit) }
        }
    }

    override fun ProtectedAccess.reset() {
        vars[NumbersVarBits.seq_n] = 0
    }

    private suspend fun ProtectedAccess.talk(dream: LunarHooks, npc: Npc) {
        if (vars[NumbersVarBits.intro] == 0) {
            vars[NumbersVarBits.intro] = 1
            newSequence()
            runQuestSection(
                npc,
                dream.dialogue,
                "Talking to the Ethereal Numerator",
                sequenceHooks(shown(vars[NumbersVarBits.curseq])),
                dream.speakers,
            )
            return
        }
        val sofar = soFar()
        runQuestSection(
            npc,
            dream.dialogue,
            "Talking to Ethereal Numerator after receiving a sequence",
            sequenceHooks(sofar),
            dream.speakers,
        )
    }

    private suspend fun ProtectedAccess.press(dream: LunarHooks, digit: Int) {
        if (vars[NumbersVarBits.intro] == 0) {
            runQuestSection(
                null,
                dream.dialogue,
                "Trying to press numbers before talking to the Ethereal Numerator",
            )
            return
        }
        if (trial.done(this)) return
        val curseq = vars[NumbersVarBits.curseq]
        val step = vars[NumbersVarBits.seq_n]
        val expected = ANSWERS[curseq.coerceIn(ANSWERS.indices)][step.coerceIn(0, 1)]
        runQuestSection(
            null,
            dream.dialogue,
            "Press ${DIGIT_WORDS[digit]}",
            speakers = dream.speakers,
        )
        // State first, dialogue after: closing the result dialogue keeps what the press did.
        if (digit != expected) {
            newSequence()
            runQuestSection(
                null,
                dream.dialogue,
                "Picking the wrong number",
                sequenceHooks(shown(vars[NumbersVarBits.curseq])),
                dream.speakers,
            )
            return
        }
        if (step == 0) {
            vars[NumbersVarBits.seq_n] = 1
            runQuestSection(
                null,
                dream.dialogue,
                "Picking the first right number",
                sequenceHooks(soFar()),
                dream.speakers,
            )
            return
        }
        val done = vars[DreamVarBits.num_prog] + 1
        vars[DreamVarBits.num_prog] = done
        if (done >= LunarHooks.NUM_SEQUENCES) {
            vars[NumbersVarBits.seq_n] = 0
            commitOnClose({ with(dream) { finishTrial(trial) } }) {
                runQuestSection(
                    null,
                    dream.dialogue,
                    "Finishing the last sequence",
                    speakers = dream.speakers,
                )
            }
            return
        }
        newSequence()
        val left = LunarHooks.NUM_SEQUENCES - done
        val next = shown(vars[NumbersVarBits.curseq])
        runQuestSection(
            null,
            dream.dialogue,
            "Picking the second right number",
            SimpleQuestHooks(
                rewrites = { text ->
                    text
                        .replace("[sequence/sequences]", if (done == 1) "sequence" else "sequences")
                        .replaceFirst("[number]", done.toString())
                        .replaceFirst("[number]", left.toString())
                        .replace("[sequence]", next)
                }
            ),
            dream.speakers,
        )
    }

    /**
     * Wiki: the sequences repeat at random ("It is possible to get the same sequence more than
     * once").
     */
    private fun ProtectedAccess.newSequence() {
        vars[NumbersVarBits.curseq] = random.of(0, SEQUENCES.size - 1)
        vars[NumbersVarBits.seq_n] = 0
    }

    /** The current sequence with the terms already answered. */
    private fun ProtectedAccess.soFar(): String {
        val curseq = vars[NumbersVarBits.curseq].coerceIn(SEQUENCES.indices)
        val answered = ANSWERS[curseq].take(vars[NumbersVarBits.seq_n].coerceIn(0, 2))
        return (SEQUENCES[curseq] + answered).joinToString(", ")
    }

    private fun shown(curseq: Int): String =
        SEQUENCES[curseq.coerceIn(SEQUENCES.indices)].joinToString(", ")

    private fun sequenceHooks(sequence: String): SimpleQuestHooks =
        SimpleQuestHooks(rewrites = { it.replace("[sequence]", sequence) })

    private companion object {
        val DIGIT_WORDS =
            listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

        /**
         * Quest Helper NumberChallenge: `lunar_num_curseq` -> the two missing terms. The shown
         * terms are the Wiki table's, matched by answer; the pairs that share an answer (7/8: 3, 4
         * and 13/15: 5, 1) take one Wiki sequence each.
         */
        val ANSWERS: List<List<Int>> =
            listOf(
                listOf(7, 9),
                listOf(3, 7),
                listOf(6, 7),
                listOf(1, 5),
                listOf(2, 0),
                listOf(4, 5),
                listOf(1, 6),
                listOf(3, 4),
                listOf(3, 4),
                listOf(3, 6),
                listOf(3, 1),
                listOf(8, 9),
                listOf(4, 8),
                listOf(5, 1),
                listOf(5, 4),
                listOf(5, 1),
            )

        // Shown as the Wiki table writes them ("1, 3, 5"); the chat formatting is authored.
        val SEQUENCES: List<List<Int>> =
            listOf(
                listOf(1, 3, 5),
                listOf(1, 9, 2, 8),
                listOf(0, 1, 3, 4),
                listOf(1, 1, 1, 2, 1, 3, 1, 4),
                listOf(8, 6, 4),
                listOf(1, 2, 3),
                listOf(3, 4, 2, 5),
                listOf(
                    1,
                    1,
                    2,
                    2,
                    3,
                ), // Authored (not Wiki): which of 7/8 gets which 3, 4 sequence.
                listOf(1, 6, 2, 5),
                listOf(1, 4, 2, 5),
                listOf(9, 7, 5),
                listOf(2, 3, 5, 6),
                listOf(2, 6, 3, 7),
                listOf(7, 3, 6, 2), // Authored (not Wiki): which of 13/15 gets which 5, 1 sequence.
                listOf(9, 8, 7, 6),
                listOf(1, 1, 2, 3, 1, 1, 4),
            )
    }
}

internal object NumbersLocs : LocReferences() {
    val pads: List<LocType> =
        listOf(
            find("lunar_dream_number_0"),
            find("lunar_dream_number_1"),
            find("lunar_dream_number_2"),
            find("lunar_dream_number_3"),
            find("lunar_dream_number_4"),
            find("lunar_dream_number_5"),
            find("lunar_dream_number_6"),
            find("lunar_dream_number_7"),
            find("lunar_dream_number_8"),
            find("lunar_dream_number_9"),
        )
}

internal object NumbersVarBits : VarBitReferences() {
    val intro = find("lunar_num_intro")
    val curseq = find("lunar_num_curseq")
    val seq_n = find("lunar_pt3_num_seq_n")
}
