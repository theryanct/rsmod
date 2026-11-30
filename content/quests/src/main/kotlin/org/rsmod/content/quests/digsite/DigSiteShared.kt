package org.rsmod.content.quests.digsite

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType

/* Shared by the Dig Site scripts. */

/** The Wiki transcripts (tools/quests/transcript_to_dialogue.py), loaded on first use. */
internal object DigDialogues {
    val quest by lazy { load("the_dig_site") }
    val terry by lazy { load("terry_balando") }
    val examiner by lazy { load("examiner") }
    val student by lazy { load("student") }
    val researcher by lazy { load("researcher") }
    val panning_guide by lazy { load("panning_guide") }
    val workman by lazy { load("digsite_workman") }
    val doug by lazy { load("doug_deeping") }
    val curator by lazy { load("curator_haig_halen") }

    private fun load(name: String): QuestDialogue = QuestDialogue.load(DigSite::class.java, name)
}

/**
 * Hooks for the Dig Site transcripts: like SimpleQuestHooks, but the transcripts' {{mes}} lines
 * ([DIG_MES]) go to the chatbox as game messages instead of a message box, and [anyOption] sees
 * every picked option (the exams count answers with it).
 */
internal class DigHooks(
    private val access: ProtectedAccess,
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val options: Map<String, suspend () -> Unit> = emptyMap(),
    private val boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    private val actions: Map<String, suspend () -> Unit> = emptyMap(),
    private val fallback: (String) -> Boolean = { false },
    private val anyOption: (String) -> Unit = {},
) : QuestDialogueHooks {
    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: fallback(text)

    override suspend fun Dialogue.onOption(label: String) {
        anyOption(label)
        options[label]?.invoke()
    }

    override suspend fun Dialogue.onBox(text: String): Boolean {
        val handler = boxes[text]
        if (handler != null && handler()) return true
        if (text in DIG_MES) {
            access.mes(text) // Wiki {{mes}}
            return true
        }
        return false
    }

    override suspend fun Dialogue.onAction(tag: String) {
        actions[tag]?.invoke()
    }

    override fun takesOver(tag: String): Boolean = tag in actions
}

/** The transcripts' {{mes}} lines (game messages, not message boxes). */
internal val DIG_MES: Set<String> =
    setOf(
        "You operate the winch.",
        "The bucket descends, but does not reach the bottom.",
        "You try to climb down the rope.",
        "You need an Agility level of 10 to squeeze down the shaft.",
        "You lower yourself into the shaft.",
        "You find yourself in a cavern...",
        "You tie the rope to the bucket.",
        "You put the lid back on the barrel just in case it's dangerous.",
        "You pour the compound over the bricks...",
        "You strike the tinderbox...",
        "Fizz...",
        "The expert hands the tray back to you.",
    )

/** Chatheads for transcript speakers when no npc is in the conversation (or another one talks). */
internal val digSpeakers: Map<String, NpcType> by lazy {
    mapOf(
        "Examiner" to DigNpcs.examiner,
        "Curator Haig Halen" to DigNpcs.curator,
        "Terry Balando" to DigNpcs.terry,
        "Doug Deeping" to DigNpcs.doug,
        "Panning guide" to DigNpcs.panning_guide,
        "Digsite workman" to DigNpcs.workman1,
        "Researcher" to DigNpcs.researcher,
    )
}

/**
 * Our stage (DigSite's consts) from Quest Helper's stored value (QH sync): QH 1 is the curator's
 * errand (stamped: `itcuratorletter` 1), 2-4 the three exams (ready for the third: its answer bits),
 * 5-7 the talisman, the winches (a workman has the invitation) and the explosives (poured), 8 the
 * wall blown.
 */
internal val ProtectedAccess.digStage: Int
    get() =
        DigSite.logical(
            player.questState(DIG_SITE),
            vars[DigVarBits.curator_letter] == 1,
            digBit(DigSite.B_L3_GREEN) && digBit(DigSite.B_L3_ORANGE) && digBit(DigSite.B_OPAL_GIVEN),
        )

internal fun ProtectedAccess.setDigStage(value: Int) {
    if (value == DigSite.STAMPED) VarPlayerIntMapSetter.set(player, DigVarBits.curator_letter, 1)
    val real = DigSite.real(value)
    // QH's 6 and 7 come from bits (the invitation, the compound): never step back below them.
    val now = player.questState(DIG_SITE)
    if (value == DigSite.PASSED_3 && now in 5..7) return
    player.setQuestState(DIG_SITE, real)
}

/** Bit [bit] of the server varp `dig_progress` (see the [DigSite] companion). */
internal fun ProtectedAccess.digBit(bit: Int): Boolean = (vars[DigVarps.progress] shr bit) and 1 == 1

internal fun ProtectedAccess.setDigBit(bit: Int, on: Boolean = true) {
    val value = vars[DigVarps.progress]
    val next = if (on) value or (1 shl bit) else value and (1 shl bit).inv()
    VarPlayerIntMapSetter.set(player, DigVarps.progress, next)
    // Quest Helper: 6 once a workman has the invitation (the winches), 7 once the compound is poured.
    if (!on) return
    val now = player.questState(DIG_SITE)
    if (bit == DigSite.B_SHAFTS && now == 5) player.setQuestState(DIG_SITE, 6)
    if (bit == DigSite.B_POURED && now in 5..6) player.setQuestState(DIG_SITE, 7)
}

internal fun ProtectedAccess.setDigVar(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(player, varbit, value)
}

/** In the inventory, worn or banked. */
internal fun ProtectedAccess.digOwns(obj: ObjType): Boolean =
    carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

internal fun ProtectedAccess.carriesAny(objs: List<ObjType>): ObjType? = objs.firstOrNull { carries(it) }

/** Runs one transcript section. */
internal suspend fun ProtectedAccess.digSection(
    npc: Npc?,
    dialogue: QuestDialogue,
    title: String,
    hooks: QuestDialogueHooks = DigHooks(this),
) {
    digNodes(npc, dialogue.section(title), hooks)
}

/** Runs transcript [nodes] (a filtered or partial section). */
internal suspend fun ProtectedAccess.digNodes(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks = DigHooks(this)) {
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, digSpeakers).run(this, nodes) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, digSpeakers).run(this, nodes) }
    }
}

/** The children of [section]'s top-level option [label] (not a nested one of the same label). */
internal fun QuestDialogue.topOption(section: String, label: String): List<Node> =
    section(section).filterIsInstance<Node.Option>().firstOrNull { it.label == label }?.children.orEmpty()

/**
 * A copy of these nodes without the options [keep] rejects (the Wiki's `{{topt|cond=...}}` options
 * that the converter can't express), and without menus left empty.
 */
internal fun List<Node>.keepOptions(keep: (String) -> Boolean): List<Node> {
    val kept = filter { it !is Node.Option || keep(it.label) }.map { it.copyKeeping(keep) }
    return kept.filterIndexed { index, node -> node !is Node.Select || kept.getOrNull(index + 1) is Node.Option }
}

private fun Node.copyKeeping(keep: (String) -> Boolean): Node {
    val copy =
        when (this) {
            is Node.Line -> Node.Line(speaker, text)
            is Node.Select -> Node.Select(title)
            is Node.Option -> Node.Option(label)
            is Node.Cond -> Node.Cond(text)
            is Node.Box -> Node.Box(text)
            is Node.Action -> Node.Action(tag)
        }
    copy.children += children.keepOptions(keep)
    return copy
}

/** Drops options with no Wiki answer (`{{topt|quest=no|...}}` stubs that belong to other talk). */
internal fun List<Node>.withoutStubOptions(): List<Node> = keepOptionNodes { it.children.isNotEmpty() }

private fun List<Node>.keepOptionNodes(keep: (Node.Option) -> Boolean): List<Node> {
    val labels = HashSet<String>()
    fun collect(nodes: List<Node>) {
        for (node in nodes) {
            if (node is Node.Option && keep(node)) labels += node.label
            collect(node.children)
        }
    }
    collect(this)
    return keepOptions { it in labels }
}
