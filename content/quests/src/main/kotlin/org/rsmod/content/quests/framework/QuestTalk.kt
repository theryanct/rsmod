package org.rsmod.content.quests.framework

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.events.EventBus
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
 * QuestTalk.default(npcTypes, npcs.duke, RUNE_MYSTERIES, wants = { state == 0 }) { talkDuke(it) }
 * ```
 * A default that carries a quest's start or progress names that [QuestDef] and when it is wanted:
 * it then also joins the wanted list (a "Speak about <quest>" entry), so another quest that wants
 * the npc can't hide it (Priest in Peril's start behind Shield of Arrav at King Roald, Ryan live).
 * Call from `ScriptContext.startup()`; the first registration for an npc binds its Talk-to.
 */
public object QuestTalk {
    private class Handler(
        val quest: QuestDef,
        val wants: ProtectedAccess.() -> Boolean,
        val talk: suspend ProtectedAccess.(Npc) -> Unit,
    )

    private val handlers = HashMap<Int, MutableList<Handler>>()

    /**
     * The event bus the state below was bound on. This object outlives a game: a new one (each
     * integration test scope builds its own bus) starts from empty state, or a later scope would
     * skip binding Talk-to ([bindOnce]) and trip the "two default conversations" check
     * (CallFollowerTest's companion case). One bus in the live server: never resets there.
     */
    private var boundBus: EventBus? = null

    @Synchronized
    private fun ScriptContext.sameGame() {
        if (boundBus === eventBus) return
        boundBus = eventBus
        handlers.clear()
        defaults.clear()
        defaultQuests.clear()
        forwarded.clear()
        observers.clear()
        gates.clear()
    }
    private val defaults = HashMap<Int, suspend ProtectedAccess.(Npc) -> Unit>()

    public fun ScriptContext.register(
        npcTypes: NpcTypeList,
        npc: NpcType,
        quest: QuestDef,
        wants: ProtectedAccess.() -> Boolean,
        talk: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        sameGame()
        bindOnce(npcTypes, npc)
        handlers.getValue(npc.id) += Handler(quest, wants, talk)
        QuestAudit.record(QuestAudit.Kind.Npc, npc, "QuestTalk.register", quest)
    }

    /**
     * The npc's conversation when no quest wants the player. With [quest] and [wants] (both or
     * neither) it is also that quest's entry while [wants] holds, as if [register]ed: use it when
     * the default carries the quest's start or progress.
     */
    public fun ScriptContext.default(
        npcTypes: NpcTypeList,
        npc: NpcType,
        quest: QuestDef? = null,
        wants: (ProtectedAccess.() -> Boolean)? = null,
        talk: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        sameGame()
        require((quest == null) == (wants == null)) {
            "QuestTalk: default for npc ${npc.id} needs both quest and wants, or neither"
        }
        bindOnce(npcTypes, npc)
        check(npc.id !in defaults) { "QuestTalk: two default conversations for npc ${npc.id}" }
        defaults[npc.id] = talk
        if (quest != null && wants != null) {
            handlers.getValue(npc.id) += Handler(quest, wants, talk)
            defaultQuests[npc.id] = quest
        }
        QuestAudit.record(QuestAudit.Kind.Npc, npc, "QuestTalk.default", quest)
    }

    /**
     * What one Talk-to dispatch did, for SharedNpcTalkTest: the quests a "Speak about" menu
     * [offered] (empty when none was shown) and the conversation that [ran] (a quest name, or
     * [DEFAULT] for the npc's default), null when the menu was closed. Recording only.
     */
    public class Dispatch(public val npc: Int, public val offered: List<String>, public val ran: String?)

    /** The last [Dispatch] (recording only; no behaviour depends on it). */
    @Volatile
    public var lastDispatch: Dispatch? = null
        private set

    public fun clearLastDispatch() {
        lastDispatch = null
    }

    /**
     * Test-only (SharedNpcTalkTest): the quest name whose conversation a Talk-to runs (on an npc
     * that has one) regardless of its wants, to see what it says at a state it isn't offered.
     * Null outside that test (set and cleared around one probe).
     */
    @Volatile public var forced: String? = null

    /** The quest a tagged [default] belongs to, if it named one. */
    public fun defaultQuest(npc: Int): QuestDef? = defaultQuests[npc]

    private val defaultQuests = HashMap<Int, QuestDef>()

    /**
     * Runs [type]'s [default] conversation with [npc], if it has one: for a quest conversation
     * whose menu also lists the npc's ordinary options (One Small Favour's "Do you want to trade?").
     */
    public suspend fun ProtectedAccess.talkDefault(npc: Npc, type: NpcType) {
        defaults[type.id]?.invoke(this, npc)
    }

    /** Whether [type] has a [default] conversation. */
    public fun hasDefault(type: NpcType): Boolean = type.id in defaults

    /**
     * Runs [type]'s shared Talk-to with [npc] exactly as the op would (same quest pick and menu),
     * or "Nothing interesting happens." when no conversation wants the player. For a quest item
     * used on the npc: OSRS takes a hand-in by Use as well as by Talk-to (see [questTalk]).
     */
    public suspend fun ProtectedAccess.talkAs(npc: Npc, type: NpcType) {
        val any = handlers[type.id].orEmpty().any { it.wants(this) } || type.id in defaults
        if (any) dispatch(npc, type.id) else mes(constants.dm_default)
    }

    private val forwarded = HashSet<Int>()

    private val observers = HashMap<Int, MutableList<ProtectedAccess.(Npc) -> Unit>>()
    private val observerLogger = InlineLogger()

    /**
     * Runs [action] on every Talk-to with [npc], before whichever conversation the dispatch picks
     * (quest entry, menu or default): for a side effect of merely speaking to the npc, e.g. the
     * Varrock diary's "Speak to Haig Halen after obtaining at least 50 Kudos". No dialogue of its
     * own; safe to call from several modules. It binds nothing (world review): the npc must have a
     * QuestTalk register/default of its own ([unboundObservers] is checked in CI), so an observer can
     * never make a silent Talk-to. [npc] is the dispatch id (the spawned base, keyed like the
     * handlers): a multinpc child id never fires; register on the base or use [forwardBase].
     */
    @Suppress("UNUSED_PARAMETER")
    public fun ScriptContext.onTalk(npcTypes: NpcTypeList, npc: NpcType, action: ProtectedAccess.(Npc) -> Unit) {
        sameGame()
        observers.getOrPut(npc.id) { ArrayList() } += action
    }

    private val gates = HashMap<Int, suspend ProtectedAccess.(Npc) -> Boolean>()

    /**
     * A refusal checked before every Talk-to dispatch with [npc] (quest entries, menu, default and
     * [onTalk] observers alike): when [refuse] returns true it has answered the player itself and no
     * conversation runs, e.g. a stall owner who won't talk to a recent thief (StallOwnerRefusals).
     * It binds nothing: the npc's Talk-to comes from its own [register]/[default].
     */
    public fun ScriptContext.gate(npc: NpcType, refuse: suspend ProtectedAccess.(Npc) -> Boolean) {
        sameGame()
        check(npc.id !in gates) { "QuestTalk: two gates for npc ${npc.id}" }
        gates[npc.id] = refuse
    }

    /** Observed npc ids with no QuestTalk handler/default bound (must be empty after startup). */
    public fun unboundObservers(): List<Int> = observers.keys.filter { it !in handlers }

    /**
     * Npc op events key on the spawned (base) npc's id, so a multinpc base with no ops of its own
     * (e.g. `kinglathas`, whose `kinglathas_vis` child carries Talk-to) never reaches the
     * conversations registered on [vis]. This binds the base's op at [vis]'s Talk-to slot and runs
     * [vis]'s conversations from it. Safe to call from several quests.
     */
    public fun ScriptContext.forwardBase(npcTypes: NpcTypeList, base: NpcType, vis: NpcType) {
        sameGame()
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

    /**
     * Also runs [npc]'s shared Talk-to, and every other op of [npc], from up to [range] tiles with
     * line of sight, for an npc talked to over a rail/counter or through bars that no tile reaches
     * by walking (NpcReachSweepTest): flags it in [NpcBarriers] (engine-side, per npc). Safe to
     * call from several quests.
     */
    public fun ScriptContext.overBarrier(npcTypes: NpcTypeList, npc: NpcType, range: Int = 2) {
        sameGame()
        bindOnce(npcTypes, npc)
        NpcBarriers.across(npc, range)
    }

    /**
     * [overBarrier] for a world-spawned op-less multinpc [base] whose [vis] child carries Talk-to
     * (op events key on the spawned base): forwards the base's Talk-to to [vis]'s conversations
     * ([forwardBase]) and flags both across the barrier (PiP's Drezel behind his cell bars, Ryan:
     * REACH_REFUSED).
     */
    public fun ScriptContext.overBarrierBase(npcTypes: NpcTypeList, base: NpcType, vis: NpcType, range: Int = 2) {
        overBarrier(npcTypes, vis, range)
        forwardBase(npcTypes, base, vis)
        NpcBarriers.across(base, range)
    }

    private fun ScriptContext.bindOnce(npcTypes: NpcTypeList, npc: NpcType) {
        if (npc.id in handlers) return
        handlers[npc.id] = ArrayList()
        onNpcOpLabel(npcTypes, npc, "Talk-to") { target -> dispatch(target, npc.id) }
    }

    private suspend fun ProtectedAccess.dispatch(npc: Npc, id: Int) {
        if (gates[id]?.invoke(this, npc) == true) return
        // Each observer is isolated (world review): a diary bug never stops the conversation.
        observers[id]?.forEach { observer ->
            runCatching { observer(this, npc) }
                .onFailure { e -> observerLogger.error(e) { "SCRIPT_ERROR phase=quest-ontalk npc=${npc.id} ex=${e::class.simpleName}: ${e.message}" } }
        }
        val force = forced
        if (force != null) {
            // A quest may have several conversations on one npc (each for its own states): the one that wants this
            // state, else the first.
            val own = handlers[id].orEmpty().filter { it.quest.name == force }
            val handler = own.firstOrNull { it.wants(this) } ?: own.firstOrNull()
            if (handler != null) {
                lastDispatch = Dispatch(id, emptyList(), handler.quest.name)
                handler.talk(this, npc)
                return
            }
        }
        val order = BuiltQuests.all
        val wanted =
            handlers[id].orEmpty().filter { it.wants(this) }.sortedBy { order.indexOf(it.quest) }
        val fallback = defaults[id]
        when {
            wanted.isEmpty() -> {
                lastDispatch = Dispatch(id, emptyList(), if (fallback != null) DEFAULT else null)
                fallback?.invoke(this, npc)
            }
            wanted.size == 1 -> {
                lastDispatch = Dispatch(id, emptyList(), wanted.single().quest.name)
                wanted.single().talk(this, npc)
            }
            else -> {
                val choices = wanted.take(MAX_QUEST_CHOICES)
                val offered = choices.map { it.quest.name }
                val labels = offered.map { "Speak about $it" } + SOMETHING_ELSE
                lastDispatch = Dispatch(id, offered, null)
                var picked = -1
                startDialogue(npc) { picked = menu(labels) }
                val handler = choices.getOrNull(picked)
                when {
                    handler != null -> {
                        lastDispatch = Dispatch(id, offered, handler.quest.name)
                        handler.talk(this, npc)
                    }
                    picked == choices.size -> {
                        lastDispatch = Dispatch(id, offered, DEFAULT)
                        fallback?.invoke(this, npc)
                    }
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

    /** [Dispatch.ran] for the npc's default conversation. */
    public const val DEFAULT: String = "(default)"

    private const val MAX_QUEST_CHOICES = 4
    private const val SOMETHING_ELSE = "Something else"
}

/**
 * [QuestTalk.talkAs] for a hand-in used on a QuestTalk npc:
 * `onOpNpcU(npcs.doric, objs.clay) { questTalk(it.npc, npcs.doric) }`
 * (tools/quest-check/handin_use_on.py lists the hand-ins that still lack one).
 */
public suspend fun ProtectedAccess.questTalk(npc: Npc, type: NpcType) {
    with(QuestTalk) { talkAs(npc, type) }
}
