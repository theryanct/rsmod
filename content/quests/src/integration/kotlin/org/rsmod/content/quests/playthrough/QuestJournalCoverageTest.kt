package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Player

/**
 * Every built quest with a Wiki journal shows journal text in every state it can be in (Shield of
 * Arrav's journal was empty for its whole run, live 2026-11-29). Three checks per quest:
 * - static: no snapshot of the journal file is without a line, and the not-started page has text
 *   ([QuestJournalText.emptyParts]), whatever state reaches it;
 * - pinned: every `step` of the file is pinned to the quest state it belongs to, unless the quest
 *   picks its snapshots itself (`JournalStages.register` in its source); unpinned steps are spread
 *   evenly over the states, which shows the wrong step (Observatory Quest: the lens step through
 *   the whole dungeon stage, live 2026-11-29). Pins must also be in 1 until complete and never go
 *   down ([QuestJournalText.badPins]). Listed as JOURNAL-UNPINNED <owner> lines (owners from
 *   tools/quest-check/quest_owners.tsv, unlisted = world);
 * - rendered: the quest's states are enumerated from its source (every value its code gives the
 *   quest var: `setQuestState` / single-argument `set...` calls, its state constants, 0 and
 *   complete; and every value it gives its other varps / varbits: `set...(Refs.name, VALUE)`,
 *   `VarPlayerIntMapSetter.set(player, Refs.name, VALUE)`, `vars[Refs.name] = VALUE`), branch vars
 *   combined with the main stage (full product when small, else one branch var at a time), and at
 *   each the journal is rendered through [QuestJournalText.render], the function the modal uses,
 *   with the quest's scripts booted (so JournalStages hooks are live). Empty text fails.
 *
 * Baseline (`journal-coverage-baseline.txt`, `Quest name # PENDING <owner>`): known failures of
 * other owners may keep failing; a new failure fails, and a baseline quest that now passes must be
 * removed (the file only shrinks). `-Djournal.quests=` or env JOURNAL_QUESTS limits the run.
 * Report: build/journal-coverage.txt (also printed as JOURNAL-COVERAGE lines) and
 * .data/integ/journal-coverage.tsv (the DoD table's `journal` column; tools/ci/quest_dod.py ratchets
 * it with tools/ci/dod_journal_baseline.txt, so a quest whose journal passed can't regress).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class QuestJournalCoverageTest {
    @Test
    fun GameTestState.`every journal state of every quest renders text`() {
        val filter =
            (System.getProperty("journal.quests") ?: System.getenv("JOURNAL_QUESTS"))
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
        val quests =
            BuiltQuests.all
                .filter { QuestJournalText.hasJournal(it.listRow) }
                .filter { q -> filter == null || filter.any { q.name.contains(it, true) } }
        val report = ArrayList<String>()
        val failing = HashSet<String>()
        val owners = owners()
        val unpinnedReport = ArrayList<String>()
        val verdicts = ArrayList<String>()
        for (quest in quests) {
            val problems = ArrayList<String>()
            QuestJournalText.emptyParts(quest.listRow).mapTo(problems) { "file: $it" }
            val scan = QuestStateScan.of(quest, repoRoot())
            val unpinned = QuestJournalText.unpinnedSteps(quest.listRow)
            if (unpinned.isNotEmpty() && !scan.journalHook) {
                problems += "file: ${unpinned.size} steps unpinned (pin each to its quest state)"
                unpinnedReport += "JOURNAL-UNPINNED ${owners[quest.name] ?: "world"}\t${quest.name}\t${unpinned.size}"
            }
            QuestJournalText.badPins(quest.listRow, quest.complete).mapTo(problems) { "file: $it" }
            val scripts = questScripts(quest)
            var rendered = 0
            val result = runCatching {
                runPlaythrough(
                    Playthrough(
                        quest,
                        scripts,
                        listOf(
                            PlaythroughStep.Server("render every journal state") { player ->
                                try {
                                    rendered = renderAll(player, quest, scan, problems)
                                } catch (e: Exception) {
                                    problems += "render crash: $e"
                                }
                            }
                        ),
                    )
                )
            }
            val bootError = result.exceptionOrNull()
            if (bootError != null && rendered == 0 && problems.none { it.startsWith("render") }) {
                // The quest didn't boot in a playthrough (DialogueTreeWalkTest reports that):
                // only the static check applies.
                if (problems.isNotEmpty()) failing += quest.name
                val verdict = if (problems.isEmpty()) "SKIP" else "FAIL"
                verdicts += "${quest.name}\t${packageOf(quest)}\t$verdict"
                report += "${quest.name}\t$verdict\tboot: " +
                    (bootError.message?.lines()?.firstOrNull() ?: bootError.toString()) +
                    problems.joinToString("") { "; $it" }
                continue
            }
            verdicts += "${quest.name}\t${packageOf(quest)}\t" + if (problems.isEmpty()) "OK" else "FAIL"
            if (problems.isEmpty()) {
                report += "${quest.name}\tOK\t$rendered states"
            } else {
                failing += quest.name
                report += "${quest.name}\tFAIL\t$rendered states\t" + problems.take(MAX_LISTED).joinToString("; ")
            }
        }
        val text = report.joinToString("\n")
        println("JOURNAL-COVERAGE ${quests.size} quests, ${failing.size} failed\n$text")
        println("JOURNAL-UNPINNED ${unpinnedReport.size} journals\n" + unpinnedReport.sorted().joinToString("\n"))
        runCatching {
            File("build").mkdirs()
            File("build/journal-coverage.txt").writeText(text)
        }
        // Per-quest verdicts for the DoD table's `journal` column (tools/ci/quest_dod.py).
        runCatching {
            val out = File(repoRoot(), JOURNAL_TSV)
            out.parentFile.mkdirs()
            out.writeText("quest\tpackage\tjournal\n" + verdicts.joinToString("") { "$it\n" })
        }
        val baseline =
            File(repoRoot(), BASELINE)
                .takeIf { it.isFile }
                ?.readLines()
                ?.map { it.substringBefore('#').trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet() ?: emptySet()
        val ran = quests.map { it.name }.toSet()
        val newFailures = failing - baseline
        val fixed = (baseline intersect ran) - failing
        println("JOURNAL-COVERAGE baseline: ${baseline.size} known, new=$newFailures, fixed=$fixed")
        check(newFailures.isEmpty() && fixed.isEmpty()) {
            "Journal coverage: new failures $newFailures; fixed (remove from $BASELINE) $fixed\n$text"
        }
    }

    /** Renders [quest]'s journal at every scanned state; returns how many were rendered. */
    private fun renderAll(player: Player, quest: QuestDef, scan: QuestStateScan, problems: MutableList<String>): Int {
        val branches = scan.branches.filter { it.values.size > 1 }
        val product = branches.fold(scan.main.size.toLong()) { acc, b -> acc * b.values.size }
        val combos: Sequence<Pair<Int, List<Pair<BranchVar, Int>>>> =
            if (product <= MAX_PRODUCT) {
                scan.main.asSequence().flatMap { main ->
                    branches
                        .fold(sequenceOf(emptyList<Pair<BranchVar, Int>>())) { acc, b ->
                            acc.flatMap { prefix -> b.values.asSequence().map { prefix + (b to it) } }
                        }
                        .map { main to it }
                }
            } else {
                scan.main.asSequence().flatMap { main ->
                    sequenceOf(main to emptyList<Pair<BranchVar, Int>>()) +
                        branches.asSequence().flatMap { b ->
                            b.values.asSequence().filter { it != 0 }.map { main to listOf(b to it) }
                        }
                }
            }
        var count = 0
        for ((main, set) in combos) {
            // Branch vars first: one may share the quest varbit's base varp.
            for (b in branches) b.set(player, 0)
            for ((b, value) in set) b.set(player, value)
            player.setQuestState(quest, main)
            count++
            val lines = QuestJournalText.render(player, quest.listRow)
            if (lines.none { QuestJournalText.visible(it) }) {
                val vars = set.joinToString("") { (b, v) -> " ${b.name}=$v" }
                problems += "empty at state $main$vars"
            }
        }
        for (b in branches) b.set(player, 0)
        player.setQuestState(quest, 0)
        return count
    }

    /** A var the quest sets besides its quest var: a varp or varbit sym and the values it is given. */
    class BranchVar(val name: String, val varbit: Boolean, val values: List<Int>) {
        fun set(player: Player, value: Int) {
            if (varbit) {
                val type = PlaythroughTypes.varBits.types[PlaythroughNames.varbit(name)] ?: return
                val width = type.msb - type.lsb + 1
                if (value < 0 || (width < 31 && value >= (1 shl width))) return
                VarPlayerIntMapSetter.set(player, type, value)
            } else {
                val type = PlaythroughTypes.varps.types[PlaythroughNames.varp(name)] ?: return
                VarPlayerIntMapSetter.set(player, type, value)
            }
        }
    }

    /** States a quest's source can put it in (see the class doc). */
    class QuestStateScan(val main: List<Int>, val branches: List<BranchVar>, val journalHook: Boolean = false) {
        companion object {
            private val CONST = Regex("""const val ([A-Z][A-Z0-9_]*)\s*(?::\s*Int\s*)?=\s*(-?\d+)\b(?!\.)""")
            private val REFS_HEAD = Regex("""object (\w+)\s*:\s*(VarpReferences|VarBitReferences)\(\)""")
            private val REF = Regex("""val (\w+)\s*=\s*find\("([^"]+)"""")
            private const val VALUE = """(-?\d+|[A-Z][A-Z0-9_]*)"""
            private val SET_REF =
                Regex("""\b(?:set\w*|VarPlayerIntMapSetter\.set)\(\s*(?:[\w.]+\s*,\s*)?(\w+)\.(\w+)\s*,\s*$VALUE\s*\)""")
            private val ASSIGN_REF = Regex("""vars\[(\w+)\.(\w+)]\s*=\s*$VALUE\b""")
            private val SET_STATE = Regex("""\bsetQuestState\(\s*\w+\s*,\s*$VALUE\s*\)""")
            private val SET_ONE = Regex("""\bset\w*\(\s*$VALUE\s*\)""")

            fun of(quest: QuestDef, root: File): QuestStateScan {
                val dir = File(root, "content/quests/src/main/kotlin/" + quest.definedIn.replace('.', '/'))
                val text = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
                val consts = CONST.findAll(text).associate { it.groupValues[1] to it.groupValues[2].toInt() }
                fun value(token: String): Int? = token.toIntOrNull() ?: consts[token]
                // Refs objects: owner -> (field -> sym), and whether they are varbits.
                val refs = HashMap<String, Pair<Boolean, Map<String, String>>>()
                for (head in REFS_HEAD.findAll(text)) {
                    val body = text.substring(head.range.last).substringBefore("\n}")
                    refs[head.groupValues[1]] =
                        (head.groupValues[2] == "VarBitReferences") to
                            REF.findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
                }
                val ownVarp = runCatching { quest.varp?.invoke()?.internalName }.getOrNull()
                val ownVarbit = runCatching { quest.varbit?.invoke()?.internalName }.getOrNull()
                val main = sortedSetOf(0, quest.complete)
                consts.values.filterTo(main) { it in 1..quest.complete }
                for (m in SET_STATE.findAll(text)) value(m.groupValues[1])?.takeIf { it in 0..quest.complete }?.let(main::add)
                for (m in SET_ONE.findAll(text)) value(m.groupValues[1])?.takeIf { it in 0..quest.complete }?.let(main::add)
                val branchValues = LinkedHashMap<Pair<String, Boolean>, MutableSet<Int>>()
                for (m in SET_REF.findAll(text) + ASSIGN_REF.findAll(text)) {
                    val (owner, field, token) = m.destructured
                    val (varbit, fields) = refs[owner] ?: continue
                    val sym = fields[field] ?: continue
                    val v = value(token) ?: continue
                    if ((!varbit && sym == ownVarp) || (varbit && sym == ownVarbit)) {
                        if (v in 0..quest.complete) main += v
                        continue
                    }
                    branchValues.getOrPut(sym to varbit) { sortedSetOf(0) } += v
                }
                val branches = branchValues.map { (key, values) -> BranchVar(key.first, key.second, values.toList()) }
                return QuestStateScan(main.toList(), branches, "JournalStages.register(" in text)
            }
        }
    }

    private companion object {
        const val BASELINE = "content/quests/src/integration/resources/journal-coverage-baseline.txt"
        /** OK / FAIL / SKIP (didn't boot) per quest, read by tools/ci/quest_dod.py (journal column). */
        const val JOURNAL_TSV = ".data/integ/journal-coverage.tsv"
        /** Full main x branch product up to this many renders, else one branch var at a time. */
        const val MAX_PRODUCT = 4000L
        const val MAX_LISTED = 8

        fun packageOf(quest: QuestDef): String =
            quest.definedIn.substringAfter("org.rsmod.content.quests.").substringBefore('.')

        /** Quest name -> owner (tools/quest-check/quest_owners.tsv). */
        fun owners(): Map<String, String> =
            File(repoRoot(), "tools/quest-check/quest_owners.tsv")
                .takeIf { it.isFile }
                ?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t') }
                ?.filter { it.size >= 2 }
                ?.associate { it[0] to it.last().trim() } ?: emptyMap()

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")
    }
}
