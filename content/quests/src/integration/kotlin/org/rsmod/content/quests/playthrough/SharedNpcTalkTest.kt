package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.content.quests.framework.QuestDef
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

        /** Option paths walked per default per state to find one that moves the quest. */
        const val MAX_PATHS = 25

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")
    }
}
