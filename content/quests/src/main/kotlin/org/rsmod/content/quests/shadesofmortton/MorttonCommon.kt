package org.rsmod.content.quests.shadesofmortton

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.carries
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType

/* Shared by the Shades of Mort'ton scripts. */

/**
 * The quest's Wiki transcripts. Many "again" sections are menus of bare `above`/`below` options that
 * point at the same option elsewhere ("Talking to Razmire again" -> "Giving Razmire his shades");
 * those options get the referenced branch's nodes at load, so the menus say something.
 */
internal object SmDialogue {
    val quest: QuestDialogue by lazy {
        QuestDialogue.load(ShadesOfMortton::class.java, "shades_of_mortton").also { d ->
            resolve(d, "Curing Razmire")
            resolve(d, "Talking to him again before accepting to kill shades", "Curing Razmire")
            resolve(d, "Talking to him again", "Curing Ulsquire")
            resolve(d, "Talking to Ulsquire before giving Razmire 5 shade remains", "Curing Ulsquire")
            resolve(d, "Giving Razmire his shades")
            resolve(d, "Talking to Razmire again", "Giving Razmire his shades")
            resolve(d, "Talking with Ulsquire again", "Talking to Ulsquire before giving Razmire 5 shade remains")
            resolve(d, "Returning to Ulsquire before making sacred oil", "Talking to Ulsquire before giving Razmire 5 shade remains")
            resolve(d, "Returning to Razmire before making sacred oil", "Giving Razmire his shades")
            resolve(d, "Returning to Razmire after burning shade remains", "Giving Razmire his shades")
        }
    }

    val razmire: QuestDialogue by lazy {
        QuestDialogue.load(ShadesOfMortton::class.java, "razmire_keelgan").also { d ->
            resolve(d, "Using Serum 208 on him", "After Shades of Mort'ton")
        }
    }

    val ulsquire: QuestDialogue by lazy { QuestDialogue.load(ShadesOfMortton::class.java, "ulsquire_shauncy") }

    val local: QuestDialogue by lazy { QuestDialogue.load(ShadesOfMortton::class.java, "mort_ton_local") }

    private fun isAlias(option: Node.Option): Boolean {
        val only = option.children.singleOrNull() as? Node.Action ?: return false
        return only.tag.lowercase() in ALIAS_TAGS
    }

    private fun find(nodes: List<Node>, label: String): Node.Option? {
        for (node in nodes) {
            if (node is Node.Option && node.label == label && !isAlias(node)) return node
            find(node.children, label)?.let { return it }
        }
        return null
    }

    private fun resolve(dialogue: QuestDialogue, section: String, vararg sources: String) {
        val order = listOf(section) + sources
        fun walk(nodes: List<Node>) {
            for (node in nodes) {
                if (node is Node.Option && isAlias(node)) {
                    val source = order.firstNotNullOfOrNull { find(dialogue.section(it), node.label) } ?: continue
                    node.children.clear()
                    node.children.addAll(source.children)
                } else {
                    walk(node.children)
                }
            }
        }
        walk(dialogue.section(section))
    }

    private val ALIAS_TAGS = setOf("above", "below")
}

/**
 * Hooks for the Shades of Mort'ton transcripts: records the options picked (the converter turns the
 * store-opening and item-giving actions into empty tags, so callers act on the label after the
 * dialogue), sends the {{mes}} lines ([SM_MES]) to the chatbox, and notes `initial` (back to the
 * first menu, which the runner doesn't do) so [runHub] can show the menu again.
 */
internal class SmHooks(
    private val access: ProtectedAccess,
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    private val rewrites: Map<String, String> = emptyMap(),
) : QuestDialogueHooks {
    val picked = LinkedHashSet<String>()
    var last: String? = null
    var restart = false

    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        picked += label
        last = label
    }

    override suspend fun Dialogue.onBox(text: String): Boolean {
        val handler = boxes[text]
        if (handler != null && handler()) return true
        if (text in SM_MES) {
            access.mes(text) // Wiki {{mes}}
            return true
        }
        return false
    }

    override suspend fun Dialogue.onAction(tag: String) {
        if (tag.equals("initial", ignoreCase = true)) restart = true
    }

    override fun rewrite(text: String): String = rewrites[text] ?: text
}

internal val smSpeakers: Map<String, NpcType> by lazy {
    mapOf("Razmire Keelgan" to SmNpcs.razmire, "Ulsquire Shauncy" to SmNpcs.ulsquire)
}

/** Runs [section] of [dialogue]; an `initial` jump shows the section's first menu again. */
internal suspend fun ProtectedAccess.runHub(npc: Npc?, dialogue: QuestDialogue, section: String, hooks: SmHooks) {
    val nodes = dialogue.section(section)
    var pass = nodes
    repeat(MAX_RESTARTS) {
        hooks.restart = false
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, smSpeakers).run(this, pass) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, smSpeakers).run(this, pass) }
        }
        if (!hooks.restart) return
        // Back to the first menu: from the first option group on (skipping the greeting lines).
        val first = nodes.indexOfFirst { it is Node.Option || it is Node.Select }
        if (first < 0) return
        pass = nodes.drop(first)
    }
}

private const val MAX_RESTARTS = 8

/** The transcript's {{mes}} lines (game messages, not message boxes). */
internal val SM_MES: Set<String> =
    setOf(
        "You find nothing useful here.",
        "You search the table but find nothing.",
        "You make serum 207.",
        "That's one Shade!",
        "That's two Shades!",
        "That's three Shades!",
        "That's four Shades!",
        "That's all five Shades!",
        "The holy fire altar appears sanctified, it can now be lit!",
        "You are now allowed to light the holy fire altar.",
        "You carefully sanctify the oil in the sacred flame.",
        "You use the sacred oil on the logs and get pyre logs.",
        "You put some logs on the pyre.",
        "You place the shade's remains on the logs.",
    )

/* Per-player flags in `mortton_flags`. */

internal fun Player.smFlags(): Int = vars[SmVarps.flags]

internal fun Player.hasSmFlag(bit: Int): Boolean = (smFlags() and bit) != 0

internal fun Player.setSmFlag(bit: Int) {
    VarPlayerIntMapSetter.set(this, SmVarps.flags, smFlags() or bit)
}

/** Total doses of a potion family carried ([doses] index 0 = 1 dose). */
internal fun ProtectedAccess.dosesCarried(doses: List<ObjType>): Int =
    doses.withIndex().sumOf { (index, obj) -> invTotal(inv, obj) * (index + 1) }

/** Owns [obj] in the inventory, worn or in the bank. */
internal fun ProtectedAccess.smOwns(obj: ObjType): Boolean =
    carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0
