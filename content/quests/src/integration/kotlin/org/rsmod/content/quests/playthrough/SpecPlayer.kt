package org.rsmod.content.quests.playthrough

import java.io.File
import java.security.MessageDigest
import kotlin.reflect.KClass
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * SpecPlayer M1 (design: ~/code/rsmod-specplayer-design.md; format agreed with checker 12-09):
 * plays a quest spec 0 -> complete along [SpecPlan.shortestPath] through the real runner
 * (collect-all), and reports every gap. FINAL needs `gaps=0`.
 *
 * Output: a summary line `SPECPLAYER <key> sha=.. spec=.. runner=.. path=.. edges=N walked=N
 * reached=S failures=K gaps=G unwalked=U rewards=- unlocks=- verdict=FULL|GAPS`, and a TSV
 * (`build/specplayer/<key>.tsv`, also printed as `SPECPLAYER-TSV` lines): kind, edge, trigger,
 * detail, trace. M1 gap kinds: grant, no_driver, stuck, mismatch, unreachable, unregistered.
 * rewards / unlocks / stand_in / item sources arrive in M2-M4 ("-" until then).
 */
internal object SpecPlayer {
<<<<<<< HEAD
    /** Coins granted (as a SUPPLY setup row) before a walked shop buy. */
    const val SHOP_COINS: Int = 10_000

=======
>>>>>>> origin/main
    val GAP_KINDS = setOf("grant", "no_driver", "stuck", "mismatch", "unreachable", "reward", "unregistered", "stand_in")
    const val TRACE_CAP = 2048

    data class Row(val kind: String, val edge: String, val trigger: String, val detail: String, val trace: String = "") {
        val isGap: Boolean
            get() = kind in GAP_KINDS
    }

    /** The plan turned into runner steps: [edgeSteps] maps each path edge to its step indices (1-based). */
    class Built(
        val spec: QuestSpec,
        val path: List<Pair<Int, SpecPlan.Edge>>,
        val steps: List<PlaythroughStep>,
        val edgeSteps: List<IntRange>,
        val rows: MutableList<Row>,
        /** Index of the first path edge that could not be turned into steps (null = all built). */
        val cutAt: Int?,
    )

    class Report(val key: String, val summary: String, val rows: List<Row>) {
        val gaps: Int
            get() = rows.count { it.isGap }
        val full: Boolean
            get() = gaps == 0
    }

    /** Static half (no game): plan, grants, drivers, registration. */
    /**
     * The menu labels to pick, in order, to reach [option] inside [section] of the Wiki transcript
     * (a spec names only the option that carries the action; the menus above it come from the
     * dialogue). Null when the transcript has no such option under that section.
     */
    fun optionPath(dialogue: QuestDialogue?, section: String?, option: String): List<String>? {
        val nodes = section?.let { dialogue?.peek(it) } ?: return null
        fun find(ns: List<QuestDialogue.Node>, trail: List<String>): List<String>? {
            for (n in ns) {
                val next = if (n is QuestDialogue.Node.Option) trail + n.label else trail
                if (n is QuestDialogue.Node.Option && n.label == option) return next
                find(n.children, next)?.let { return it }
            }
            return null
        }
        return find(nodes, emptyList())
    }

    fun build(spec: QuestSpec, registered: Boolean, dialogue: QuestDialogue? = null): Built {
        val rows = ArrayList<Row>()
        if (!registered) rows += Row("unregistered", "-", "-", "QuestDef '${spec.defName ?: spec.name}' is not in BuiltQuests.all")
        val path = SpecPlan.shortestPath(spec)
        val builder = PlaythroughBuilder()
        val edgeSteps = ArrayList<IntRange>()
        var cutAt: Int? = null
        if (path.isEmpty()) {
            rows += Row("unreachable", "0->${spec.complete}", "-", "complete unreachable; reached ${SpecPlan.reachable(spec).sorted()}")
        }
        for ((i, pe) in path.withIndex()) {
            val (from, edge) = pe
            val label = edge.label(from)
            val first = builder.steps.size + 1
            for (obj in SpecPlan.itemNeeds(edge.guards, spec.items, spec.handIns).distinct()) {
                addSource(builder, spec, obj, label, edge.trigger.desc, rows)
            }
<<<<<<< HEAD
            val driverKey = HookDrivers.keyOf(edge)
            val driver = driverKey?.let { HookDrivers.find(spec.key, it) }
            if (driverKey != null && driver == null && edge.hook != null) {
=======
            if (edge.hook != null) {
>>>>>>> origin/main
                rows += Row("no_driver", label, edge.trigger.desc, "hook:${edge.hook} sets the state; no HookDriver registered")
            }
            when (val t = edge.trigger) {
                is SpecPlan.Trigger.Talk -> {
                    val opts =
                        t.option?.let { o ->
                            optionPath(dialogue, t.section, o)
                                ?: listOf(o).also {
                                    rows += Row("info", label, t.desc, "option '$o' not found under section '${t.section}' in the transcript; picking it directly")
                                }
                        }.orEmpty()
                    builder.talk(t.npc, options = opts)
                }
                is SpecPlan.Trigger.Interact ->
                    if (t.npc != null && t.op != null) {
                        builder.npcOp(t.npc, t.op)
                    } else {
                        rows += Row("stuck", label, t.desc, "loc/obj/use interacts need a location (M2: SpecPlayer locates them)")
                        cutAt = i
                    }
<<<<<<< HEAD
                is SpecPlan.Trigger.Kotlin ->
                    if (driver == null) {
                        rows += Row("no_driver", label, t.desc, "a Kotlin transition with no spec action; no HookDriver registered")
                        cutAt = i
                    }
            }
            if (cutAt != null) break
            if (driver != null) {
                with(driver) { builder.drive(edge) }
                rows += Row("info", label, edge.trigger.desc, "HookDriver $driverKey")
            }
=======
                is SpecPlan.Trigger.Kotlin -> {
                    rows += Row("no_driver", label, t.desc, "a Kotlin transition with no spec action; no HookDriver registered")
                    cutAt = i
                }
            }
            if (cutAt != null) break
>>>>>>> origin/main
            builder.expectState(edge.to)
            edgeSteps += first..builder.steps.size
        }
        if (path.isNotEmpty() && cutAt == null) builder.snapshot("end", rewardStats(spec), rewardObjs(spec))
        val steps = builder.steps.toList()
        // The start snapshot goes first; edge step indices shift by one.
        val start = PlaythroughBuilder().apply { snapshot("start", rewardStats(spec), rewardObjs(spec)) }.steps
        return Built(spec, path, start + steps, edgeSteps.map { (it.first + 1)..(it.last + 1) }, rows, cutAt)
    }

    private fun rewardStats(spec: QuestSpec): List<String> = spec.rewards.xp.map { it.stat }.distinct()

    private fun rewardObjs(spec: QuestSpec): List<String> =
        (spec.rewards.items.map { it.obj } + spec.rewards.choice.map { it.obj }).distinct()

    private fun coords(at: List<Int>): CoordGrid = CoordGrid(at[0], at[1], at[2])

    /**
     * Where the player gets [obj]: `[item_sources]` first, then a `[[drops]]` row (with a source
     * location), walked for real; else a runtime grant-if-missing (a `grant` gap only when the
     * player really lacks it then: an item an earlier dialogue gave counts as carried).
     */
    private fun addSource(builder: PlaythroughBuilder, spec: QuestSpec, obj: String, label: String, trig: String, rows: MutableList<Row>) {
        val src = spec.itemSources[obj]
        when {
            src?.kind == "spawn" -> {
                builder.pickUp(obj, near = coords(src.at!!))
                rows += Row("info", label, trig, "source spawn:$obj at ${src.at}")
            }
            src?.kind == "drop" -> {
                builder.kill(src.target!!, at = coords(src.at!!))
                builder.pickUp(obj, near = coords(src.at!!))
                rows += Row("info", label, trig, "source drop:${src.target} at ${src.at}")
            }
            src?.kind == "locker" -> {
                builder.locOp(src.target!!, src.op ?: "Search", near = coords(src.at!!))
                rows += Row("info", label, trig, "source locker:${src.target}/${src.op} at ${src.at}")
            }
            src?.kind == "supply" -> builder.grantIfMissing(obj, why = "SUPPLY: Quest details item the player brings")
<<<<<<< HEAD
            src?.kind == "shop" && src.at != null -> {
                // Coins are what the player brings (setup), the item is bought for real (M3).
                builder.grantIfMissing("coins", count = SHOP_COINS, why = "SUPPLY: coins for shop:${src.target}")
                builder.buyFrom(src.target!!, obj, at = coords(src.at!!))
                rows += Row("info", label, trig, "source shop:${src.target} at ${src.at}")
            }
            src?.kind == "shop" -> builder.grantIfMissing(obj, why = "shop:${src.target} has no tile: add @x,z,level so SpecPlayer can walk and buy")
=======
            src?.kind == "shop" -> builder.grantIfMissing(obj, why = "shop:${src.target}: shop buying is not walkable yet")
>>>>>>> origin/main
            spec.drops.any { it.obj == obj } ->
                builder.grantIfMissing(obj, why = "[[drops]] ${spec.drops.first { it.obj == obj }.npc} has no location: add an [item_sources] drop:<npc>@x,z,level")
            else -> builder.grantIfMissing(obj, why = "no [item_sources] entry")
        }
    }

    /** `SPECGRANT` lines the run logged: step number -> detail. */
    fun grants(lines: List<String>): Map<Int, String> {
        val re = Regex("""step (\d+) SPECGRANT: (.*)$""")
        return lines.mapNotNull { l -> re.find(l)?.let { it.groupValues[1].toInt() to it.groupValues[2] } }.toMap()
    }

    /** Reward rows from the start/end snapshots ([PlaythroughMode.snapshots]); empty when not complete. */
    fun rewardRows(spec: QuestSpec, start: Map<String, Double>?, end: Map<String, Double>?): List<Row> {
        if (start == null || end == null) return emptyList()
        val out = ArrayList<Row>()
        fun delta(k: String) = (end[k] ?: 0.0) - (start[k] ?: 0.0)
        for (xp in spec.rewards.xp) {
            val d = delta("xp:${xp.stat}")
            // The xp modifiers apply (QuestRewards); tests run at 1x except skills with a default rate: at least the base.
            if (d + 0.5 < xp.amount) out += Row("reward", "complete", "-", "expected ${xp.amount} ${xp.stat} xp, got $d")
        }
        for (item in spec.rewards.items) {
            val d = delta("obj:${item.obj}")
            if (d < item.count) out += Row("reward", "complete", "-", "expected ${item.count} x ${item.obj}, got ${d.toInt()}")
        }
        if (spec.rewards.choice.isNotEmpty() && spec.rewards.choice.none { delta("obj:${it.obj}") >= it.count }) {
            out += Row("reward", "complete", "-", "expected one of the choice ${spec.rewards.choice.map { it.obj }}, got none")
        }
        return out
    }

    /** Failing step numbers in the runner's failure text (the action failure + collected expects). */
    fun failedSteps(message: String): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        val re = Regex("""PLAYTHROUGH .+? step (\d+) """)
        val blocks = message.split(Regex("""(?=PLAYTHROUGH )"""))
        for (b in blocks) {
            val n = re.find(b)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            out.putIfAbsent(n, b.trim())
        }
        return out
    }

    /** Dynamic half: fold the run's failures into rows and write the summary + TSV. */
    fun report(
        built: Built,
        failure: String?,
        sha: String,
        runnerSha: String,
        lines: List<String> = emptyList(),
        snapshots: Map<String, Map<String, Double>> = emptyMap(),
    ): Report {
        val spec = built.spec
        val rows = built.rows.toMutableList()
        for ((n, detail) in grants(lines)) {
            val i = built.edgeSteps.indexOfFirst { n in it }
            val (edge, trig) = if (i >= 0) built.path[i].let { (f, e) -> e.label(f) to e.trigger.desc } else "-" to "-"
            // Every grant is a TSV row (manager 12-09): a declared supply is setup info, any other a grant gap.
            rows += Row(if ("SUPPLY:" in detail) "setup" else "grant", edge, trig, "granted $detail")
        }
        val failed = failure?.let { failedSteps(it) }.orEmpty()
        var reached = 0
        var walked = 0
        var chainOk = true
        for ((i, range) in built.edgeSteps.withIndex()) {
            val (from, edge) = built.path[i]
            val label = edge.label(from)
            val bad = range.filter { it in failed }
            if (bad.isEmpty()) {
                walked++
                if (chainOk) reached = edge.to
                continue
            }
            chainOk = false
            for (n in bad) {
                val text = failed.getValue(n)
                val isExpect = n == range.last
                rows += Row(if (isExpect) "mismatch" else "stuck", label, edge.trigger.desc, text.lineSequence().first().take(300), text)
            }
        }
        // A failure outside every edge range (setup) is a stuck run.
        failed.keys.filter { n -> built.edgeSteps.none { n in it } }.forEach { n ->
            rows += Row("stuck", "-", "-", failed.getValue(n).lineSequence().first().take(300), failed.getValue(n))
        }
        if (failure != null && failed.isEmpty()) rows += Row("stuck", "-", "-", failure.lineSequence().first().take(300), failure)
        val rewardRows = if (reached == spec.complete) rewardRows(spec, snapshots["start"], snapshots["end"]) else emptyList()
        rows += rewardRows
        val rewardsText = if (reached != spec.complete || snapshots["end"] == null) "-" else if (rewardRows.isEmpty()) "ok" else "${rewardRows.size}"
        val pathText = if (built.path.isEmpty()) "-" else "0" + built.path.joinToString("") { "->" + it.second.to }
        val edgesTotal = built.path.size
        val gaps = rows.count { it.isGap }
        val summary =
            "SPECPLAYER ${spec.key} sha=$sha spec=${specSha(spec.key)} runner=$runnerSha path=$pathText " +
                "edges=$edgesTotal walked=$walked reached=$reached failures=${failed.size} gaps=$gaps " +
                "unwalked=- rewards=$rewardsText unlocks=- verdict=${if (gaps == 0 && walked == edgesTotal && edgesTotal > 0) "FULL" else "GAPS"}"
        return Report(spec.key, summary, rows)
    }

    fun tsv(report: Report): List<String> =
        listOf(listOf("kind", "edge", "trigger", "detail", "trace").joinToString("\t")) +
            report.rows.map { r -> listOf(r.kind, r.edge, r.trigger, esc(r.detail), esc(r.trace.take(TRACE_CAP))).joinToString("\t") }

    /** TSV hygiene (checker 12-09): tabs/newlines escaped; '|' inside a trace step escaped too. */
    fun esc(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("|", "\\|").replace("\n", "\\n").replace("\r", "")

    fun specSha(key: String): String =
        runCatching {
            val bytes = QuestSpecs::class.java.getResourceAsStream("/org/rsmod/content/quests/specs/$key.toml")!!.use { it.readBytes() }
            MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }.take(10)
        }.getOrDefault("?")

    fun gitSha(): String =
        System.getenv("GITHUB_SHA")?.take(9)
            ?: runCatching {
                ProcessBuilder("git", "rev-parse", "--short=9", "HEAD").redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
            }.getOrDefault("local")

    fun write(report: Report) {
        println(report.summary)
        val lines = tsv(report)
        lines.forEach { println("SPECPLAYER-TSV ${report.key}\t$it") }
        runCatching {
            val dir = File("build/specplayer").apply { mkdirs() }
            File(dir, "${report.key}.tsv").writeText(lines.joinToString("\n") + "\n")
        }
    }
}

/**
 * Plays [key]'s spec through the real runner (collect-all) and returns its report; never throws on
 * gaps (the caller asserts). [quest] / [scripts]: the QuestDef and the anchor script binding the spec.
 */
<<<<<<< HEAD
internal fun GameTestState.playSpec(key: String, quest: QuestDef, vararg scripts: KClass<out PluginScript>): SpecPlayer.Report =
    playSpec(QuestSpecs.load(key), quest, *scripts)

/** [playSpec] for a spec already loaded (proof tests build one with QuestSpecs.parseText). */
internal fun GameTestState.playSpec(spec: QuestSpec, quest: QuestDef, vararg scripts: KClass<out PluginScript>): SpecPlayer.Report {
=======
internal fun GameTestState.playSpec(key: String, quest: QuestDef, vararg scripts: KClass<out PluginScript>): SpecPlayer.Report {
    val spec = QuestSpecs.load(key)
>>>>>>> origin/main
    val registered = BuiltQuests.all.any { it === quest || it.name == quest.name }
    val dialogue = spec.dialogue.takeIf { it.isNotEmpty() }?.let { name -> scripts.firstNotNullOfOrNull { runCatching { QuestDialogue.load(it.java, name) }.getOrNull() } }
    val built = SpecPlayer.build(spec, registered, dialogue)
    var failure: String? = null
    if (built.steps.isNotEmpty()) {
        val previous = PlaythroughMode.forceCollectAll
        PlaythroughMode.forceCollectAll = true
        PlaythroughMode.lines.clear()
        PlaythroughMode.snapshots.clear()
        try {
<<<<<<< HEAD
            // A walked shop source needs the shop scripts (Trade opens, Buy clicks buy).
            val shops =
                if (spec.itemSources.values.any { it.kind == "shop" && it.at != null }) {
                    listOf(org.rsmod.content.generic.shops.GenericShopsScript::class, org.rsmod.api.shops.ShopScript::class)
                } else {
                    emptyList()
                }
            runPlaythrough(Playthrough(quest, (scripts.toList() + shops).distinct(), built.steps))
=======
            runPlaythrough(Playthrough(quest, scripts.toList(), built.steps))
>>>>>>> origin/main
        } catch (t: Throwable) {
            failure = generateSequence(t) { it.cause }.joinToString("\n") { it.message.orEmpty() }
        } finally {
            PlaythroughMode.forceCollectAll = previous
        }
    }
    val sha = SpecPlayer.gitSha()
    val report = SpecPlayer.report(built, failure, sha, sha, PlaythroughMode.lines.toList(), HashMap(PlaythroughMode.snapshots))
    SpecPlayer.write(report)
    return report
}
