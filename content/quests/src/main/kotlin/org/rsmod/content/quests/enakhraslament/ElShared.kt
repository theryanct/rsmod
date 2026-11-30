package org.rsmod.content.quests.enakhraslament

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.content.quests.enakhraslament.EnakhrasLament.Companion.ENAKHRAS_LAMENT
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType

/* Shared by the Enakhra's Lament scripts. */

/** The Wiki transcript (tools/quests/transcript_to_dialogue.py), loaded on first use. */
internal object ElDialogue {
    val quest by lazy { QuestDialogue.load(EnakhrasLament::class.java, "enakhras_lament") }
}

/** Chatheads for transcript speakers (cutscene voices, or a speaker other than the npc clicked). */
internal val elSpeakers: Map<String, NpcType> by lazy {
    mapOf(
        "Lazim" to ElNpcs.lazim,
        "Enakhra" to ElNpcs.enakhra,
        "Akthanakos" to ElNpcs.akth_freed,
        "Knight" to ElNpcs.knight,
        "Boneguard" to ElNpcs.akth_boneguard,
        "Freed Spirit" to ElNpcs.boneguard,
        "Pentyn" to ElNpcs.pentyn,
    )
}

/**
 * Our stage (EnakhrasLament's consts) from Quest Helper's stored value (QH sync): 10 is the whole
 * statue (sub-step in [ElVarps.statue_step]), 20 fallen / in the temple (`reallyamage`), 30-40 the
 * puzzles and top floor, 60 helping Akthanakos (the wall built once `largewall` is full).
 */
internal val ProtectedAccess.elStage: Int
    get() = EnakhrasLament.logical(player.questState(ENAKHRAS_LAMENT), vars[ElVarps.statue_step], vars[ElVarBits.reallyamage], vars[ElVarBits.largewall])

internal fun ProtectedAccess.setElStage(value: Int) {
    if (value in EnakhrasLament.STARTED..EnakhrasLament.HEAD_CONFIRMED) {
        VarPlayerIntMapSetter.set(player, ElVarps.statue_step, value)
    }
    if (value == EnakhrasLament.IN_TEMPLE) VarPlayerIntMapSetter.set(player, ElVarBits.reallyamage, 1)
    if (value == EnakhrasLament.HEAD_CHOSEN) VarPlayerIntMapSetter.set(player, ElVarBits.head_blurb, 1)
    player.setQuestState(ENAKHRAS_LAMENT, EnakhrasLament.real(value))
}

internal fun ProtectedAccess.elVar(varbit: VarBitType): Int = vars[varbit]

internal fun ProtectedAccess.setElVar(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(player, varbit, value)
}

/** In the inventory, worn or banked. */
internal fun ProtectedAccess.elOwns(obj: ObjType): Boolean =
    carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

/** Hooks with the transcript's stray template prefix ("blue|*sigh*") stripped. */
internal fun elHooks(
    conditions: Map<String, () -> Boolean> = emptyMap(),
    options: Map<String, suspend () -> Unit> = emptyMap(),
    boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    actions: Map<String, suspend () -> Unit> = emptyMap(),
): QuestDialogueHooks =
    SimpleQuestHooks(
        conditions = conditions,
        options = options,
        boxes = boxes,
        actions = actions,
        rewrites = { it.removePrefix("blue|") },
    )

/** Runs transcript [nodes] with [npc] (or with chatheads from [elSpeakers] only). */
internal suspend fun ProtectedAccess.elNodes(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks = elHooks()) {
    val resolved = nodes.pickVariants { random.of(it) }
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, elSpeakers).run(this, resolved) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, elSpeakers).run(this, resolved) }
    }
}

/** Runs one transcript section. */
internal suspend fun ProtectedAccess.elSection(npc: Npc?, title: String, hooks: QuestDialogueHooks = elHooks()) {
    elNodes(npc, ElDialogue.quest.section(title), hooks)
}

/**
 * The Wiki records random alternatives as options "Dialogue 1" / "Dialogue 2" / ...; keep one
 * picked at random (its children in place of the group, minus its "continues").
 */
internal fun List<Node>.pickVariants(pick: (Int) -> Int): List<Node> {
    val out = ArrayList<Node>()
    var index = 0
    while (index < size) {
        val node = this[index]
        if (node is Node.Option && node.label.startsWith("Dialogue ")) {
            val group = drop(index).takeWhile { it is Node.Option && it.label.startsWith("Dialogue ") }
            index += group.size
            val chosen = group[pick(group.size)]
            out += chosen.children.filterNot { it is Node.Action && it.tag == "continues" }.pickVariants(pick)
            continue
        }
        out += node.copyWith(node.children.pickVariants(pick))
        index++
    }
    return out
}

/** A copy of this node with [children]. */
internal fun Node.copyWith(children: List<Node>): Node {
    val copy =
        when (this) {
            is Node.Line -> Node.Line(speaker, text)
            is Node.Select -> Node.Select(title)
            is Node.Option -> Node.Option(label)
            is Node.Cond -> Node.Cond(text)
            is Node.Box -> Node.Box(text)
            is Node.Action -> Node.Action(tag)
        }
    copy.children += children
    return copy
}

/** These nodes with each option labelled [label] (at any depth) given [children] instead. */
internal fun List<Node>.replaceOption(label: String, children: List<Node>): List<Node> =
    map { node ->
        if (node is Node.Option && node.label == label) {
            node.copyWith(children)
        } else {
            node.copyWith(node.children.replaceOption(label, children))
        }
    }

/** These nodes without any option labelled [label] (at any depth). */
internal fun List<Node>.withoutOption(label: String): List<Node> =
    filterNot { it is Node.Option && it.label == label }.map { it.copyWith(it.children.withoutOption(label)) }

/** These nodes without the top-level options [drop] rejects. */
internal fun List<Node>.dropOptions(drop: (String) -> Boolean): List<Node> =
    filterNot { it is Node.Option && drop(it.label) }

/** The nodes from the first line (at any depth, searched depth-first) whose text is [text]. */
internal fun List<Node>.fromLine(text: String): List<Node> {
    for ((index, node) in withIndex()) {
        if (node is Node.Line && node.text == text) return drop(index)
        val inner = node.children.fromLine(text)
        if (inner.isNotEmpty()) return inner
    }
    return emptyList()
}
