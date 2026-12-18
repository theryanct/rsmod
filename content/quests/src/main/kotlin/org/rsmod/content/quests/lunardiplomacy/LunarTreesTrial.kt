package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import kotlin.math.min
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Perceptive's logging race (OSRS Wiki quick guide: "Run
 * west and chop 20 logs, depositing them on your log pile"; first to twenty wins; he hands out a
 * bronze axe if you have none). Quest Helper: `lunar_tree_playing` 1 while the race is on,
 * `lunar_tree_prog` 1 once won.
 *
 * Your trees are the four west Dream trees, his the four east ones. Your deposited count lives in
 * `lunar_logcol`; each pile's look is its multivar (`lunar_logmulti_pl` / `lunar_logmulti_npc`,
 * stage = logs / 2, at most 9). `lunar_tree_intro` marks the first talk as done.
 *
 * Authored (not Wiki):
 * - his pace: [RIVAL_BATCH] logs every [RIVAL_TICKS] ticks from the start (20 after 180 ticks, 108
 *   s), worked out lazily from the start cycle whenever you chop, deposit or talk;
 * - your chopping: one log every [CHOP_TICKS] ticks, no roll, the trees never fall, until the
 *   inventory is full (20 logs about 80 ticks plus the walks: a steady player wins comfortably);
 * - his deposit chat ("He's collected...") is shown when you deposit, not mid-chop;
 * - the chop / full-inventory messages.
 */
@Singleton
class LunarTreesTrial
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val me: LunarMeFight,
) : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Trees
    override val built: Boolean = true

    private lateinit var dream: LunarHooks

    private class Rival(val start: Int, var shown: Int = 0)

    // transient: only the race's start cycle and the last count shown; a relog in the dream wakes
    // you (the race is cleared by reset() on the next entry), and a missing entry restarts his
    // count from now.
    private val rivals = WeakHashMap<Player, Rival>()

    override fun ScriptContext.bind(dream: LunarHooks) {
        this@LunarTreesTrial.dream = dream
        onNpcOpLabel(npcTypes, DreamNpcs.perceptive, "Talk-to") { talk(it) }
        onOpLoc1(TreesLocs.tree) { chop(it.loc) }
        // Multiloc piles: the "Deposit" op is on the shown children (shared by both piles), so
        // bind each base loc's op1.
        onOpLoc1(TreesLocs.pile_player) { depositOwn() }
        onOpLoc1(TreesLocs.pile_npc) { depositHis() }
    }

    // --- The Ethereal Perceptive --------------------------------------------------------------

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        if (vars[TreesVarBits.playing] == 1) {
            if (rivalWon()) return
            runQuestSection(
                npc,
                dream.dialogue,
                "Talking to the Ethereal Perceptive during the competition",
                speakers = dream.speakers,
            )
            return
        }
        val section =
            if (vars[TreesVarBits.intro] == 1) "Talking to the Ethereal Perceptive again"
            else "Talking to the Ethereal Perceptive"
        runStart(npc, section)
    }

    /**
     * The sections that can start the race. "again" and "Losing" point their "Ok, let's go!" at the
     * first talk's branch (Wiki `above`), so all share these hooks.
     */
    private suspend fun ProtectedAccess.runStart(npc: Npc?, section: String) {
        var go = false
        runQuestSection(
            npc,
            dream.dialogue,
            section,
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has no axe:" to { !hasAxe() },
                        "If the player has no inventory space:" to { inv.freeSpace() == 0 },
                    ),
                options =
                    mapOf(
                        "Ok, let's go!" to { vars[TreesVarBits.intro] = 1 },
                        "Not just yet." to { vars[TreesVarBits.intro] = 1 },
                    ),
                boxes =
                    mapOf(
                        "Go, go go!" to
                            {
                                go = true
                                false
                            }
                    ),
                actions = mapOf("continues" to { giveAxe() }),
            ),
            dream.speakers,
        )
        if (go) startRace()
    }

    private fun ProtectedAccess.giveAxe() {
        invAdd(inv, TreesObjs.bronze_axe)
    }

    private fun ProtectedAccess.hasAxe(): Boolean =
        player.hasToolOf(objTypes, content.woodcutting_axe)

    private fun ProtectedAccess.startRace() {
        if (trial.done(this)) return
        clearRace()
        vars[TreesVarBits.playing] = 1
        rivals[player] = Rival(mapClock)
    }

    // --- His pace -------------------------------------------------------------------------------

    /** His logs so far (also shown on his pile). */
    private fun ProtectedAccess.rivalCount(): Int {
        val rival = rivals.getOrPut(player) { Rival(mapClock) }
        val count = min(GOAL, RIVAL_BATCH * ((mapClock - rival.start) / RIVAL_TICKS))
        vars[TreesVarBits.pile_npc] = min(PILE_MAX, count / 2)
        return count
    }

    /** He got to twenty first: the race is over ("Ok, let's go!" starts it again). */
    private suspend fun ProtectedAccess.rivalWon(): Boolean {
        if (rivalCount() < GOAL) return false
        clearRace()
        runStart(null, "Losing the competition")
        return true
    }

    // --- Chopping -------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.chop(tree: BoundLocInfo) {
        // The Me fight's arena has Dream trees too: that part handles those chops.
        if (with(me) { chopDuringFight() }) return
        if (vars[TreesVarBits.playing] == 0) {
            runQuestSection(
                null,
                dream.dialogue,
                "Trying to cut the Dream tree before talking to the Ethereal Perceptive",
            )
            return
        }
        if (tree.coords.x >= MIDLINE_X) {
            runQuestSection(
                null,
                dream.dialogue,
                "Trying to chop his trees",
                speakers = dream.speakers,
            )
            return
        }
        if (rivalWon()) return
        if (!hasAxe()) {
            mes("You need an axe to chop down this tree.")
            return
        }
        if (inv.freeSpace() == 0) {
            mes("Your inventory is too full to hold any more logs.") // Authored (not Wiki).
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + CHOP_TICKS
            anim(seqs.human_woodcutting_bronze_axe)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + CHOP_TICKS
        } else if (actionDelay == mapClock) {
            invAdd(inv, TreesObjs.logs)
            mes("You get a dream log.") // Authored (not Wiki).
            actionDelay = mapClock + CHOP_TICKS
        }
        opLoc1(tree)
    }

    // --- The piles ------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.depositHis() {
        runQuestSection(null, dream.dialogue, "Depositing logs in his pile")
    }

    private suspend fun ProtectedAccess.depositOwn() {
        val playing = vars[TreesVarBits.playing] == 1
        if (playing && rivalWon()) return
        val count = if (playing) invTotal(inv, TreesObjs.logs) else 0
        val total = vars[TreesVarBits.logcol] + count
        if (count > 0) {
            invDel(inv, TreesObjs.logs, count)
            vars[TreesVarBits.logcol] = total
            vars[TreesVarBits.pile_player] = min(PILE_MAX, total / 2)
        }
        // The logs are in the pile: a chat closed over the deposit lines still wins the race (the
        // twentieth log is in), as a close over the winning lines does ([win]).
        var told = false
        commitOnClose(
            commit = {
                if (count > 0 && total >= GOAL && !told) {
                    vars[DreamVarBits.tree_prog] = 1
                    clearRace()
                    with(dream) { finishTrial(trial) }
                }
            }
        ) {
            runQuestSection(
                null,
                dream.dialogue,
                "Depositing logs in your own pile",
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player has no logs:" to { count == 0 },
                            "If the player has logs:" to { count > 0 },
                        ),
                    rewrites = {
                        it.replaceFirst("[number]", "$count").replaceFirst("[number]", "$total")
                    },
                ),
            )
            told = true
        }
        if (count == 0) return
        if (total >= GOAL) {
            win()
            return
        }
        // Authored (not Wiki): his deposits are reported here, when you deposit.
        val his = rivalCount()
        val rival = rivals.getValue(player)
        if (his > rival.shown) {
            rival.shown = his
            runQuestSection(
                null,
                dream.dialogue,
                "When the Ethereal Perceptive deposits logs",
                SimpleQuestHooks(rewrites = { it.replace("[number]", "$his") }),
                dream.speakers,
            )
        }
    }

    private suspend fun ProtectedAccess.win() {
        vars[DreamVarBits.tree_prog] = 1
        clearRace()
        commitOnClose(commit = { with(dream) { finishTrial(trial) } }) {
            runQuestSection(
                null,
                dream.dialogue,
                "Winning the competition",
                speakers = dream.speakers,
            )
        }
    }

    // --- Leaving / resets -----------------------------------------------------------------------

    override suspend fun ProtectedAccess.leaving(): Boolean {
        if (vars[TreesVarBits.playing] == 0) return true
        var leave = false
        runQuestSection(
            null,
            dream.dialogue,
            "Leaving the area before finishing the competition",
            SimpleQuestHooks(options = mapOf("That's ok." to { leave = true })),
        )
        if (leave) clearRace()
        return leave
    }

    override fun ProtectedAccess.reset() {
        clearRace()
    }

    private fun ProtectedAccess.clearRace() {
        vars[TreesVarBits.playing] = 0
        vars[TreesVarBits.logcol] = 0
        vars[TreesVarBits.pile_player] = 0
        vars[TreesVarBits.pile_npc] = 0
        val logs = invTotal(inv, TreesObjs.logs)
        if (logs > 0) invDel(inv, TreesObjs.logs, logs)
        rivals.remove(player)
    }

    private companion object {
        /** Wiki: first to twenty wins. */
        const val GOAL = 20
        const val PILE_MAX = 9

        /** West of this x are your trees, east of it his. */
        const val MIDLINE_X = 1760

        const val CHOP_TICKS = 4 // Authored (not Wiki).
        const val RIVAL_BATCH = 2 // Wiki: "Dat's two more logs from dem troys."
        const val RIVAL_TICKS = 18 // Authored (not Wiki).
    }
}

internal object TreesLocs : LocReferences() {
    val tree = find("lunar_dream_dream_tree")
    val pile_player = find("lunar_dream_logplay_multi")
    val pile_npc = find("lunar_dream_lognpc_multi")
}

internal object TreesObjs : ObjReferences() {
    val logs = find("lunar_dream_logs")
    val bronze_axe = find("bronze_axe")
}

internal object TreesVarBits : VarBitReferences() {
    val playing = find("lunar_tree_playing")
    val intro = find("lunar_tree_intro")
    val logcol = find("lunar_logcol")
    val pile_player = find("lunar_logmulti_pl")
    val pile_npc = find("lunar_logmulti_npc")
}
