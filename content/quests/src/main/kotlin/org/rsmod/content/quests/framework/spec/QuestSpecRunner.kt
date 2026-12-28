package org.rsmod.content.quests.framework.spec

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.QuestDropItems
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.QuestDrops
import org.rsmod.content.quests.framework.blocks.QuestHazards
import org.rsmod.content.quests.framework.blocks.QuestTicks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.isQuestStarted
import org.rsmod.content.quests.framework.onLocApLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.stat.UnpackedStatType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Kotlin side of a spec's `hook:<name>` entries, registered by the quest's anchor and passed
 * to [QuestSpecRunner.bind]. Every hook a spec names must be registered (checked at bind).
 */
public class QuestSpecHooks {
    internal val actions = HashMap<String, suspend ProtectedAccess.(Npc?) -> Unit>()
    internal val predicates = HashMap<String, (Player) -> Boolean>()
    internal val rewrites = LinkedHashMap<String, (Player) -> String>()

    /**
     * A transcript placeholder (`[amount]`) and what stands for it in this quest's spec sections: each line's [token]
     * is replaced as it shows. A token in no section of the dialogue fails the bind.
     */
    public fun rewrite(token: String, block: (Player) -> String) {
        rewrites[token] = block
    }

    internal fun rewriter(player: Player): (String) -> String = { text ->
        rewrites.entries.fold(text) { acc, (token, value) -> if (token in acc) acc.replace(token, value(player)) else acc }
    }

    /** `hook:<name>` as an action: a fight, cutscene or puzzle. [Npc] is the rule's npc, if any. */
    public fun action(name: String, block: suspend ProtectedAccess.(Npc?) -> Unit) {
        actions[name] = block
    }

    /** `hook:<name>` as a predicate. */
    public fun predicate(name: String, block: (Player) -> Boolean) {
        predicates[name] = block
    }

    internal val locActions = HashMap<String, suspend ProtectedAccess.(BoundLocInfo) -> Unit>()

    /**
     * `hook:<name>` as an action that takes the clicked loc (a puzzle's plinth, a door by its tile):
     * `action("name", ClickedLoc) { loc -> ... }`. Only an `[[interact]]` loc rule may run it: one named anywhere else
     * fails the bind.
     */
    public fun action(name: String, @Suppress("UNUSED_PARAMETER") takes: ClickedLoc, block: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        locActions[name] = block
    }

    /** Marks an [action] that takes the clicked loc. */
    public object ClickedLoc

    internal val leaves = HashMap<String, (Player, QuestLeaveHooks.Moment) -> Unit>()

    /**
     * A `[quest.leave_hooks]` clean-up hook ([QuestLeaveHooks]): run as a player in the stages the spec states for it
     * logs out, logs in or dies, told which ([QuestLeaveHooks.Moment]; a hook may ignore it, v5 extension 11: a login
     * may start a `[quest.rounds]` round again, [startRound]). It only cleans up (frees a place, puts the player off
     * it, ends a round): it never sets a stage.
     */
    public fun leave(name: String, block: (Player, QuestLeaveHooks.Moment) -> Unit) {
        leaves[name] = block
    }

    /** Set by the bind: runs a `[quest.rounds]` round's list (true) or takes its spawns away (false). */
    internal var rounds: ((Player, String, Boolean) -> Unit)? = null

    /**
     * Starts `[quest.rounds]` round [name] for [player] (v5 extension 11): what they killed of it is forgotten and its
     * spawn: actions run; a spawn still alive stays (none twice). Only the spec's list runs: a name it lacks throws.
     */
    public fun startRound(player: Player, name: String) {
        checkNotNull(rounds) { "startRound('$name') before the spec is bound" }(player, name, true)
    }

    /** Ends round [name] for [player]: its spawns go and what they killed of it is forgotten (a death, a teleport). */
    public fun endRound(player: Player, name: String) {
        checkNotNull(rounds) { "endRound('$name') before the spec is bound" }(player, name, false)
    }
}

/**
 * The first of [hooks]' rewrites whose token is in no line of [dialogue] (a rewrite stands for a placeholder of the
 * transcript: one in no line is a typo), said as the bind's refusal; null if none.
 */
public fun rewriteMisuse(dialogue: QuestDialogue, hooks: QuestSpecHooks): String? {
    if (hooks.rewrites.isEmpty()) return null
    val text = StringBuilder()
    fun walk(nodes: List<QuestDialogue.Node>) {
        for (n in nodes) {
            if (n is QuestDialogue.Node.Line) text.append(n.text).append('\n')
            walk(n.children)
        }
    }
    for (title in dialogue.titles()) walk(dialogue.peek(title).orEmpty())
    return hooks.rewrites.keys.firstOrNull { it !in text }?.let { "rewrite '$it' is in no line" }
}

/**
 * The first entry of [spec]'s speakers tables (`[speakers]`, `[talk.speakers]`, `[interact.speakers]`) that names an
 * npc [isNpc] doesn't know, or a speaker who says no line of [dialogue] (a typo shows no chathead), said as the bind's
 * refusal; null if none.
 */
public fun speakersMisuse(spec: QuestSpec, dialogue: QuestDialogue, isNpc: (String) -> Boolean): String? {
    val tables =
        listOf("[speakers]" to spec.speakers) +
            spec.talks.map { "[talk.speakers]" to it.speakers } +
            spec.interacts.map { "[interact.speakers]" to it.speakers }
    for ((table, names) in tables) {
        for ((name, npc) in names) if (!isNpc(npc)) return "$table '$name': no npc '$npc'"
    }
    val named = tables.flatMap { it.second.keys }
    if (named.isEmpty()) return null
    val said = HashSet<String>()
    fun walk(nodes: List<QuestDialogue.Node>) {
        for (n in nodes) {
            if (n is QuestDialogue.Node.Line) said += n.speaker
            walk(n.children)
        }
    }
    for (title in dialogue.titles()) walk(dialogue.peek(title).orEmpty())
    return named.firstOrNull { it !in said }?.let { "[speakers] '$it' says no line in ${spec.dialogue}.dialogue" }
}

/**
 * The first `hook:` action of [spec] that is one of [hooks]' loc hooks ([QuestSpecHooks.ClickedLoc]) but is run
 * from somewhere with no clicked loc (a talk, an npc or held-item interact), said as the bind's refusal; null if none.
 */
public fun locHookMisuse(spec: QuestSpec, hooks: QuestSpecHooks): String? {
    if (hooks.locActions.isEmpty()) return null
    fun actions(rules: List<QuestSpec.TalkRule>, options: Map<String, List<String>>): List<String> =
        rules.flatMap { r -> r.then + r.after.flatMap { it.actions } } + options.values.flatten()
    val noLoc =
        spec.talks.flatMapIndexed { t, talk -> actions(talk.rules, talk.options).map { "talk[$t]" to it } } +
            spec.interacts.withIndex().filter { it.value.loc == null }
                .flatMap { (i, it) -> actions(it.rules, it.options).map { a -> "interact[$i]" to a } } +
            // A hand-in's then runs wherever its hand_in action is (a talk too): never with a loc for certain.
            spec.handIns.flatMap { h -> h.then.map { "hand_ins '${h.key}'" to it } }
    for ((where, a) in noLoc) {
        val name = a.takeIf { it.startsWith("hook:") }?.substringAfter(':') ?: continue
        if (name in hooks.locActions) return "$where runs loc hook '$name': only an [[interact]] loc rule has a loc for it"
    }
    return null
}

/**
 * The first mismatch of [spec]'s `[quest.leave_hooks]` and [hooks]' [QuestSpecHooks.leave] hooks, said as the bind's
 * refusal: a leave hook with no function behind it, a function the spec doesn't name there, or a leave hook run as a
 * `hook:` action or predicate (it is only ever called on a logout, a login or a death); null if none.
 */
public fun leaveHookMisuse(spec: QuestSpec, hooks: QuestSpecHooks): String? {
    spec.leaveHooks.keys.firstOrNull { it !in hooks.leaves }?.let { return "leave hook '$it' has no leave(\"$it\") behind it" }
    hooks.leaves.keys.firstOrNull { it !in spec.leaveHooks }?.let { return "leave(\"$it\") is not in [quest.leave_hooks]" }
    // Every part of a spec is a data class, so its text holds each `hook:<name>` any rule, option or condition runs.
    val used = Regex("hook:([a-z0-9_]+)").findAll(spec.toString()).map { it.groupValues[1] }.toSet()
    return spec.leaveHooks.keys.firstOrNull { it in used }?.let { "leave hook '$it' is run as hook:$it: a leave hook only runs on leaving" }
}

/**
 * Runs a quest spec (QUEST_SCHEMA.md) for the quest's own script, its Kotlin anchor:
 * ```
 * override fun ScriptContext.startup() { with(spec) { bind(IMP_CATCHER, "imp_catcher", ImpCatcher::class.java) } }
 * ```
 * Binding from the anchor keeps QuestAudit attribution, the playthrough's script list and
 * BuiltQuests unchanged. Names resolve against the type lists at bind time (a bad name fails the
 * boot); anything the loader doesn't build has already failed the load.
 */
public class QuestSpecRunner
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val statTypes: StatTypeList,
    private val varpTypes: VarpTypeList,
    private val varbitTypes: VarBitTypeList,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
    private val followers: Followers,
    private val tempSpawns: TempSpawns,
    private val hazards: QuestHazards,
    /** Its spotanims (the hazards'): every injector binds the map, not every one the spotanim list alone. */
    private val types: TypeListMap,
    private val questDrops: QuestDrops,
    private val diaries: AchievementDiaries,
    private val launcher: ProtectedAccessLauncher,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val ticks: QuestTicks,
) {
    /** One bound spec: the quest, its dialogue, its resolved obj sets and its hooks. */
    private class Bound(
        val quest: QuestDef,
        val spec: QuestSpec,
        val anchor: Class<*>,
        val sets: Map<String, List<UnpackedObjType>>,
        val hooks: QuestSpecHooks,
        /** [QuestSpec.speakers] resolved: the other speakers' chatheads in this quest's sections. */
        val speakers: Map<String, NpcType> = emptyMap(),
    ) {
        val dialogue: QuestDialogue by lazy { QuestDialogue.load(anchor, spec.dialogue) }

        /** The loc of the `[[interact]]` loc rule a player is running, for [QuestSpecHooks.ClickedLoc]. */
        val locs = java.util.WeakHashMap<Player, BoundLocInfo>()
    }

    /** The conversation parts a rule list runs with ([QuestSpec.Talk] or [QuestSpec.Interact]). */
    private class Rules(
        val rules: List<QuestSpec.TalkRule>,
        val conditions: Map<String, String>,
        val options: Map<String, List<String>>,
        val visible: Map<String, String>,
        /** The chatheads for this rule list's sections: the quest's `[speakers]`, then the talk's own. */
        val speakers: Map<String, NpcType>,
    )

    public fun ScriptContext.bind(
        quest: QuestDef,
        key: String,
        anchor: Class<*>,
        hooks: QuestSpecHooks = QuestSpecHooks(),
    ) {
        val spec = QuestSpecs.load(key)
        for (name in spec.hooks) {
            if (name !in hooks.actions && name !in hooks.predicates && name !in hooks.locActions && name !in hooks.leaves) {
                throw QuestSpecException("$key: hook '$name' is in [quest] hooks but the anchor registers none")
            }
        }
        // A loc hook needs the clicked loc: run from a talk, an npc or a held-item rule it would have none.
        locHookMisuse(spec, hooks)?.let { throw QuestSpecException("$key: $it") }
        leaveHookMisuse(spec, hooks)?.let { throw QuestSpecException("$key: $it") }
        fun npcNamed(npcName: String): NpcType? = npcTypes.values.firstOrNull { it.internalName == npcName }
        fun speakerNpcs(names: Map<String, String>): Map<String, NpcType> = names.mapValues { (_, npcName) -> npcNamed(npcName)!! }
        // An npc no type has is refused just below, once the dialogue (the bound's) can be read too.
        val speakers = speakerNpcs(spec.speakers.filterValues { npcNamed(it) != null })
        val bound = Bound(quest, spec, anchor, spec.items.mapValues { (_, names) -> names.map(::obj) }, hooks, speakers)
        speakersMisuse(spec, bound.dialogue) { npcNamed(it) != null }?.let { throw QuestSpecException("$key: $it") }
        val talkSpeakers = spec.talks.map { speakerNpcs(it.speakers) }
        val interactSpeakers = spec.interacts.map { speakerNpcs(it.speakers) }
        rewriteMisuse(bound.dialogue, hooks)?.let { throw QuestSpecException("$key: $it of ${spec.dialogue}.dialogue") }
        // Resume points: each marks line is said by its section, each from line exactly once.
        QuestSpecs.resumeErrors(spec, bound.dialogue).firstOrNull()?.let { throw QuestSpecException("$key: $it") }
        // Resolve every name now: a typo fails the boot, not the first player to reach it.
        spec.requirements.quests.forEach { questDef(it) }
        spec.requirements.skills.forEach { stat(it.stat) }
        spec.spawns.forEach { npc(it.npc) }
        spec.rewards.choice.forEach { obj(it.obj) }
        // Kept items (got mid-quest): `::questcomplete` tops them up, the real ending never grants them.
        if (spec.rewards.keep.isNotEmpty()) {
            val kept = spec.rewards.keep.map { QuestRewards.KeptItem(obj(it.obj), it.count, it.always) }
            QuestRewards.keepItems(quest, *kept.toTypedArray())
        }
        for (hand in spec.handIns) {
            for (item in hand.items) {
                obj(item.obj)
                val v = markVar(item.mark)
                if (varbitTypes.values.none { it.internalName == v } && varpTypes.values.none { it.internalName == v }) {
                    throw QuestSpecException("$key: [[hand_ins]] '${hand.key}' mark: no varbit or varp '$v'")
                }
            }
        }
        for (e in spec.external) {
            e.npc?.let { npc(it) }
            e.loc?.let { name -> locTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("$key: [[external]] no loc '$name'") }
        }
        // A quest item a monster drops is never noted (NotedDrops would drop a note no guard counts).
        for (o in spec.itemSources.filterValues { it.kind == "drop" }.keys + spec.drops.map { it.obj }) {
            QuestDropItems.register(obj(o).id)
        }
        for ((name, conditions) in spec.leaveHooks) {
            val applies = { player: Player -> conditions.all { test(bound, player, it) } }
            val block = hooks.leaves.getValue(name)
            QuestLeaveHooks.register(QuestLeaveHooks.Entry(quest, name, applies) { player, moment -> block(player, moment) })
        }
        // `owner_only` spawns (v5 ext 11): their type's one hit rule. A type another script binds a hit rule for
        // already (a boss spec's) can't take it: the game refuses the second binding as it starts.
        for (type in spec.spawns.filter { it.ownerOnly }.map { it.npc }.distinct()) {
            onModifyNpcHit(npc(type)) { tempSpawns.refuseHit(npc, hit) }
        }
        // `[quest.hazards]` (v5 ext 11): thrown at each player while its `when` holds (QuestHazards).
        for ((name, h) in spec.hazards) {
            fun spot(n: String) =
                types.spotanims.values.firstOrNull { it.internalName == n } ?: throw QuestSpecException("$key: hazard $name: no spotanim '$n'")
            val tile = spot(h.tileSpotanim)
            val land = h.landSpotanim?.let { spot(it) }
            val applies = { player: Player -> h.whenAll.all { test(bound, player, it) } }
            hazards.add(QuestHazards.Bound("$key:$name", h.every, h.landTicks, tile, land, h.damage, applies))
        }
        hooks.rounds = { player, name, start ->
            val actions = spec.rounds[name] ?: throw QuestSpecException("$key: no [quest.rounds] '$name'")
            val keys = actions.map { it.substringAfter(':') }
            tempSpawns.forget(player, keys)
            if (start) {
                for (a in actions) roundAction(bound, player, a)
            } else {
                keys.forEach { tempSpawns.despawn(player, it) }
            }
        }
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
        for (f in spec.followers) {
            val type = npc(f.npc)
            followers.persist(f.key, type) { player -> f.whenAll.all { test(bound, player, it) } }
        }
        for (d in spec.drops) {
            questDrops.register(npc(d.npc), obj(d.obj), { player -> d.whenAll.all { test(bound, player, it) } }, d.count)
        }
        for (k in spec.kills) {
            val type = npc(k.npc)
            onEvent<NpcKilledEvent> {
                if (npc.type.id != type.id) return@onEvent
                // The kill that runs counts itself for `killed:` (v5 ext 11), whichever handler of the event comes first.
                tempSpawns.noteKilled(npc)
                // An owner_only spawn's kill is its owner's only; else the player who got it (share: all who damaged it,
                // near), a personal spawn too (a helper who is its hero gets it, as before owner_only).
                val owner = tempSpawns.ownerOnlyOwnerOfKilled(npc)
                val credited = if (owner != null) players.filter { it.ownerKey == owner } else if (k.share) sharers(npc) else listOf(hero)
                for (player in credited) {
                    if (!k.whenAll.all { test(bound, player, it) }) continue
                    val lines = k.actions.filter { it.startsWith("section:") || it.startsWith("mes:") }
                    for (a in k.actions) if (a !in lines) killVar(bound, player, a)
                    if (lines.isNotEmpty()) {
                        val play: () -> Boolean = {
                            launcher.launch(player) {
                                val hooks = SimpleQuestHooks(conditions = k.conditions.mapValues { (_, p) -> { test(bound, player, p) } })
                                for (a in lines) act(bound, null, a, hooks)
                            }
                        }
                        val wait = k.wait
                        // Busy at the kill (a level-up's box, an interface): without wait the lines are lost; with it they
                        // play once the player is free, while its when holds, for at most its ticks.
                        // With wait, a player at 0 hitpoints at the kill waits too (a death on its way); without, as before.
                        val playedNow = if (wait != null && player.hitpoints <= 0) false else play()
                        if (!playedNow && wait != null) {
                            var left = wait.ticks
                            ticks.add {
                                if (!player.isSlotAssigned || left-- <= 0 || !wait.whenAll.all { test(bound, player, it) }) {
                                    false
                                } else {
                                    // At 0 hitpoints a death is coming (its queue may not have started yet): no chat then.
                                    player.isAccessProtected || player.hitpoints <= 0 || !play()
                                }
                            }
                        }
                    }
                }
            }
        }
        for ((t, talk) in spec.talks.withIndex()) {
            val rules = Rules(talk.rules, talk.conditions, talk.options, talk.visible, bound.speakers + talkSpeakers[t])
            val useObjs = talk.useItems.flatMap { bound.sets[it] ?: listOf(obj(it)) }
            // Talk-to goes through QuestTalk, so a spec shares an npc with other quests (hand-written
            // or spec'd) the way hand-written quests do: wanted while one of its rules applies and, with
            // [[talk]] wants, all of those hold as well.
            val wants: ProtectedAccess.() -> Boolean = { talk.wanted { test(bound, player, it) } }
            for (name in talk.npcs) {
                val npc = npc(name)
                if (npcTypes[npc].op.none { it.equals("Talk-to", ignoreCase = true) }) {
                    throw QuestSpecException("$key: npc '$name' has no Talk-to op")
                }
                with(QuestTalk) {
                    if (talk.default) {
                        default(npcTypes, npc, quest, wants) { runRules(bound, rules, it) }
                    } else {
                        register(npcTypes, npc, quest, wants) { runRules(bound, rules, it) }
                    }
                }
                // Using a hand-in item on the npc runs the same conversation (skipped, with a
                // warning, where another quest already binds that item on the npc).
                with(HandIns) { useOnTalk(npc, useObjs) { runRules(bound, rules, it) } }
            }
        }
        for ((n, i) in spec.interacts.withIndex()) {
            val rules = Rules(i.rules, i.conditions, i.options, emptyMap(), bound.speakers + interactSpeakers[n])
            val useObjs = i.use.flatMap { bound.sets[it] ?: listOf(obj(it)) }
            if (i.loc != null) {
                val loc = loc(i.loc)
                if (i.op != null && !onLocOpLabel(locTypes, loc, i.op) { atLoc(bound, it) { runRules(bound, rules, null) } }) {
                    throw QuestSpecException("$key: loc '${i.loc}' has no '${i.op}' op")
                }
                // v5 ext 10: the same op from up to ap tiles (line of sight), next to the walk-up bind.
                if (i.ap != null && i.op != null) onLocApLabel(locTypes, loc, i.op, i.ap) { atLoc(bound, it) { runRules(bound, rules, null) } }
                for (o in useObjs) onOpLocU(loc, o) { atLoc(bound, it.loc) { runRules(bound, rules, null) } }
            } else if (i.obj != null) {
                // v4: an item used on a held item, in either order (the engine binds both).
                val held = obj(i.obj)
                for (o in useObjs) {
                    try {
                        onOpHeldU(held, o) { runRules(bound, rules, null) }
                    } catch (e: IllegalStateException) {
                        throw QuestSpecException("$key: '${i.obj}' + '${o.internalName}' is already bound elsewhere (${e.message})")
                    }
                }
            } else {
                val npc = npc(checkNotNull(i.npc))
                if (i.op != null && !onNpcOpLabel(npcTypes, npc, i.op) { runRules(bound, rules, it) }) {
                    throw QuestSpecException("$key: npc '${i.npc}' has no '${i.op}' op")
                }
                for (o in useObjs) onOpNpcU(npc, o) { runRules(bound, rules, it.npc) }
            }
        }
    }

    /**
     * `[[kills]] share` (v5 ext 10): the online players with hero points on [npc] (they damaged it), still on its level
     * within [QuestSpecs.SHARE_RANGE] tiles, each once.
     */
    private fun sharers(npc: Npc): List<Player> {
        val damaged = npc.heroPoints.toMutableList().filter { it.points > 0 }.map { it.uuid }.toSet()
        return players.filter { p ->
            p.uuid in damaged && p.coords.level == npc.coords.level && p.coords.chebyshevDistance(npc.coords) <= QuestSpecs.SHARE_RANGE
        }
    }

    /** Runs [block] with [loc] as the player's clicked loc (for [QuestSpecHooks.ClickedLoc]); cleared after it. */
    private suspend fun ProtectedAccess.atLoc(bound: Bound, loc: BoundLocInfo, block: suspend ProtectedAccess.() -> Unit) {
        bound.locs[player] = loc
        try {
            block()
        } finally {
            bound.locs.remove(player)
        }
    }

    private suspend fun ProtectedAccess.runRules(bound: Bound, rules: Rules, npc: Npc?) {
        val rule = rules.rules.firstOrNull { r -> r.whenAll.all { test(bound, player, it) } } ?: return
        if (rule.start && !meetsRequirements(bound, player)) {
            val refuse = bound.spec.requirements.refuse
            if (refuse != null) {
                // The talk's own conditions pick the refusal's branch ("If the player does not meet ..."); no option
                // acts here, so a refused player can't start through a menu.
                val refusing =
                    SimpleQuestHooks(
                        conditions = rules.conditions.mapValues { (_, p) -> { test(bound, player, p) } },
                        visibility = rules.visible.mapValues { (_, p) -> { test(bound, player, p) } },
                        rewrites = bound.hooks.rewriter(player),
                    )
                runQuestSection(npc, bound.dialogue, refuse, refusing, rules.speakers)
            } else {
                // Authored (not Wiki): only when the transcript has no refusal section.
                mes("You don't meet the requirements to start ${bound.spec.name}.")
            }
            return
        }
        // An item the chat's options already took (consumed): the rule's effects follow even if the
        // chat is closed part-way, so closing never loses the item and leaves the quest behind.
        var consumed = false
        val hooks =
            SimpleQuestHooks(
                conditions = rules.conditions.mapValues { (_, p) -> { test(bound, player, p) } },
                options =
                    rules.options.mapValues { (_, actions) ->
                        suspend {
                            for (a in actions) {
                                // A hand_in consumes before its own chat, so a close inside it counts.
                                val before = consumed
                                if (a.startsWith("hand_in")) consumed = true
                                val took = act(bound, npc, a)
                                consumed = before || (took && (a.startsWith("take") || a.startsWith("hand_in")))
                            }
                        }
                    },
                visibility = rules.visible.mapValues { (_, p) -> { test(bound, player, p) } },
                rewrites = bound.hooks.rewriter(player),
                // Resume points: forward only, so a replayed line never sets the stage back.
                lines =
                    rule.marks.mapValues { (_, actions) ->
                        {
                            for (a in actions) {
                                val stage = a.substringAfter(':').toInt()
                                if (player.questState(bound.quest) < stage) player.setQuestState(bound.quest, stage)
                            }
                        }
                    },
            )
        val authored = rule.authored
        val section = rule.section
        // Opt-in: where the chat happens (a teleport into the scene's room), before its section.
        if (!runActions(bound, npc, rule.before, hooks)) return
        try {
            if (authored != null && npc != null) {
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
            } else if (section != null) {
                runQuestSection(npc, bound.dialogue, section, hooks, rules.speakers, from = rule.from, until = rule.until)
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            if (consumed) {
                for (a in rule.then) {
                    if (a.startsWith("section") || a.startsWith("hand_in")) continue
                    if (!act(bound, npc, a, hooks)) break
                }
            }
            throw e
        }
        if (!runActions(bound, npc, rule.then, hooks)) return
        for (after in rule.after) {
            if (!after.ifAll.all { test(bound, player, it) }) continue
            runActions(bound, npc, after.actions, hooks)
            return
        }
    }

    /**
     * Runs a rule's actions in order; false when one stops the rule. If the player closes a chat
     * (`section`) after an earlier action took an item, the rest of the actions still run (minus
     * their dialogue), so the quest moves with the item (closed mid-chat).
     */
    private suspend fun ProtectedAccess.runActions(
        bound: Bound,
        npc: Npc?,
        actions: List<String>,
        hooks: QuestDialogueHooks,
    ): Boolean {
        var took = false
        for ((i, a) in actions.withIndex()) {
            try {
                if (!act(bound, npc, a, hooks)) return false
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                // A hand_in consumes before its own chat, so a close inside it counts too.
                if (took || a.startsWith("hand_in")) {
                    for (rest in actions.drop(i + 1)) {
                        if (rest.startsWith("section") || rest.startsWith("hand_in")) continue
                        if (!act(bound, npc, rest, hooks)) break
                    }
                }
                throw e
            }
            if (a.startsWith("take") || a.startsWith("hand_in")) took = true
        }
        return true
    }

    private fun meetsRequirements(bound: Bound, player: Player): Boolean {
        val req = bound.spec.requirements
        if (req.quests.any { !player.isQuestComplete(questDef(it)) }) return false
        for (s in req.skills) {
            val stat = stat(s.stat)
            val level = if (s.boostable) player.stat(stat) else player.statBase(stat)
            if (level < s.level) return false
        }
        // From the stats, as the quests' own hooks check (Dream Mentor): the appearance's cached level
        // only moves when CombatLevelScript runs (SpecPlayer 12-09: staged 99s, still refused).
        if (PlayerSkillXP.calculateCombatLevel(player) < req.combat) return false
        return player.questPoints >= req.qp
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
            expr.startsWith("flag:") -> readVar(player, arg) != 0
            expr.startsWith("not_flag:") -> readVar(player, arg) == 0
            expr.startsWith("var:") -> {
                val name = arg.takeWhile { it.isLetterOrDigit() || it == '_' }
                compare(readVar(player, name), arg.removePrefix(name), bound.quest.complete)
            }
            expr.startsWith("quest:") -> player.isQuestComplete(questDef(arg))
            expr.startsWith("quest_started:") -> player.isQuestStarted(questDef(arg))
            expr.startsWith("skill:") || expr.startsWith("base:") -> {
                val name = arg.takeWhile { it.isLetterOrDigit() || it == '_' }
                val stat = stat(name)
                val level = if (expr.startsWith("base:")) player.statBase(stat) else player.stat(stat)
                compare(level, arg.removePrefix(name), bound.quest.complete)
            }
            expr.startsWith("follower:") -> followers.has(player, arg)
            expr.startsWith("killed:") -> tempSpawns.killed(player, arg)
            expr.startsWith("owns:") -> {
                val o = obj(arg)
                player.inv.count(o) + player.worn.count(o) + (player.invMap[invs.bank]?.count(o) ?: 0) > 0
            }
            expr.startsWith("wears:") -> player.worn.count(obj(arg)) > 0
            expr == "inv_space" || expr.startsWith("inv_space:") -> player.inv.freeSpace() >= (arg.toIntOrNull() ?: 1)
            expr.startsWith("at:") -> {
                val a = QuestSpecs.parseArea(arg) ?: throw QuestSpecException("${bound.spec.key}: bad area '$expr'")
                val c = player.coords
                c.x in a[0]..a[2] && c.z in a[1]..a[3] && (a[4] < 0 || c.level == a[4])
            }
            expr.startsWith("handed:") -> {
                val hand = bound.handIn(arg.substringBefore(':'))
                val only = arg.substringAfter(':', "")
                hand.items.filter { only.isEmpty() || it.obj == only }.all { marked(player, it) }
            }
            expr.startsWith("handing:") -> handing[player] == arg
            expr.startsWith("can_hand_in:") -> bound.handIn(arg).items.any { !marked(player, it) && has(player, obj(it.obj), 1) }
            expr.startsWith("hook:") ->
                bound.hooks.predicates[arg]?.invoke(player)
                    ?: throw QuestSpecException("${bound.spec.key}: no predicate hook '$arg'")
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
            else -> throw QuestSpecException("bad comparison '$rest'")
        }
    }

    /** A spec action; false stops the rule (a `take` that finds the item gone). */
    /** [hooks]: the rule's conversation (its conditions/options also apply to sections run here). */
    private suspend fun ProtectedAccess.act(
        bound: Bound,
        npc: Npc?,
        expr: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ): Boolean {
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
            "section" -> runQuestSection(npc, bound.dialogue, arg, hooks, bound.speakers)
            // Rewards come from the QuestRewards hook bound above.
            "complete" -> completeQuest(bound.quest)
            "mes" -> mes(arg)
            "set_flag" -> writeVar(player, arg, 1)
            "clear_flag" -> writeVar(player, arg, 0)
            "set_var" -> writeVar(player, arg.substringBefore('='), arg.substringAfter('=').toInt())
            "add_var" -> {
                val name = arg.takeWhile { it != '+' && it != '-' }
                writeVar(player, name, readVar(player, name) + arg.removePrefix(name).toInt())
            }
            "hand_in" -> {
                val hand = bound.handIn(arg)
                val ready = hand.items.filter { !marked(player, it) && carries(obj(it.obj)) }
                if (ready.isEmpty()) return false
                for (item in if (hand.perTalk > 0) ready.take(hand.perTalk) else ready) {
                    invDel(inv, obj(item.obj))
                    mark(player, item)
                    // transient: which item the section is about (handing:<obj>), cleared after it.
                    handing[player] = item.obj
                    try {
                        item.section?.let { runQuestSection(npc, bound.dialogue, it, hooks, bound.speakers) }
                    } finally {
                        handing.remove(player)
                    }
                }
                if (hand.items.all { marked(player, it) }) {
                    hand.last?.let { runQuestSection(npc, bound.dialogue, it, hooks, bound.speakers) }
                    for (a in hand.then) if (!act(bound, npc, a, hooks)) break
                } else {
                    hand.another?.let { runQuestSection(npc, bound.dialogue, it, hooks, bound.speakers) }
                }
            }
            "spawn" -> spawnFor(bound, player, arg)
            "despawn" -> tempSpawns.despawn(player, arg)
            "follow" -> followers.start(player, arg, npc(bound.spec.followers.first { it.key == arg }.npc))
            "unfollow" -> followers.stop(player, arg)
            "tele" -> {
                val (x, z, level) = arg.split(',').map { it.trim().toInt() }
                telejump(CoordGrid(x, z, level))
            }
            "xp" -> {
                val stat = stat(arg.substringBefore(':'))
                statAdvance(stat, arg.substringAfter(':').toDouble() * xpMods.get(player, stat))
            }
            "diary" -> diaries.complete(player, DiaryTask.valueOf(arg))
            "hook" -> {
                val locHook = bound.hooks.locActions[arg]
                if (locHook != null) {
                    locHook(bound.locs[player] ?: throw QuestSpecException("${bound.spec.key}: loc hook '$arg' ran without a loc"))
                } else {
                    val hook = bound.hooks.actions[arg] ?: throw QuestSpecException("${bound.spec.key}: no action hook '$arg'")
                    hook(npc)
                }
            }
            else -> throw QuestSpecException("${bound.spec.key}: action '$expr' is not built")
        }
        return true
    }

    /** A `[[kills]]` var action, for the hero at once (no dialogue needed): a `set_state` only moves the stage forward. */
    private fun killVar(bound: Bound, player: Player, expr: String) {
        val arg = expr.substringAfter(':', "")
        when (expr.substringBefore(':')) {
            "set_state" -> if (player.questState(bound.quest) < arg.toInt()) player.setQuestState(bound.quest, arg.toInt())
            "set_flag" -> writeVar(player, arg, 1)
            "clear_flag" -> writeVar(player, arg, 0)
            "set_var" -> writeVar(player, arg.substringBefore('='), arg.substringAfter('=').toInt())
            "add_var" -> {
                val name = arg.takeWhile { it != '+' && it != '-' }
                writeVar(player, name, readVar(player, name) + arg.removePrefix(name).toInt())
            }
            "spawn", "despawn" -> roundAction(bound, player, expr)
            // At once, out of the kill's place; not a player dying as it lands (their respawn puts them somewhere), nor
            // one who is gone.
            "tele" -> {
                if (players.none { it === player } || player.hitpoints <= 0) return
                val (x, z, level) = arg.split(',').map { it.trim().toInt() }
                PathingEntityCommon.telejump(player, collision, CoordGrid(x, z, level))
            }
            else -> throw QuestSpecException("${bound.spec.key}: action '$expr' can't run on a kill")
        }
    }

    /**
     * A kill's or a round's spawn:/despawn: (v5 ext 11) for [player], who needs no dialogue for it; nothing for a player
     * who is gone (a logout in the same tick as the kill: their spawns went with them).
     */
    private fun roundAction(bound: Bound, player: Player, expr: String) {
        val arg = expr.substringAfter(':')
        if (players.none { it === player }) return
        when (expr.substringBefore(':')) {
            "spawn" -> spawnFor(bound, player, arg, keep = true)
            "despawn" -> tempSpawns.despawn(player, arg)
            else -> throw QuestSpecException("${bound.spec.key}: action '$expr' can't run in a round")
        }
    }

    /** [key]'s `[[spawns]]` npc for [player]; [keep]: a round's or a kill's, which comes back if it despawns unkilled. */
    private fun spawnFor(bound: Bound, player: Player, key: String, keep: Boolean = false) {
        val s = bound.spec.spawns.first { it.key == key }
        tempSpawns.spawn(
            player, s.key, npc(s.npc), CoordGrid(s.at[0], s.at[1], s.at[2]), s.lifetime,
            attack = s.attack, aggro = s.aggroRange, keep = keep || s.keep, ownerOnly = s.ownerOnly,
        )
    }

    /** A var by name: varbit first (most quest flags), then varp. */
    private fun readVar(player: Player, name: String): Int {
        varbitTypes.values.firstOrNull { it.internalName == name }?.let { return player.vars[it] }
        varpTypes.values.firstOrNull { it.internalName == name }?.let { return player.vars[it] }
        throw QuestSpecException("no varbit or varp '$name'")
    }

    private fun writeVar(player: Player, name: String, value: Int) {
        varbitTypes.values.firstOrNull { it.internalName == name }?.let { return VarPlayerIntMapSetter.set(player, it, value) }
        varpTypes.values.firstOrNull { it.internalName == name }?.let { return VarPlayerIntMapSetter.set(player, it, value) }
        throw QuestSpecException("no varbit or varp '$name'")
    }

    private fun has(player: Player, obj: UnpackedObjType, count: Int): Boolean = player.inv.count(obj) >= count

    private fun Bound.handIn(key: String): QuestSpec.HandIn =
        spec.handIns.firstOrNull { it.key == key } ?: throw QuestSpecException("${spec.key}: no [[hand_ins]] '$key'")

    /** The hand-in item each player's running item section is about (`handing:<obj>`). */
    private val handing = java.util.concurrent.ConcurrentHashMap<Player, String>()

    private fun markVar(mark: String): String = mark.substringBefore(':').substringBefore('=')

    /** A hand-in mark: `<var>` (non-zero), `<var>:<bit>` (that bit) or `<var>=<n>` (at least n). */
    private fun marked(player: Player, item: QuestSpec.HandInItem): Boolean {
        val value = readVar(player, markVar(item.mark))
        val bit = item.mark.substringAfter(':', "").toIntOrNull()
        val atLeast = item.mark.substringAfter('=', "").toIntOrNull()
        return when {
            bit != null -> (value shr bit) and 1 == 1
            atLeast != null -> value >= atLeast
            else -> value != 0
        }
    }

    private fun mark(player: Player, item: QuestSpec.HandInItem) {
        val name = markVar(item.mark)
        val bit = item.mark.substringAfter(':', "").toIntOrNull()
        val atLeast = item.mark.substringAfter('=', "").toIntOrNull()
        val value =
            when {
                bit != null -> readVar(player, name) or (1 shl bit)
                atLeast != null -> atLeast
                else -> 1
            }
        writeVar(player, name, value)
    }

    private fun Bound.set(name: String): List<UnpackedObjType> =
        sets[name] ?: throw QuestSpecException("${spec.key}: no [items] set '$name'")

    /** A quest by spec key (`the_giant_dwarf`) or exact Wiki name. */
    private fun questDef(name: String): QuestDef =
        BuiltQuests.all.firstOrNull { it.name == name || slug(it.name) == name }
            ?: throw QuestSpecException("no built quest '$name'")

    private fun slug(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    private fun npc(name: String): UnpackedNpcType =
        npcTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no npc '$name'")

    private fun obj(name: String): UnpackedObjType =
        objTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no obj '$name'")

    private fun loc(name: String): UnpackedLocType =
        locTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no loc '$name'")

    private fun stat(name: String): UnpackedStatType =
        statTypes.values.firstOrNull { it.internalName == name } ?: throw QuestSpecException("no stat '$name'")
}
