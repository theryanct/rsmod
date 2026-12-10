package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.framework.spec.QuestSpec

/**
 * SpecPlayer M1 (design: ~/code/rsmod-specplayer-design.md): the quest-state graph a spec defines,
 * and the shortest path from 0 to `complete` over it. A Kotlin port of the grader's progression
 * walk (tools/quest-check/quest_grade.py `transitions` / `guard_ok` / `progression`), but typed:
 * every edge knows which talk / interact / hand-in fires it, so [SpecPlayer] can drive it.
 */
internal object SpecPlan {
    /** What the player does to fire an edge. */
    sealed class Trigger {
        abstract val desc: String

        /** Talk to [npc] (its rule [section]), picking [option] when the edge is an option's action. */
        data class Talk(val npc: String, val section: String?, val option: String?) : Trigger() {
            override val desc: String
                get() = "talk:$npc/${section ?: "-"}" + (option?.let { "/option:$it" } ?: "")
        }

        data class Interact(
            val loc: String?,
            val npc: String?,
            val obj: String?,
            val op: String?,
            val use: List<String>,
            /** The menu option that carries the action (interact [options]); null = none. */
            val option: String? = null,
            val section: String? = null,
        ) :
            Trigger() {
            override val desc: String
                get() = "interact:" + (loc ?: npc ?: obj ?: "?") + ":" + (op ?: use.firstOrNull()?.let { "use $it" } ?: "?") + (option?.let { "/option:$it" } ?: "")
        }

        /** A transition the quest's Kotlin makes with no spec action (`kotlin:<name>`): needs a driver. */
        data class Kotlin(val name: String) : Trigger() {
            override val desc: String
                get() = "kotlin:$name"
        }
    }

    /**
     * [from] null = from any state the [guards] allow. [hook] set = the state change happens inside
     * that Kotlin hook (a scene the spec can't play: needs a HookDriver, else gap no_driver).
     */
    data class Edge(
        val from: Int?,
        val to: Int,
        val trigger: Trigger,
        val guards: List<String>,
        val hook: String? = null,
    ) {
        val needsDriver: Boolean
            get() = hook != null || trigger is Trigger.Kotlin

        fun label(f: Int): String = "$f->$to"
    }

    /** Item predicates in [guards] the player must satisfy (carries_all:<set> / carries:<obj> ...). */
    fun itemNeeds(guards: List<String>, items: Map<String, List<String>>, handIns: List<QuestSpec.HandIn> = emptyList()): List<String> =
        guards.flatMap { g ->
            val e = g.trim()
            when {
                e.startsWith("!") -> emptyList()
                // v5: the item being handed (inside a hand-in section) / every item a hand-in list takes.
                e.startsWith("handing:") -> listOf(e.substringAfter(':'))
                e.startsWith("can_hand_in:") -> handIns.firstOrNull { it.key == e.substringAfter(':') }?.items?.map { it.obj }.orEmpty()
                e.startsWith("carries_all:") -> items[e.substringAfter(':')] ?: listOf(e.substringAfter(':'))
                e.startsWith("carries_any:") -> listOfNotNull((items[e.substringAfter(':')] ?: listOf(e.substringAfter(':'))).firstOrNull())
                e.startsWith("carries:") -> listOf(e.substringAfter(':').substringBefore(' '))
                else -> emptyList()
            }
        }

    /**
     * [offers] (section, option) -> whether that transcript section can offer the option (null =
     * no transcript: every option pairs with every rule that has a section).
     */
    fun edges(spec: QuestSpec, offers: ((String, String) -> Boolean)? = null): List<Edge> {
        val out = ArrayList<Edge>()
        fun targets(acts: List<String>): List<Pair<Int, String?>> =
            acts.flatMap { a ->
                when {
                    a.startsWith("set_state:") ->
                        listOfNotNull(stateValue(a.removePrefix("set_state:").trim(), spec.complete)?.let { it to null })
                    a == "complete" -> listOf(spec.complete to null)
                    // v5: hand_in:<key> runs that list's then (when every item is marked).
                    a.startsWith("hand_in:") ->
                        spec.handIns.firstOrNull { it.key == a.removePrefix("hand_in:") }?.let { targets(it.then) }.orEmpty()
                    a.startsWith("hook:") -> {
                        val name = a.removePrefix("hook:")
                        spec.hookStates[name].orEmpty().mapNotNull { v -> stateValue(v, spec.complete)?.let { it to name } }
                    }
                    else -> emptyList()
                }
            }
        fun addRules(rules: List<QuestSpec.TalkRule>, options: Map<String, List<String>>, trig: (QuestSpec.TalkRule, String?) -> Trigger) {
            for (rule in rules) {
                for ((to, hook) in targets(rule.then)) out += Edge(null, to, trig(rule, null), rule.whenAll, hook)
                for (after in rule.after) {
                    // An after gated on var:X=N, where an option sets X=N (Lunar's "Rub away!" sets the
                    // symbol var its after checks): the edge picks that option, else the menu has no pick.
                    val opt = options.entries.firstOrNull { (_, acts) -> after.ifAll.any { p -> p.startsWith("var:") && "set_var:${p.removePrefix("var:")}" in acts } }?.key
                    for ((to, hook) in targets(after.actions)) out += Edge(null, to, trig(rule, opt), rule.whenAll + after.ifAll, hook)
                }
                // An option's actions fire from any rule whose section can offer it; the driver picks
                // the option and the runner fails "never offered" if this rule's section doesn't.
                if (rule.section != null) {
                    for ((label, acts) in options) {
                        if (offers != null && !offers(rule.section!!, label)) continue
                        for ((to, hook) in targets(acts)) out += Edge(null, to, trig(rule, label), rule.whenAll, hook)
                    }
                }
            }
        }
        for (talk in spec.talks) {
            val npc = talk.npcs.firstOrNull() ?: continue
            addRules(talk.rules, talk.options) { r, opt -> Trigger.Talk(npc, r.section, opt) }
        }
        for (i in spec.interacts) {
            addRules(i.rules, i.options) { r, opt -> Trigger.Interact(i.loc, i.npc, i.obj, i.op, i.use, opt, r.section) }
        }
        for ((name, values) in spec.hookStates) {
            if (!name.startsWith("kotlin:")) continue
            for (v in values) {
                val arrow = Regex("""^\s*(\w+)\s*->\s*(\w+)\s*$""").find(v)
                if (arrow != null) {
                    val a = stateValue(arrow.groupValues[1], spec.complete) ?: continue
                    val b = stateValue(arrow.groupValues[2], spec.complete) ?: continue
                    out += Edge(a, b, Trigger.Kotlin(name.removePrefix("kotlin:")), listOf("state=$a"))
                } else {
                    val b = stateValue(v, spec.complete) ?: continue
                    out += Edge(null, b, Trigger.Kotlin(name.removePrefix("kotlin:")), emptyList())
                }
            }
        }
        return out
    }

    /**
     * Shortest path 0 -> complete (BFS over states; ties keep spec order, so the first rule wins).
     * Prefers edges that need no driver when both reach the same state. Empty = unreachable.
     */
    /**
     * The planner walks quest states only, so it can pick the same var-gated edge twice (Lunar's five
     * jinx symbols: every symbol's after moves 110->112->..->120, gated on its own symbolpresN=2).
     * Once an edge has made `var:X=N` true (its option set it), a later edge gated on that var would
     * hit the rule ahead of it instead ("no symbol here"): take an equivalent edge whose var is unused.
     */
    fun distinctVarEdges(path: List<Pair<Int, Edge>>, edges: List<Edge>, complete: Int): List<Pair<Int, Edge>> {
        val used = HashSet<String>()
        fun vars(e: Edge) = e.guards.filter { it.startsWith("var:") }
        return path.map { (from, e) ->
            val chosen =
                if (vars(e).none { it in used }) e
                else
                    edges.firstOrNull { c ->
                        c.to == e.to && (c.from == null || c.from == from) && c.trigger::class == e.trigger::class &&
                            vars(c).isNotEmpty() && vars(c).none { it in used } &&
                            c.guards.filterNot { it.startsWith("var:") }.all { guardOk(it, from, complete) }
                    } ?: e
            used += vars(chosen)
            from to chosen
        }
    }

    fun shortestPath(spec: QuestSpec, edges: List<Edge> = edges(spec)): List<Pair<Int, Edge>> {
        val ordered = edges.sortedBy { if (it.needsDriver) 1 else 0 }
        val prev = HashMap<Int, Pair<Int, Edge>>()
        val seen = hashSetOf(0)
        val queue = ArrayDeque(listOf(0))
        while (queue.isNotEmpty()) {
            val st = queue.removeFirst()
            if (st == spec.complete) break
            for (e in ordered) {
                if (e.from != null && e.from != st) continue
                if (!e.guards.all { guardOk(it, st, spec.complete) }) continue
                if (e.to == st || e.to in seen) continue
                seen += e.to
                prev[e.to] = st to e
                queue.addLast(e.to)
            }
        }
        if (spec.complete !in seen) return emptyList()
        val path = ArrayList<Pair<Int, Edge>>()
        var cur = spec.complete
        while (cur != 0) {
            val (from, e) = prev.getValue(cur)
            path += from to e
            cur = from
        }
        return path.reversed()
    }

    /** States reachable from 0 (for `reached` when the path is empty). */
    fun reachable(spec: QuestSpec, edges: List<Edge> = edges(spec)): Set<Int> {
        val seen = hashSetOf(0)
        val todo = ArrayDeque(listOf(0))
        while (todo.isNotEmpty()) {
            val st = todo.removeFirst()
            for (e in edges) {
                if (e.from != null && e.from != st) continue
                if (!e.guards.all { guardOk(it, st, spec.complete) }) continue
                if (seen.add(e.to)) todo.addLast(e.to)
            }
        }
        return seen
    }

    private fun stateValue(v: String, complete: Int): Int? =
        when {
            v.trim() == "complete" -> complete
            else -> v.trim().toIntOrNull()
        }

    /**
     * Can a state predicate hold at [state]? Non-state predicates (items, flags, vars) are assumed
     * satisfiable here; [itemNeeds] turns the item ones into grants/sources. Port of guard_ok.
     */
    fun guardOk(expr: String, state: Int, complete: Int): Boolean {
        val e = expr.trim()
        if (e.startsWith("!")) {
            val inner = e.substring(1).trim()
            return if (Regex("""^(state\b|started$|complete$|not_started$)""").containsMatchIn(inner)) {
                !guardOk(inner, state, complete)
            } else {
                true
            }
        }
        fun num(x: String): Int = if (x.trim() == "complete") complete else x.trim().toInt()
        when (e) {
            "started" -> return state > 0
            "complete" -> return state >= complete
            "not_started" -> return state == 0
        }
        Regex("""^state\s+in\s+(\w+)\s*\.\.\s*(\w+)$""").find(e)?.let {
            return num(it.groupValues[1]) <= state && state <= num(it.groupValues[2])
        }
        Regex("""^state\s*(<=|>=|!=|=|<|>)\s*(\w+)$""").find(e)?.let {
            val n = num(it.groupValues[2])
            return when (it.groupValues[1]) {
                "<=" -> state <= n
                ">=" -> state >= n
                "!=" -> state != n
                "=" -> state == n
                "<" -> state < n
                else -> state > n
            }
        }
        return true
    }
}
