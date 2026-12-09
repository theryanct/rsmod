package org.rsmod.content.quests.framework.spec

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Runs a quest spec (QUEST_SCHEMA.md) for the quest's own script, its Kotlin anchor:
 * ```
 * override fun ScriptContext.startup() { with(spec) { bind(IMP_CATCHER, "imp_catcher", ImpCatcher::class.java) } }
 * ```
 * Binding from the anchor keeps QuestAudit attribution, the playthrough's script list and
 * BuiltQuests unchanged. Names resolve against the type lists at bind time; anything the loader
 * doesn't build has already failed the load.
 */
public class QuestSpecRunner
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val statTypes: StatTypeList,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
) {
    /** One bound spec: the quest, its dialogue and its resolved obj sets. */
    private class Bound(
        val quest: QuestDef,
        val spec: QuestSpec,
        val anchor: Class<*>,
        val sets: Map<String, List<UnpackedObjType>>,
    ) {
        val dialogue: QuestDialogue by lazy { QuestDialogue.load(anchor, spec.dialogue) }
    }

    public fun ScriptContext.bind(quest: QuestDef, key: String, anchor: Class<*>) {
        val spec = QuestSpecs.load(key)
        val bound = Bound(quest, spec, anchor, spec.items.mapValues { (_, names) -> names.map(::obj) })
        if (spec.journal.isNotEmpty()) {
            JournalStages.register(quest) { player ->
                spec.journal.firstOrNull { rule -> rule.whenAll.all { test(bound, player, it) } }?.step
            }
        }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(quest) {
            for (item in spec.rewards.items) invAddOrDrop(objRepo, obj(item.obj), item.count)
            for (xp in spec.rewards.xp) {
                val stat = stat(xp.stat)
                statAdvance(stat, xp.amount * xpMods.get(player, stat))
            }
        }
        for (talk in spec.talks) {
            val useObjs = talk.useItems.flatMap { bound.sets[it] ?: listOf(obj(it)) }
            for (name in talk.npcs) {
                val npc = npc(name)
                onNpcOpLabel(npcTypes, npc, "Talk-to") { runTalk(bound, talk, it) }
                // Using a hand-in item on the npc runs the same conversation.
                for (o in useObjs) onOpNpcU(npc, o) { runTalk(bound, talk, it.npc) }
            }
        }
    }

    private suspend fun ProtectedAccess.runTalk(bound: Bound, talk: QuestSpec.Talk, npc: Npc) {
        val rule = talk.rules.firstOrNull { r -> r.whenAll.all { test(bound, player, it) } } ?: return
        val hooks =
            SimpleQuestHooks(
                conditions = talk.conditions.mapValues { (_, p) -> { test(bound, player, p) } },
                options = talk.options.mapValues { (_, actions) -> suspend { for (a in actions) act(bound, npc, a) } },
            )
        val authored = rule.authored
        if (authored != null) {
            startDialogue(npc) {
                val mood =
                    when (authored.mood) {
                        "happy" -> happy
                        "sad" -> sad
                        "angry" -> angry
                        "confused" -> confused
                        "shocked" -> shocked
                        "laugh" -> laugh
                        else -> neutral
                    }
                chatNpc(mood, authored.text)
            }
        } else {
            runQuestSection(npc, bound.dialogue, checkNotNull(rule.section), hooks)
        }
        for (a in rule.then) if (!act(bound, npc, a)) return
        for (after in rule.after) {
            if (!after.ifAll.all { test(bound, player, it) }) continue
            for (a in after.actions) if (!act(bound, npc, a)) return
            return
        }
    }

    /** A spec predicate (QUEST_SCHEMA.md); a leading `!` negates it. */
    private fun test(bound: Bound, player: Player, expr: String): Boolean {
        if (expr.startsWith("!")) return !test(bound, player, expr.substring(1))
        val state = player.questState(bound.quest)
        val arg = expr.substringAfter(':', "")
        return when {
            expr == "started" -> state > 0
            expr == "not_started" -> state == 0
            expr == "complete" -> state >= bound.quest.complete
            expr.startsWith("state") -> compare(state, expr.removePrefix("state"), bound.quest.complete)
            expr.startsWith("carries_all:") -> bound.set(arg).all { has(player, it, 1) }
            expr.startsWith("carries_any:") -> bound.set(arg).any { has(player, it, 1) }
            expr.startsWith("carries_none:") -> bound.set(arg).none { has(player, it, 1) }
            expr.startsWith("carries:") -> {
                val parts = arg.split(':')
                has(player, obj(parts[0]), parts.getOrNull(1)?.toInt() ?: 1)
            }
            else -> throw QuestSpecException("${bound.spec.key}: predicate '$expr' is not built")
        }
    }

    /** `=N`, `<N`, `>=N`, `<=N`, `>N`, ` in A..B` (N may be `complete`). */
    private fun compare(value: Int, rest: String, complete: Int): Boolean {
        val r = rest.trim()
        fun n(s: String): Int = if (s.trim() == "complete") complete else s.trim().toInt()
        return when {
            r.startsWith("in ") -> {
                val (a, b) = r.removePrefix("in ").split("..")
                value in n(a)..n(b)
            }
            r.startsWith(">=") -> value >= n(r.substring(2))
            r.startsWith("<=") -> value <= n(r.substring(2))
            r.startsWith(">") -> value > n(r.substring(1))
            r.startsWith("<") -> value < n(r.substring(1))
            r.startsWith("=") -> value == n(r.substring(1))
            else -> throw QuestSpecException("bad state comparison 'state$rest'")
        }
    }

    /** A spec action; false stops the rule (a `take` that finds the item gone). */
    private suspend fun ProtectedAccess.act(bound: Bound, npc: Npc, expr: String): Boolean {
        val arg = expr.substringAfter(':', "")
        when (expr.substringBefore(':')) {
            "set_state" -> player.setQuestState(bound.quest, arg.toInt())
            "take" -> {
                val parts = arg.split(':')
                val o = obj(parts[0])
                val count = parts.getOrNull(1)?.toInt() ?: 1
                if (!carries(o, count)) return false
                invDel(inv, o, count)
            }
            "take_all" -> {
                val set = bound.set(arg)
                if (!set.all { carries(it) }) return false
                for (o in set) invDel(inv, o)
            }
            "give" -> {
                val parts = arg.split(':')
                invAddOrDrop(objRepo, obj(parts[0]), parts.getOrNull(1)?.toInt() ?: 1)
            }
            "section" -> runQuestSection(npc, bound.dialogue, arg)
            // Rewards come from the QuestRewards hook bound above.
            "complete" -> completeQuest(bound.quest)
            "mes" -> mes(arg)
            else -> throw QuestSpecException("${bound.spec.key}: action '$expr' is not built")
        }
        return true
    }

    private fun has(player: Player, obj: UnpackedObjType, count: Int): Boolean = player.inv.count(obj) >= count

    private fun Bound.set(name: String): List<UnpackedObjType> =
        sets[name] ?: throw QuestSpecException("${spec.key}: no [items] set '$name'")

    private fun npc(name: String): UnpackedNpcType =
        npcTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no npc '$name'")

    private fun obj(name: String): UnpackedObjType =
        objTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no obj '$name'")

    private fun stat(name: String) =
        statTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no stat '$name'")
}
