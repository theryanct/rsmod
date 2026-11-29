package org.rsmod.content.quests.gardenoftranquillity

import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType

/** The Wiki transcript ("Transcript:Garden of Tranquillity"), loaded once. */
internal object GotqDialogue {
    val quest: QuestDialogue by lazy {
        QuestDialogue.load(GardenOfTranquillity::class.java, "garden_of_tranquillity")
    }

    /** "Transcript:Trellis (Varrock)". */
    val trellis: QuestDialogue by lazy { QuestDialogue.load(GardenOfTranquillity::class.java, "trellis") }

    /** Speakers of lines run without their npc (cutscenes, plinths, plant pots, the spade). */
    val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Queen Ellamaria" to GotqNpcs.queen,
            "Ellamaria" to GotqNpcs.queen,
            "King Roald" to GotqNpcs.king_cutscene,
            "Billy, a guard of Falador" to GotqNpcs.billy,
            "Bob, another guard of Falador" to GotqNpcs.bob,
            "Brother Althric" to GotqNpcs.althric,
        )
    }

    /** The children of the first `cond` in [section] whose text is [text] (depth-first). */
    fun cond(section: String, text: String): List<Node> {
        fun find(nodes: List<Node>): List<Node>? {
            for (node in nodes) {
                if (node is Node.Cond && node.text == text) return node.children
                find(node.children)?.let { return it }
            }
            return null
        }
        return find(quest.section(section)) ?: error("GotQ: section \"$section\" has no cond \"$text\"")
    }

    /** The nodes of [section]'s first option labelled [label], from its first [Node.Line] matching [from]. */
    fun tail(section: String, label: String, from: (Node) -> Boolean): List<Node> {
        val nodes = quest.branch(section, label)
        val start = nodes.indexOfFirst(from)
        check(start >= 0) { "GotQ: \"$label\" in \"$section\" has no such node" }
        return nodes.subList(start, nodes.size)
    }
}

/**
 * Transcript hooks for one conversation. Conditions are exact Wiki texts (unknown ones are false);
 * `[Charm]` options show only with the Ring of Charos(a) worn; [actions] keyed `""` run at the
 * Wiki's bare action markers (an item handed over, a stage set), [boxes] before a box is shown
 * (return `true` to replace it).
 */
internal class GotqHooks(
    private val access: ProtectedAccess,
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val options: Map<String, suspend Dialogue.() -> Unit> = emptyMap(),
    private val boxes: Map<String, suspend Dialogue.() -> Boolean> = emptyMap(),
    private val actions: Map<String, suspend Dialogue.() -> Unit> = emptyMap(),
    private val takeover: Set<String> = emptySet(),
    private val rewrites: (String) -> String = { it },
) : QuestDialogueHooks {
    override fun visible(label: String): Boolean = !label.startsWith(CHARM) || access.wearsCharm()

    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        options[label]?.invoke(this)
        gardenerReply(label)
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke(this) ?: false

    override suspend fun Dialogue.onAction(tag: String) {
        actions[tag]?.invoke(this)
    }

    override fun takesOver(tag: String): Boolean = tag in takeover

    override fun rewrite(text: String): String = rewrites(text)

    companion object {
        const val CHARM = "[Charm]"
    }
}

/** The gardeners' everyday options, which the Wiki transcript leaves blank. */
internal val GARDENER_OPTIONS =
    listOf(
        "Would you look after my crops for me?",
        "Can you give me any farming advice?",
        "Can you sell me something?",
        "That's all, thanks.",
    )

/** Authored replies (not Wiki) for [GARDENER_OPTIONS], in the style Fairytale I uses. */
internal suspend fun Dialogue.gardenerReply(label: String) {
    when (label) {
        "Would you look after my crops for me?" ->
            chatNpc(neutral, "Plant something in my patches first, then use Pay on me.") // Authored (not Wiki).
        "Can you give me any farming advice?" ->
            chatNpc(neutral, "Rake the weeds, add some compost and water your seedlings.") // Authored (not Wiki).
        "Can you sell me something?" ->
            chatNpc(neutral, "I can sell you a few things; use Trade on me.") // Authored (not Wiki).
        "That's all, thanks." -> chatNpc(neutral, "Goodbye then.") // Authored (not Wiki).
    }
}

/** Ring of Charos(a) worn: the [Charm] options. */
internal fun ProtectedAccess.wearsCharm(): Boolean = invTotal(worn, GotqObjs.ring_a) > 0

internal fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

internal fun ProtectedAccess.holds(obj: ObjType): Boolean = invTotal(inv, obj) > 0

/** In the inventory, worn or banked. */
internal fun ProtectedAccess.owns(obj: ObjType): Boolean =
    holds(obj) || wears(obj) || player.banked(obj)

internal fun Player.banked(obj: ObjType): Boolean = invMap[invs.bank]?.let { obj in it } ?: false

/** Either Ring of Charos, carried or worn (Brother Althric senses both). */
internal fun ProtectedAccess.carriesARing(): Boolean =
    holds(GotqObjs.ring) || wears(GotqObjs.ring) || holds(GotqObjs.ring_a) || wears(GotqObjs.ring_a)

/** Runs [nodes] in this dialogue with [hooks]. */
internal suspend fun Dialogue.play(hooks: QuestDialogueHooks, nodes: List<Node>) {
    QuestDialogueRunner(hooks, GotqDialogue.speakers).run(this, nodes)
}

internal suspend fun Dialogue.playSection(hooks: QuestDialogueHooks, section: String) =
    play(hooks, GotqDialogue.quest.section(section))

internal suspend fun Dialogue.playBranch(hooks: QuestDialogueHooks, section: String, option: String) =
    play(hooks, GotqDialogue.quest.branch(section, option))

/** A menu of [labels] (1-5); a single label is picked without a menu. */
internal suspend fun Dialogue.pick(labels: List<String>): String {
    val index =
        when (labels.size) {
            1 -> 0
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }
    return labels[index]
}

/** Starts a dialogue with [npc] (or without an npc, for a loc or item). */
internal suspend fun ProtectedAccess.converse(npc: Npc?, block: suspend Dialogue.() -> Unit) {
    if (npc != null) startDialogue(npc) { block() } else startDialogue { block() }
}
