package org.rsmod.content.quests.lunardiplomacy

// HOOK-owned (Lunar Diplomacy dream trial: the dice, LunarDiceTrial):
//   npc lunar_moon_dream_dice_game_man "Talk-to"   the Ethereal Fluke (calls the numbers)
//   quest_lunar_dice_{1..6}up_multi "Roll"          the six dice on his island

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial "A game of chance" (OSRS Wiki quick guide "Dicing", full guide; Quest
 * Helper ChanceChallenge): the Ethereal Fluke calls a number, and the player rolls the six dice on
 * his island until their top faces add up to it; five right answers win the trial.
 *
 * The dice are "not all that random" (Wiki): each one only flips between a face and its opposite
 * (opposite faces add up to 7), so the two centre dice are 1/6, the west dice 2/5 and the east dice
 * 3/4. Die k is the cache's `quest_lunar_dice_{k}up_multi`, its face kept in
 * `lunar_quest_dicepos{k}` as the multiloc index (index i shows face ((k - 1 + i) mod 6) + 1; index
 * 6 is the shaking die). Fresh dice show 1, 2, 3, 4, 5, 6 = 21, the Wiki's "When the puzzle resets,
 * the initial value will always come out to 21". `lunar_dice_curnum` holds the called number (0:
 * not talked to the Fluke yet; Quest Helper), `lunar_dice_prog` the right answers (done at 5, Quest
 * Helper's finishedChance).
 *
 * Authored (not Wiki): the number is any of the 19 sums 12..30 other than the dice's current total
 * (so a roll is always needed); the dice shake for two ticks; the dice keep their faces between
 * numbers (the Wiki's flip arithmetic works from the current total).
 */
@Singleton
class LunarDiceTrial @Inject constructor(private val npcTypes: NpcTypeList) : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Dice
    override val built: Boolean = true

    private lateinit var dream: LunarHooks

    private val speakers: Map<String, NpcType> by lazy {
        dream.speakers + ("Ethereal Fluke" to DiceNpcs.fluke)
    }

    override fun ScriptContext.bind(dream: LunarHooks) {
        this@LunarDiceTrial.dream = dream
        onNpcOpLabel(npcTypes, DiceNpcs.fluke, "Talk-to") { talkFluke(it) }
        for ((index, die) in DiceLocs.dice.withIndex()) {
            onOpLoc1(die) { roll(index) }
        }
    }

    // --- The Ethereal Fluke ---------------------------------------------------------------------

    private suspend fun ProtectedAccess.talkFluke(npc: Npc) {
        val first = vars[DiceVarBits.curnum] == 0
        if (first) vars[DiceVarBits.curnum] = nextNumber()
        val section =
            if (first) "Talking to the Ethereal Fluke" else "Talking to the Ethereal Fluke again"
        runQuestSection(npc, dream.dialogue, section, numberHooks(), speakers)
    }

    // --- The dice -------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.roll(index: Int) {
        val target = vars[DiceVarBits.curnum]
        if (target == 0) {
            runQuestSection(
                null,
                dream.dialogue,
                "Trying to roll dice before talking to the Ethereal Fluke",
            )
            return
        }
        val pos = DiceVarBits.pos[index]
        val flipped = indexOf(index, OPPOSITE - face(index, vars[pos]))
        vars[pos] = SHAKE
        delay(SHAKE_TICKS) // Authored (not Wiki): the shake's length.
        vars[pos] = flipped
        if (total() != target) return

        val prog = vars[DreamVarBits.dice_prog] + 1
        vars[DreamVarBits.dice_prog] = prog
        if (prog >= ANSWERS) {
            vars[DiceVarBits.curnum] = 0
            runQuestSection(null, dream.dialogue, "Finishing the dice puzzle", speakers = speakers)
            with(dream) { finishTrial(trial) }
            return
        }
        vars[DiceVarBits.curnum] = nextNumber()
        runQuestSection(null, dream.dialogue, "Getting the right number", numberHooks(), speakers)
    }

    /** The transcript's "[number]": the number the Fluke has called. */
    private fun ProtectedAccess.numberHooks(): SimpleQuestHooks {
        val number = vars[DiceVarBits.curnum]
        return SimpleQuestHooks(rewrites = { it.replace("[number]", number.toString()) })
    }

    /** Authored (not Wiki): uniform over 12..30 without the dice's current total (one roll). */
    private fun ProtectedAccess.nextNumber(): Int {
        val current = total()
        val roll = random.of(MIN_TOTAL, MAX_TOTAL - 1)
        return if (roll >= current) roll + 1 else roll
    }

    private fun ProtectedAccess.total(): Int =
        DiceVarBits.pos.indices.sumOf { face(it, vars[DiceVarBits.pos[it]]) }

    override fun ProtectedAccess.reset() {
        // A half-done game starts again on the next entry (fresh dice, the Fluke calls anew).
        if (trial.done(this)) return
        vars[DreamVarBits.dice_prog] = 0
        vars[DiceVarBits.curnum] = 0
        for (pos in DiceVarBits.pos) vars[pos] = 0
    }

    private companion object {
        const val ANSWERS = 5
        const val MIN_TOTAL = 12 // 1+1+2+2+3+3
        const val MAX_TOTAL = 30 // 6+6+5+5+4+4
        const val OPPOSITE = 7
        const val SHAKE = 6 // the multiloc's quest_lunar_dice_shake
        const val SHAKE_TICKS = 2

        /** Die [index] (0-based; die k = index + 1) at multiloc index [value]: its top face. */
        fun face(index: Int, value: Int): Int = (index + value.coerceIn(0, 5)) % 6 + 1

        /** The multiloc index that shows [face] on die [index]. */
        fun indexOf(index: Int, face: Int): Int = (face - 1 - index + 6) % 6
    }
}

internal object DiceNpcs : NpcReferences() {
    val fluke = find("lunar_moon_dream_dice_game_man")
}

internal object DiceLocs : LocReferences() {
    /** Die k = index k - 1 (Quest Helper: 1 centre west, 6 centre east, 5 NW, 2 SW, 4 NE, 3 SE). */
    val dice: List<LocType> =
        listOf(
            find("quest_lunar_dice_1up_multi"),
            find("quest_lunar_dice_2up_multi"),
            find("quest_lunar_dice_3up_multi"),
            find("quest_lunar_dice_4up_multi"),
            find("quest_lunar_dice_5up_multi"),
            find("quest_lunar_dice_6up_multi"),
        )
}

internal object DiceVarBits : VarBitReferences() {
    val curnum = find("lunar_dice_curnum")
    val pos: List<VarBitType> =
        listOf(
            find("lunar_quest_dicepos1"),
            find("lunar_quest_dicepos2"),
            find("lunar_quest_dicepos3"),
            find("lunar_quest_dicepos4"),
            find("lunar_quest_dicepos5"),
            find("lunar_quest_dicepos6"),
        )
}
