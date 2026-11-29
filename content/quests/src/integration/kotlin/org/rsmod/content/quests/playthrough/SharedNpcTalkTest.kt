package org.rsmod.content.quests.playthrough

import java.io.File
import java.lang.reflect.Modifier
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk

/**
 * A quest's conversation on an npc that several quests share (QuestTalk) must not be hidden by
 * another quest's: Ryan found King Roald only talking Shield of Arrav, so Priest in Peril (whose
 * start lived in Roald's untagged `QuestTalk.default`) couldn't be started.
 *
 * For every npc with a quest-owned untagged default (`default` in quest Q's package, no `quest =`)
 * that another quest also registers on:
 * 1. Isolation: the other quests complete (else not started), every quest not on the npc complete,
 *    stats 99. At Q = 0 and at each in-progress state Q's scripts declare: talk once; if the
 *    default ran and one of its option paths moves Q's state, the default carries Q's step there.
 * 2. Contention: at each such state, put ONE other quest O on the npc in each of its in-progress
 *    states (pairwise, as Ryan's case) and talk again. Pass when Q is reached: offered in the
 *    "Speak about" menu, or run directly (a tagged entry, or the default with no menu). "Something
 *    else" doesn't count: nobody would look for a quest start behind it.
 * Pairs one quest's playthrough marks as the other's requirement (completeOtherQuest) are
 * skipped: O can't be in progress while its requirement Q is open (Heroes' Quest vs Arrav).
 * Registered quests need no check of their own: with one other quest in progress the menu (max 4)
 * always lists them.
 *
 * Baseline `shared-npc-talk-baseline.txt` (`npc<TAB>quest  # PENDING <owner>`): known failures may
 * keep failing; a new failure fails, and a baseline row that passes must be removed (it only
 * shrinks). `-Dshared.npcs=` / env SHARED_NPCS="king_roald,duke" limits the run (name substrings).
 * Report: build/shared-npc-talk.txt (also printed as SHARED-NPC-TALK lines).
 */
// Isolated: QuestTalk/ShopGates are JVM-global registries, and PlaythroughMode.capture is global.
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class SharedNpcTalkTest {
    private class Shared(val id: Int, val name: String) {
        val registered = LinkedHashSet<QuestDef>()
        var owner: QuestDef? = null
        var tagged = false
        var defaultPkg: String? = null
    }

    @Test
    fun GameTestState.`a quest's talk on a shared npc is never hidden by another quest`() {
        // Boots the server (every quest's startup() records its binds in QuestAudit).
        realMapLocs()
        val binds = QuestAudit.binds().filter { it.kind == QuestAudit.Kind.Npc && it.name != null }.distinct()
        check(binds.any { it.use == "QuestTalk.default" }) { "QuestAudit has no QuestTalk binds: server not booted?" }
        val byName = BuiltQuests.all.associateBy { it.name }
        val shared = sortedMapOf<String, Shared>()
        for (bind in binds) {
            val name = checkNotNull(bind.name)
            val entry = shared.getOrPut(name) { Shared(bind.id, name) }
            val quest = bind.quest?.let(byName::get)
            when (bind.use) {
                "QuestTalk.register" -> if (quest != null) entry.registered += quest
                "QuestTalk.default" -> {
                    val pkg = bind.site.substringBeforeLast('.')
                    entry.defaultPkg = pkg
                    if (quest != null) {
                        entry.owner = quest
                        entry.tagged = true
                    } else {
                        entry.owner = BuiltQuests.all.singleOrNull { it.definedIn == pkg }
                    }
                }
            }
        }
        val filter =
            (System.getProperty("shared.npcs") ?: System.getenv("SHARED_NPCS"))
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val targets =
            shared.values.filter { s ->
                val owner = s.owner ?: return@filter false
                (s.registered - owner).isNotEmpty() && (filter == null || filter.any { s.name.contains(it, true) })
            }
        val prereqs = requirementsByQuest(targets.flatMap { it.registered + listOfNotNull(it.owner) }.toSet())
        val report = ArrayList<String>()
        for (target in targets) {
            val owner = target.owner!!
            val others = (target.registered - owner).toList()
            val onNpc = others + owner
            val scripts =
                (onNpc.map { it.definedIn } + listOfNotNull(target.defaultPkg)).distinct().flatMap(::packageScripts).distinct()
            if (scripts.isEmpty()) {
                report += "${target.name}\t${owner.name}\tSKIP\tno PluginScript"
                continue
            }
            val ownerStates = declaredQuestStates(owner, packageScripts(owner.definedIn)).filter { it < owner.complete }
            val otherStates =
                others.associateWith { o ->
                    declaredQuestStates(o, packageScripts(o.definedIn)).filter { it in 1 until o.complete }.ifEmpty { listOf(1) }
                }
            val lines = ArrayList<String>()
            val result =
                runCatching {
                    runPlaythrough(
                        Playthrough(
                            owner,
                            scripts,
                            listOf(
                                PlaythroughStep.Probe("shared talk ${target.name}") {
                                    lines += checkNpc(target, owner, others, ownerStates, otherStates, prereqs)
                                }
                            ),
                        )
                    )
                }
            val error = result.exceptionOrNull()
            report +=
                if (error != null) {
                    "${target.name}\t${owner.name}\tFAIL\tERROR ${error.message?.lines()?.first() ?: error}"
                } else {
                    lines.firstOrNull() ?: "${target.name}\t${owner.name}\tOK"
                }
        }
        val text = report.joinToString("\n")
        val failing = report.filter { it.split('\t').getOrNull(2) == "FAIL" }.map { it.split('\t').take(2).joinToString("\t") }.toSet()
        println("SHARED-NPC-TALK ${targets.size} npcs, ${failing.size} failed\n$text")
        runCatching { File("build").mkdirs(); File("build/shared-npc-talk.txt").writeText(text) }
        val baseline =
            File(repoRoot(), BASELINE).takeIf { it.isFile }?.readLines()
                ?.map { it.substringBefore('#').trim() }?.filter { it.isNotEmpty() }
                ?.map { it.split(Regex("\\t+")).take(2).joinToString("\t") }?.toSet() ?: emptySet()
        val ran = targets.map { "${it.name}\t${it.owner!!.name}" }.toSet()
        val newFailures = failing - baseline
        val fixed = (baseline intersect ran) - failing
        println("SHARED-NPC-TALK baseline: ${baseline.size} known, new=$newFailures, fixed=$fixed")
        check(newFailures.isEmpty() && fixed.isEmpty()) {
            "Shared npc talk: new failures $newFailures; fixed (remove from $BASELINE) $fixed\n$text"
        }
    }

    /**
     * Ryan's rule for when a shared npc lists quest Q ("Speak about Q", or straight into Q when it
     * is the only one): (a) Q is in progress and this npc has something for Q's current stage, or
     * (b) this npc starts Q and Q isn't started; a completed Q only with real post-quest dialogue.
     *
     * For every npc with 2+ quest entries (QuestTalk.register or a quest-tagged default), each
     * quest Q on it and each of Q's declared states (0, in-progress, complete), with every other
     * quest complete and stats 99:
     * - offered: a normal Talk-to lists Q in the menu or goes straight into Q;
     * - expected: Q's conversation forced (QuestTalk.forced, a few option paths) opens a section
     *   of Q's transcript (a `.dialogue` loaded in Q's package) that isn't small talk; at 0 it must
     *   also start Q (a "Start the ... quest?" menu / "... is started." action in it, or a path
     *   that moves Q's state); at complete the section must be Q's post-quest one
     *   ("Post-quest", "... after the quest", "After completing <Q>").
     * Offered without expected fails (over-match). Not offered fails for a start npc at 0 (its
     * section has the start menu/action) and, in progress, when the forced section is
     * state-specific (HIDDEN, see [hiddenInProgress]); a hidden state whose only section is the
     * handler's generic fallback is noted ("maybe hidden"). A Talk-to that
     * runs nothing (no entry wanted, no QuestTalk default anywhere) fails too. A quest whose conversation opens no transcript section at
     * any state is SKIP (hand-written: audited by reading). A 4-entry menu that drops Q is noted.
     *
     * Baseline `shared-npc-menu-baseline.txt` (npc<TAB>quest  # PENDING <owner>), shrink-only as
     * above. Report: .data/integ/shared-npc-menu.tsv (SHARED-NPC-MENU lines).
     */
    @Test
    fun GameTestState.`a shared npc offers a quest only for a stage it has dialogue for`() {
        realMapLocs()
        val binds = QuestAudit.binds().filter { it.kind == QuestAudit.Kind.Npc && it.name != null }.distinct()
        check(binds.any { it.use == "QuestTalk.default" }) { "QuestAudit has no QuestTalk binds: server not booted?" }
        val byName = BuiltQuests.all.associateBy { it.name }
        val entries = sortedMapOf<String, LinkedHashSet<QuestDef>>()
        val defaultPkg = HashMap<String, String>()
        for (bind in binds) {
            val name = checkNotNull(bind.name)
            val quest = bind.quest?.let(byName::get)
            if (bind.use == "QuestTalk.default") defaultPkg[name] = bind.site.substringBeforeLast('.')
            if ((bind.use == "QuestTalk.register" || bind.use == "QuestTalk.default") && quest != null) {
                entries.getOrPut(name) { LinkedHashSet() } += quest
            }
        }
        val filter =
            (System.getProperty("shared.npcs") ?: System.getenv("SHARED_NPCS"))
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val targets =
            entries.filter { (name, quests) ->
                quests.size >= 2 && (filter == null || filter.any { name.contains(it, true) })
            }
        val report = ArrayList<String>()
        val begun = System.currentTimeMillis()
        val progress = File(repoRoot(), ".data/integ/shared-npc-menu.tsv")
        runCatching { progress.parentFile.mkdirs(); progress.writeText("npc\tquest\tresult\tdetail\n") }
        for ((npc, quests) in targets) {
            val started = System.currentTimeMillis()
            if (started - begun > BUDGET_MS) {
                val rows = quests.map { "$npc\t${it.name}\tSKIP\ttime budget" }
                report += rows
                runCatching { progress.appendText(rows.joinToString("\n", postfix = "\n")) }
                continue
            }
            val scripts =
                (quests.map { it.definedIn } + listOfNotNull(defaultPkg[npc])).distinct().flatMap(::packageScripts).distinct()
            val lines = ArrayList<String>()
            val result =
                runCatching {
                    runPlaythrough(
                        Playthrough(
                            quests.first(),
                            scripts,
                            listOf(PlaythroughStep.Probe("menu rules $npc") {
                                lines += sweepNpc(npc, quests.toList(), npc in defaultPkg)
                            }),
                        )
                    )
                }
            val error = result.exceptionOrNull()
            val rows =
                if (error != null) {
                    quests.map { "$npc\t${it.name}\tFAIL\tERROR ${error.message?.lines()?.first() ?: error}" }
                } else {
                    lines
                }
            report += rows
            runCatching { progress.appendText(rows.joinToString("\n", postfix = "\n")) }
            println("SHARED-NPC-MENU time $npc ${System.currentTimeMillis() - started} ms")
        }
        val text = report.joinToString("\n")
        val failing = report.filter { it.split('\t').getOrNull(2) == "FAIL" }.map { it.split('\t').take(2).joinToString("\t") }.toSet()
        println("SHARED-NPC-MENU ${targets.size} npcs, ${report.size} npc/quest rows, ${failing.size} failed\n$text")
        val baseline =
            File(repoRoot(), MENU_BASELINE).takeIf { it.isFile }?.readLines()
                ?.map { it.substringBefore('#').trim() }?.filter { it.isNotEmpty() }
                ?.map { it.split(Regex("\\t+")).take(2).joinToString("\t") }?.toSet() ?: emptySet()
        val ran = report.map { it.split('\t').take(2).joinToString("\t") }.toSet()
        val newFailures = failing - baseline
        val fixed = (baseline intersect ran) - failing
        println("SHARED-NPC-MENU baseline: ${baseline.size} known, new=$newFailures, fixed=$fixed")
        check(newFailures.isEmpty() && fixed.isEmpty()) {
            "Shared npc menu: new failures $newFailures; fixed (remove from $MENU_BASELINE) $fixed\n$text"
        }
    }

    /** One report row per quest on [npc]: OK, SKIP or FAIL with each wrong state. */
    private fun PlaythroughProbe.sweepNpc(npc: String, quests: List<QuestDef>, hasDefault: Boolean): List<String> {
        for (quest in BuiltQuests.all) if (quest !in quests) runCatching { setState(quest, quest.complete) }
        maxStats()
        val rows = ArrayList<String>()
        for (quest in quests) {
            val restOn = quests.filter { it != quest }
            val states = questStates(quest)
            val problems = ArrayList<String>()
            val notes = ArrayList<String>()
            var anySection = false
            // Every state's forced non-small-talk sections, and the in-progress states Q is hidden at.
            val stageAt = LinkedHashMap<Int, Set<String>>()
            val hiddenAt = ArrayList<Int>()
            for (state in states) {
                val restore = { setState(quest, state); restOn.forEach { setState(it, it.complete) } }
                reset()
                restore()
                val dispatch = talkOnce(npc)
                if (dispatch == null) {
                    notes += "$state: no Talk-to"
                    continue
                }
                val offered =
                    quest.name in dispatch.offered || (dispatch.offered.isEmpty() && dispatch.ran == quest.name)
                // Only an npc with no QuestTalk default anywhere is really silent (the default may
                // live in a module this probe doesn't load, e.g. generic shops).
                if (dispatch.offered.isEmpty() && dispatch.ran == null && !hasDefault) {
                    problems += "$state: Talk-to runs nothing"
                }
                val truncated = dispatch.offered.size >= MENU_MAX && quest.name !in dispatch.offered
                val walk = walkForced(npc, quest, STAGE_PATHS, restore)
                val own =
                    walk.sections.filter { (d, _) ->
                        d.origin == quest.definedIn || d.origin.startsWith(quest.definedIn + ".")
                    }
                if (own.isNotEmpty()) anySection = true
                val post = own.filter { (d, title) -> isPostQuest(quest, d, title) }
                // A lost-item reclaim ("... after losing the map") is stage dialogue too.
                val stage = own.filter { (it !in post || LOST.containsMatchIn(it.second.lowercase())) && !isSmallTalk(it.second) }
                // Proof this npc starts Q: a "Start the Q quest?" menu / "Q is started." action.
                val signal = state == 0 && stage.any { (d, t) -> startsQuest(quest, d.peek(t).orEmpty()) }
                // Leniency for an offered start without those nodes: a path that moves Q off 0.
                val starts =
                    signal ||
                        (state == 0 && offered && stage.isNotEmpty() &&
                            (walk.moved || walkForced(npc, quest, START_PATHS, restore).moved))
                val expected =
                    when {
                        state == 0 -> starts
                        state >= quest.complete -> post.isNotEmpty()
                        else -> stage.isNotEmpty()
                    }
                stageAt[state] = stage.map { it.second }.toSet()
                val seen = own.map { it.second }.distinct().take(3).joinToString(" | ").ifEmpty { "no section" }
                when {
                    offered == expected -> {}
                    truncated && expected -> notes += "$state: menu full, dropped"
                    state >= quest.complete && !offered -> notes += "$state: post-quest not offered"
                    // An item gate ("Without a ghostspeak amulet") hides what the npc says next.
                    state >= quest.complete && own.isNotEmpty() && own.all { GATE.containsMatchIn(it.second.lowercase()) } ->
                        notes += "$state: offered behind a gate ($seen)"
                    offered -> problems += "$state: offered, nothing for it ($seen)"
                    // Hidden counts only with proof (a start npc at 0). A forced handler's fallback
                    // section isn't proof (Arhein's "After submitting the weather report" at every
                    // One Small Favour state), nor a moved state (the Goblin Generals' handler sets
                    // Lost Tribe's state whatever it was).
                    signal -> problems += "$state: hidden, has '$seen'"
                    state in 1 until quest.complete -> hiddenAt += state
                    else -> notes += "$state: maybe hidden ('$seen')"
                }
            }
            problems += hiddenInProgress(stageAt, hiddenAt, quest)
            for (state in hiddenAt) {
                if (problems.none { it.startsWith("$state: HIDDEN") }) notes += "$state: maybe hidden (fallback section only)"
            }
            val tag = "$npc\t${quest.name}"
            rows +=
                when {
                    !anySection && problems.none { it.endsWith("runs nothing") } ->
                        "$tag\tSKIP\tno transcript section at any state (hand-written; audit by reading)"
                    problems.isNotEmpty() -> "$tag\tFAIL\t${problems.joinToString("; ")}"
                    else -> "$tag\tOK\t${states.size} states" + notes.joinToString("") { "; $it" }
                }
        }
        return rows
    }

    /**
     * The in-progress states Q is HIDDEN at (the Priest in Peril class: it blocks progress): not
     * offered while its forced conversation opens a state-specific section there. A section is
     * state-specific when the forced conversation doesn't also open it at 0 or at complete (states
     * clearly unrelated to a stage) and opens it at no more than a quarter of the in-progress
     * states (min 2): a handler's generic fallback branch plays the same section at most states
     * (Arhein's "After submitting the weather report"; the Goblin Generals' section).
     */
    private fun hiddenInProgress(stageAt: Map<Int, Set<String>>, hiddenAt: List<Int>, quest: QuestDef): List<String> {
        val progress = stageAt.keys.filter { it in 1 until quest.complete }
        val limit = maxOf(2, progress.size / 4)
        val unrelated = stageAt[0].orEmpty() + stageAt[quest.complete].orEmpty()
        val count = HashMap<String, Int>()
        for (state in progress) for (title in stageAt[state].orEmpty()) count.merge(title, 1, Int::plus)
        return hiddenAt.mapNotNull { state ->
            val specific = stageAt[state].orEmpty().filter { it !in unrelated && count.getValue(it) <= limit }
            if (specific.isEmpty()) null else "$state: HIDDEN in progress, has '${specific.take(2).joinToString(" | ")}'"
        }
    }

    /**
     * [quest]'s states: 0, complete and the public Int constants in its package's scripts
     * (private ones are counts, prices and bit masks: Priest in Peril's ESSENCE_NEEDED = 50).
     */
    private fun questStates(quest: QuestDef): List<Int> {
        val found = sortedSetOf(0, quest.complete)
        for (script in packageScripts(quest.definedIn)) {
            for (cls in listOf(script.java) + script.java.declaredClasses.toList()) {
                for (field in cls.declaredFields) {
                    val mods = field.modifiers
                    if (!Modifier.isStatic(mods) || !Modifier.isFinal(mods) || Modifier.isPrivate(mods)) continue
                    if (field.type != Int::class.javaPrimitiveType) continue
                    val value = runCatching { field.isAccessible = true; field.getInt(null) }.getOrNull()
                    if (value != null && value in 1..quest.complete) found += value
                }
            }
        }
        return found.toList()
    }

    private fun isSmallTalk(title: String): Boolean = SMALL_TALK.containsMatchIn(title.lowercase())

    /**
     * Q's own post-quest section: generic ("Post-quest", "after the quest"), naming Q itself, a
     * lost-item reclaim, or an npc subsection under a "Post-quest" heading (Ghosts Ahoy's
     * "Old crone", Monkey Madness I's "King Narnode").
     */
    private fun isPostQuest(quest: QuestDef, dialogue: QuestDialogue, title: String): Boolean {
        if (isPostTitle(quest, title)) return true
        val titles = dialogue.titles()
        val at = titles.indexOf(title)
        val header = titles.indexOfFirst { isPostTitle(quest, it) && dialogue.peek(it).isNullOrEmpty() }
        return header in 0 until at
    }

    private fun isPostTitle(quest: QuestDef, title: String): Boolean {
        val t = title.lowercase()
        if (POST_GENERIC.containsMatchIn(t)) return true
        val rest = POST_NAMED.find(t)?.groupValues?.get(2) ?: return false
        val name = quest.name.lowercase().removePrefix("the ")
        return rest.startsWith("the quest") || rest.startsWith("quest") || name in rest
    }

    /** A "Start the <Q> quest?" menu or a "<Q> is started." action anywhere under [nodes]. */
    private fun startsQuest(quest: QuestDef, nodes: List<QuestDialogue.Node>): Boolean {
        val name = quest.name.lowercase()
        for (node in nodes) {
            val hit =
                when (node) {
                    is QuestDialogue.Node.Select -> node.title.lowercase().let { it.startsWith("start ") && "quest" in it }
                    is QuestDialogue.Node.Action -> node.tag.lowercase().let { "started" in it && (name in it || "quest" in it) }
                    else -> false
                }
            if (hit || startsQuest(quest, node.children)) return true
        }
        return false
    }

    /** The report line for [target]: its first failure, else OK. */
    private fun PlaythroughProbe.checkNpc(
        target: Shared,
        owner: QuestDef,
        others: List<QuestDef>,
        ownerStates: List<Int>,
        otherStates: Map<QuestDef, List<Int>>,
        prereqs: Map<String, Set<String>>,
    ): List<String> {
        val onNpc = (others + owner).toSet()
        for (quest in BuiltQuests.all) if (quest !in onNpc) runCatching { setState(quest, quest.complete) }
        maxStats()
        val out = ArrayList<String>()
        val tag = "${target.name}\t${owner.name}"
        var carried = 0
        for (state in ownerStates) {
            // 1. Isolation: does the default carry the owner's step at this state?
            var isolation: Map<QuestDef, Int>? = null
            for (rest in listOf(others.associateWith { it.complete }, others.associateWith { 0 })) {
                val restore = { setState(owner, state); rest.forEach { (q, s) -> setState(q, s) } }
                reset()
                restore()
                val dispatch = talkOnce(target.name) ?: break
                if (dispatch.ran == owner.name) break // a tagged entry wants the player: reachable.
                if (dispatch.ran != QuestTalk.DEFAULT || dispatch.offered.isNotEmpty()) continue
                if (anyPathMoves(target.name, owner, MAX_PATHS, restore)) isolation = rest
                break
            }
            val rest = isolation ?: continue
            carried++
            // 2. Contention: one other quest in progress at a time.
            for (other in others) {
                if (owner.name in prereqs[other.name].orEmpty() || other.name in prereqs[owner.name].orEmpty()) continue
                for (otherState in otherStates.getValue(other)) {
                    reset()
                    setState(owner, state)
                    rest.forEach { (q, s) -> setState(q, s) }
                    setState(other, otherState)
                    val dispatch = talkOnce(target.name)
                    val reached =
                        dispatch != null &&
                            (owner.name in dispatch.offered ||
                                dispatch.ran == owner.name ||
                                (dispatch.ran == QuestTalk.DEFAULT && dispatch.offered.isEmpty()))
                    if (!reached) {
                        val got =
                            when {
                                dispatch == null -> "no dispatch"
                                dispatch.offered.isNotEmpty() -> "menu ${dispatch.offered} + Something else"
                                else -> "went straight into ${dispatch.ran}"
                            }
                        out +=
                            "$tag\tFAIL\t${owner.name} at state $state (its default carries a step) is hidden " +
                                "while ${other.name} is at $otherState: $got"
                        return out
                    }
                }
            }
        }
        out += "$tag\tOK\tdefault carries ${owner.name} at $carried state(s), reachable under each other quest"
        return out
    }

    /**
     * Each quest's direct quest requirements, as its own playthrough sets them up
     * (completeOtherQuest), from the playthrough test class named after it (best effort: a quest
     * whose class isn't found has none, so its pairs are checked).
     */
    private fun GameTestState.requirementsByQuest(quests: Set<QuestDef>): Map<String, Set<String>> {
        val pkg = SharedNpcTalkTest::class.java.packageName
        val classes = packageClassNames(pkg).filter { it.endsWith("PlaythroughTest") }
        val out = HashMap<String, MutableSet<String>>()
        for (quest in quests) {
            val key = norm(quest.name)
            val cls = classes.firstOrNull { norm(it.removeSuffix("PlaythroughTest")) == key } ?: continue
            val type = runCatching { Class.forName("$pkg.$cls").kotlin }.getOrNull() ?: continue
            for (method in enabledPlaythroughTests(type)) {
                val captured = runCatching { capturePlaythroughs(method) }.getOrNull() ?: continue
                for (playthrough in captured.filter { it.quest == quest }) {
                    for (step in playthrough.steps) {
                        if (step is PlaythroughStep.CompleteOtherQuest) {
                            out.getOrPut(quest.name) { HashSet() } += step.other.name
                        }
                    }
                }
            }
        }
        return out
    }

    private fun norm(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }.removePrefix("the")

    private fun packageClassNames(pkg: String): List<String> {
        val loader = Thread.currentThread().contextClassLoader ?: SharedNpcTalkTest::class.java.classLoader
        val path = pkg.replace('.', '/')
        return loader.getResources(path).toList().flatMap { url ->
            if (url.protocol != "file") return@flatMap emptyList<String>()
            File(url.toURI()).listFiles()?.map { it.name }.orEmpty()
                .filter { it.endsWith(".class") && '$' !in it }
                .map { it.removeSuffix(".class") }
        }
    }

    private companion object {
        const val BASELINE = "content/quests/src/integration/resources/shared-npc-talk-baseline.txt"
        const val MENU_BASELINE = "content/quests/src/integration/resources/shared-npc-menu-baseline.txt"

        /** QuestTalk's menu holds this many quests. */
        const val MENU_MAX = 4

        /** Forced option paths walked at state 0 (to see the start) and at a later stage. */
        const val START_PATHS = 8
        const val STAGE_PATHS = 2

        /** The sweep stops (remaining npcs SKIP "time budget") after this long. */
        const val BUDGET_MS = 30 * 60 * 1000L

        val SMALL_TALK =
            Regex("standard dialogue|^standard|small ?talk|general dialogue|^general|trad(e|es|ing|er)\\b|shop|generic")
        val POST_GENERIC =
            Regex("post[- ]?quest|after (the )?quest\\b|quest complet|\\(completed\\)|after quest completion|after losing")

        /** An item-gate section: what the npc says next needs an item the probe doesn't carry. */
        val GATE = Regex("^without|without (a|an|the) |after losing")
        val LOST = Regex("after losing")
        val POST_NAMED = Regex("after (finishing|completing|having completed|the completion of|completion of) (.+)")

        /** Option paths walked per default per state to find one that moves the quest. */
        const val MAX_PATHS = 25

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")
    }
}
