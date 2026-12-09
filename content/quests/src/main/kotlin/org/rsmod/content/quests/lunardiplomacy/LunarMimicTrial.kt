package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.player.events.PlayEmote
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Lunar Diplomacy dream trial "Anything you can do..." (OSRS Wiki quick guide, Quest Helper
 * `MimicChallenge`): talk to the Ethereal Mimic ("Suppose I may as well have a go."), click him and
 * copy the emote he performs; he teleports after each correct emote, and after five he sends you
 * back to the centre.
 *
 * Quest Helper's varbits: `lunar_emote_canmimic` 1 once talked into it, `lunar_emote_loc` 1..5 is
 * where he stands and so which emote he wants (1 Cry, 2 Bow, 3 Dance, 4 Wave, 5 Think, at Quest
 * Helper's points), `lunar_emote_prog` counts the correct emotes (done at 5).
 *
 * The player's emote is the emote tab's [PlayEmote] event (op1 or the looping op2 seq both count).
 *
 * Authored (not on the Wiki): the order of his spots (random, never the same spot twice running),
 * that he moves to his first spot and performs as soon as you agree, that a click on him mid-game
 * just repeats his emote (no dialogue), a wrong emote costs nothing, and he goes back to his spawn
 * once the trial is won (he is a shared world npc).
 */
@OptIn(InternalApi::class)
@Singleton
class LunarMimicTrial
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
    private val launcher: ProtectedAccessLauncher,
) : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Mimic
    override val built: Boolean = true

    private lateinit var dream: LunarHooks

    private val speakers: Map<String, NpcType>
        get() = dream.speakers + ("Ethereal Mimic" to MimicNpcs.mimic)

    override fun ScriptContext.bind(dream: LunarHooks) {
        this@LunarMimicTrial.dream = dream
        onNpcOpLabel(npcTypes, MimicNpcs.mimic, "Talk-to") { talkMimic(it) }
        onEvent<PlayEmote> { emoted(player, seq) }
    }

    override fun ProtectedAccess.reset() {
        if (vars[MimicVarBits.emote_prog] >= DONE) return
        vars[MimicVarBits.emote_prog] = 0
        vars[MimicVarBits.canmimic] = 0
        vars[MimicVarBits.loc] = 0
    }

    // --- Talking / clicking ---

    private suspend fun ProtectedAccess.talkMimic(npc: Npc) {
        if (vars[MimicVarBits.emote_prog] >= DONE) {
            mes("The Ethereal Mimic has nothing more to show you.") // Authored (not Wiki).
            return
        }
        val loc = vars[MimicVarBits.loc]
        if (vars[MimicVarBits.canmimic] == 1 && loc in 1..SPOTS) {
            // Wiki: "Click on him, then copy the emote that he performs."
            perform(npc, loc)
            return
        }
        var go = false
        runQuestSection(
            npc,
            dream.dialogue,
            "Talking to the Ethereal Mimic",
            SimpleQuestHooks(options = mapOf("Suppose I may as well have a go." to { go = true })),
            speakers,
        )
        if (!go) return
        vars[MimicVarBits.canmimic] = 1
        val first = random.of(1, SPOTS)
        vars[MimicVarBits.loc] = first
        moveTo(npc, spot(first))
        perform(npc, first)
    }

    /** He stays where he teleports to: his home moves too, or his wander walks him back. */
    private fun moveTo(npc: Npc, dest: CoordGrid) {
        npc.spawnCoords = dest
        npc.telejump(collision, dest)
    }

    private fun perform(npc: Npc, loc: Int) {
        npc.anim(emote(loc).first())
    }

    // --- The player's emote ---

    private fun emoted(player: Player, seq: SeqType) {
        if (player.vars[MimicVarBits.canmimic] != 1) return
        val loc = player.vars[MimicVarBits.loc]
        if (loc !in 1..SPOTS || player.vars[MimicVarBits.emote_prog] >= DONE) return
        if (player.questState(dream.quest) != LunarHooks.TRIALS) return
        val mimic = findMimic(player) ?: return
        val right = emote(loc).any { it.id == seq.id }
        // PlayEmote fires inside the emote's own (finished) access: answer in a fresh one.
        launcher.launchLenient(player) { if (right) rightEmote(mimic) else wrongEmote(mimic) }
    }

    private suspend fun ProtectedAccess.wrongEmote(npc: Npc) {
        runQuestSection(npc, dream.dialogue, "Using the wrong emote", speakers = speakers)
    }

    private suspend fun ProtectedAccess.rightEmote(npc: Npc) {
        val prog = vars[MimicVarBits.emote_prog] + 1
        vars[MimicVarBits.emote_prog] = prog
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "For the first right emote:" to { prog == 1 },
                        "For the second right emote:" to { prog == 2 },
                        "For the third right emote:" to { prog == 3 },
                        "For the forth right emote:" to { prog == 4 },
                        "For the fifth right emote:" to { prog >= DONE },
                    )
            )
        if (prog >= DONE) {
            vars[MimicVarBits.canmimic] = 0
            vars[MimicVarBits.loc] = 0
            // "Ok, back you go!": back to the centre even if the chat is closed part-way.
            commitOnClose({
                moveTo(npc, MIMIC_HOME)
                with(dream) { finishTrial(trial) }
            }) {
                runQuestSection(npc, dream.dialogue, "Using the correct emote", hooks, speakers)
            }
            return
        }
        val current = vars[MimicVarBits.loc]
        // Authored (not Wiki): a random other spot.
        val roll = random.of(1, SPOTS - 1)
        val next = if (roll >= current) roll + 1 else roll
        vars[MimicVarBits.loc] = next
        // Wiki: "He teleports after each correct emote."
        commitOnClose({ moveTo(npc, spot(next)) }) {
            runQuestSection(npc, dream.dialogue, "Using the correct emote", hooks, speakers)
        }
    }

    private fun findMimic(player: Player): Npc? {
        val id = npcTypes[MimicNpcs.mimic].id
        return npcRepo
            .findAll(ZoneKey.from(player.coords), 2)
            .filter { it.id == id && it.coords.level == player.coords.level }
            .filter { it.coords.chebyshevDistance(player.coords) <= EMOTE_RANGE }
            .minByOrNull { it.coords.chebyshevDistance(player.coords) }
    }

    companion object {
        const val DONE = 5
        const val SPOTS = 5
        const val EMOTE_RANGE = 15 // Authored (not Wiki): "near him" on his island.

        val MIMIC_HOME = CoordGrid(1770, 5070, 2) // His world spawn.

        /** Quest Helper's points per `lunar_emote_loc`. */
        fun spot(loc: Int): CoordGrid =
            when (loc) {
                1 -> CoordGrid(1769, 5058, 2)
                2 -> CoordGrid(1770, 5063, 2)
                3 -> CoordGrid(1772, 5070, 2)
                4 -> CoordGrid(1767, 5061, 2)
                else -> CoordGrid(1772, 5070, 2)
            }

        /** Quest Helper's emote per `lunar_emote_loc` (the emote tab's op1 and looping op2). */
        fun emote(loc: Int): List<SeqType> =
            when (loc) {
                1 -> listOf(seqs.emote_cry, seqs.emote_cry_loop)
                2 -> listOf(seqs.emote_bow, seqs.emote_bow_loop)
                3 -> listOf(seqs.emote_dance, seqs.emote_dance_loop)
                4 -> listOf(seqs.emote_wave, seqs.emote_wave_loop)
                else -> listOf(seqs.emote_think, seqs.emote_think_loop)
            }
    }
}

internal object MimicNpcs : NpcReferences() {
    val mimic = find("lunar_moon_dream_music_game_man")
}

internal object MimicVarBits : VarBitReferences() {
    val emote_prog = find("lunar_emote_prog")
    val canmimic = find("lunar_emote_canmimic")
    val loc = find("lunar_emote_loc")
}
