package org.rsmod.content.quests.framework

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApNpc1
import org.rsmod.api.script.onApNpc2
import org.rsmod.api.script.onApNpc3
import org.rsmod.api.script.onApNpc4
import org.rsmod.api.script.onApNpc5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One "Talk-to" per npc shared by several quests (one handler per op, or startup throws): every
 * quest registers its conversation with a [wants] predicate, and the single binding picks:
 * - one handler that wants the player: straight into it;
 * - two or more: a "Speak about <quest>" menu (quest list order) plus "Something else", which runs
 *   the [default] conversation;
 * - none: the [default] one (e.g. Duke Horacio is Rune Mysteries' by default, Dragon Slayer's while
 *   you need his shield).
 *
 * ```
 * QuestTalk.register(npcTypes, npcs.duke, DRAGON_SLAYER, wants = { needsShield() }) {
 *     talkShield(it)
 * }
 * QuestTalk.default(npcTypes, npcs.duke) { talkDuke(it) }
 * ```
 * Call from `ScriptContext.startup()`; the first registration for an npc binds its Talk-to.
 */
public object QuestTalk {
    private class Handler(
        val quest: QuestDef,
        val wants: ProtectedAccess.() -> Boolean,
        val talk: suspend ProtectedAccess.(Npc) -> Unit,
    )

    private val handlers = HashMap<Int, MutableList<Handler>>()
    private val defaults = HashMap<Int, suspend ProtectedAccess.(Npc) -> Unit>()

    public fun ScriptContext.register(
        npcTypes: NpcTypeList,
        npc: NpcType,
        quest: QuestDef,
        wants: ProtectedAccess.() -> Boolean,
        talk: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        bindOnce(npcTypes, npc)
        handlers.getValue(npc.id) += Handler(quest, wants, talk)
        QuestAudit.record(QuestAudit.Kind.Npc, npc, "QuestTalk.register", quest)
    }

    public fun ScriptContext.default(
        npcTypes: NpcTypeList,
        npc: NpcType,
        talk: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        bindOnce(npcTypes, npc)
        check(npc.id !in defaults) { "QuestTalk: two default conversations for npc ${npc.id}" }
        defaults[npc.id] = talk
        QuestAudit.record(QuestAudit.Kind.Npc, npc, "QuestTalk.default")
    }

    /**
     * Runs [type]'s [default] conversation with [npc], if it has one: for a quest conversation
     * whose menu also lists the npc's ordinary options (One Small Favour's "Do you want to trade?").
     */
    public suspend fun ProtectedAccess.talkDefault(npc: Npc, type: NpcType) {
        defaults[type.id]?.invoke(this, npc)
    }

    private val forwarded = HashSet<Int>()

    /**
     * Npc op events key on the spawned (base) npc's id, so a multinpc base with no ops of its own
     * (e.g. `kinglathas`, whose `kinglathas_vis` child carries Talk-to) never reaches the
     * conversations registered on [vis]. This binds the base's op at [vis]'s Talk-to slot and runs
     * [vis]'s conversations from it. Safe to call from several quests.
     */
    public fun ScriptContext.forwardBase(npcTypes: NpcTypeList, base: NpcType, vis: NpcType) {
        if (!forwarded.add(base.id)) return
        bindOnce(npcTypes, vis)
        QuestAudit.record(QuestAudit.Kind.Npc, base, "QuestTalk.forwardBase -> ${vis.internalName}")
        val action: suspend ProtectedAccess.(Npc) -> Unit = { target -> dispatch(target, vis.id) }
        when (npcTypes[vis].op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1) {
            1 -> onOpNpc1(base) { action(it.npc) }
            2 -> onOpNpc2(base) { action(it.npc) }
            3 -> onOpNpc3(base) { action(it.npc) }
            4 -> onOpNpc4(base) { action(it.npc) }
            5 -> onOpNpc5(base) { action(it.npc) }
            else -> error("QuestTalk: npc ${vis.id} has no Talk-to op to forward")
        }
    }

    private val apBound = HashSet<Int>()

    /**
     * Also runs [npc]'s shared Talk-to from up to [range] tiles with line of sight (an ap trigger),
     * for an npc talked to over a rail/counter or through bars that no tile reaches by walking
     * (NpcReachSweepTest). Safe to call from several quests.
     */
    public fun ScriptContext.overBarrier(npcTypes: NpcTypeList, npc: NpcType, range: Int = 2) {
        bindOnce(npcTypes, npc)
        if (!apBound.add(npc.id)) return
        onNpcApLabel(npcTypes, npc, "Talk-to", range) { target -> dispatch(target, npc.id) }
    }

    /**
     * [overBarrier] for a world-spawned op-less multinpc [base] whose [vis] child carries Talk-to
     * (op/ap events key on the spawned base): binds the base's ap at [vis]'s Talk-to slot and runs
     * [vis]'s conversations from it (PiP's Drezel behind his cell bars, Ryan: REACH_REFUSED).
     */
    public fun ScriptContext.overBarrierBase(npcTypes: NpcTypeList, base: NpcType, vis: NpcType, range: Int = 2) {
        overBarrier(npcTypes, vis, range)
        if (!apBound.add(base.id)) return
        val action: suspend ProtectedAccess.(Npc) -> Unit = { target -> dispatch(target, vis.id) }
        when (npcTypes[vis].op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1) {
            1 -> onApNpc1(base) { if (isWithinApRange(it.npc, range)) action(it.npc) }
            2 -> onApNpc2(base) { if (isWithinApRange(it.npc, range)) action(it.npc) }
            3 -> onApNpc3(base) { if (isWithinApRange(it.npc, range)) action(it.npc) }
            4 -> onApNpc4(base) { if (isWithinApRange(it.npc, range)) action(it.npc) }
            5 -> onApNpc5(base) { if (isWithinApRange(it.npc, range)) action(it.npc) }
            else -> error("QuestTalk: npc ${vis.id} has no Talk-to op to forward")
        }
    }

    private fun ScriptContext.bindOnce(npcTypes: NpcTypeList, npc: NpcType) {
        if (npc.id in handlers) return
        handlers[npc.id] = ArrayList()
        onNpcOpLabel(npcTypes, npc, "Talk-to") { target -> dispatch(target, npc.id) }
    }

    private suspend fun ProtectedAccess.dispatch(npc: Npc, id: Int) {
        val order = BuiltQuests.all
        val wanted =
            handlers[id].orEmpty().filter { it.wants(this) }.sortedBy { order.indexOf(it.quest) }
        val fallback = defaults[id]
        when {
            wanted.isEmpty() -> fallback?.invoke(this, npc)
            wanted.size == 1 -> wanted.single().talk(this, npc)
            else -> {
                val choices = wanted.take(MAX_QUEST_CHOICES)
                val labels = choices.map { "Speak about ${it.quest.name}" } + SOMETHING_ELSE
                var picked = -1
                startDialogue(npc) { picked = menu(labels) }
                val handler = choices.getOrNull(picked)
                when {
                    handler != null -> handler.talk(this, npc)
                    picked == choices.size -> fallback?.invoke(this, npc)
                }
            }
        }
    }

    private suspend fun Dialogue.menu(labels: List<String>): Int =
        when (labels.size) {
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }

    private const val MAX_QUEST_CHOICES = 4
    private const val SOMETHING_ELSE = "Something else"
}
