package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.game.entity.Player

/**
 * M5 item 4 (REPORT-ONLY, manager 12-09): at a state the run reached, the quest journal the player
 * would read vs what the spec's `[[journal]]` pins (else the journal file's own stage pins) say it
 * shows. Never throws: a check that can't be made is an `unchecked` result, so a journal row never
 * fails or cuts a run. Results go to [PlaythroughMode.lines] as `SPECJOURNAL` lines; [SpecPlayer]
 * turns them into TSV `journal` rows (not a gap kind).
 */
internal object SpecJournalCheck {
    const val PREFIX = "SPECJOURNAL"

    /** One check: `SPECJOURNAL<TAB>label<TAB>ok|mismatch|unchecked<TAB>detail`. */
    fun line(player: Player, spec: QuestSpec, label: String): String {
        val (verdict, detail) = runCatching { check(player, spec) }.getOrElse { "unchecked" to "check threw: ${it.message}" }
        return listOf(PREFIX, label, verdict, detail).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }

    private fun check(player: Player, spec: QuestSpec): Pair<String, String> {
        val quest = BuiltQuests.all.firstOrNull { it.name == spec.name } ?: return "unchecked" to "quest '${spec.name}' not built"
        val row = quest.listRow
        val book = JournalFile.load(row) ?: return "unchecked" to "no journal file for $row"
        val state = player.questState(quest)
        if (state <= 0) return "unchecked" to "state $state: not started"
        if (state >= quest.complete) {
            val page = QuestJournalText.render(player, row).joinToString(" ") { strip(it) }
            return if ("QUEST COMPLETE!" in page) "ok" to "state $state: complete page" else "mismatch" to "state $state: no QUEST COMPLETE! on the page: ${page.take(200)}"
        }
        val pinned = spec.journal.firstOrNull { rule -> rule.whenAll.all { holds(player, spec, quest.complete, state, it) ?: return "unchecked" to "pin predicate '$it' is not checkable here" } }
        val (step, why) =
            if (pinned != null) {
                pinned.step to "spec [[journal]] ${pinned.whenAll}"
            } else {
                val byStage = book.steps.withIndex().lastOrNull { (_, s) -> s.stage != null && s.stage <= state }
                    ?: return "unchecked" to "state $state: no [[journal]] pin matches and no journal step is pinned at or below it"
                // Several steps on one stage and no pin to pick: the game shows the last (Imp Catcher
                // state 1 without the beads showed "collected all the beads", 12-09); don't copy that.
                val same = book.steps.withIndex().filter { it.value.stage == byStage.value.stage }.map { it.index + 1 }
                if (same.size > 1) return "unchecked" to "state $state: steps $same all pinned to stage ${byStage.value.stage} and no [[journal]] pin matches (ambiguous)"
                (byStage.index + 1) to "journal file stage ${byStage.value.stage}"
            }
        val expected = book.steps.getOrNull(step - 1)?.current ?: return "mismatch" to "pin names step $step; the journal has ${book.steps.size}"
        val actual = QuestJournalText.currentText(player, row)
        return if (actual == expected) {
            "ok" to "state $state: step $step ($why)"
        } else {
            "mismatch" to "state $state: expected step $step ($why) '${expected.take(120)}', shown '${actual.take(120)}'"
        }
    }

    /** The predicates a journal pin uses; null = not checkable from the test (var/flag/hook/..). */
    private fun holds(player: Player, spec: QuestSpec, complete: Int, state: Int, expr: String): Boolean? {
        if (expr.startsWith("!")) return holds(player, spec, complete, state, expr.substring(1))?.not()
        val arg = expr.substringAfter(':', "")
        fun has(obj: String): Boolean = player.inv.any { it != null && runCatching { PlaythroughNames.obj(obj) }.getOrNull() == it.id }
        fun set(name: String): List<String> = spec.items[name] ?: listOf(name)
        return when {
            expr == "started" -> state > 0
            expr == "not_started" -> state == 0
            expr == "complete" -> state >= complete
            expr.startsWith("state") -> compare(state, expr.removePrefix("state"), complete)
            expr.startsWith("carries_all:") -> set(arg).all { has(it) }
            expr.startsWith("carries_any:") -> set(arg).any { has(it) }
            expr.startsWith("carries_none:") -> set(arg).none { has(it) }
            expr.startsWith("carries:") && ':' !in arg -> has(arg)
            else -> null
        }
    }

    private fun compare(value: Int, rest: String, complete: Int): Boolean? {
        val r = rest.trim()
        fun n(s: String): Int? = if (s.trim() == "complete") complete else s.trim().toIntOrNull()
        return when {
            r.startsWith("in ") -> r.removePrefix("in ").split("..").let { (a, b) -> n(a)?.let { lo -> n(b)?.let { hi -> value in lo..hi } } }
            r.startsWith(">=") -> n(r.substring(2))?.let { value >= it }
            r.startsWith("<=") -> n(r.substring(2))?.let { value <= it }
            r.startsWith(">") -> n(r.substring(1))?.let { value > it }
            r.startsWith("<") -> n(r.substring(1))?.let { value < it }
            r.startsWith("=") -> n(r.substring(1))?.let { value == it }
            else -> null
        }
    }

    private fun strip(s: String): String = s.replace(Regex("<[^>]+>"), "").trim()

    /**
     * The journal file (framework/journals/<row>.journal) as the test reads it: per `step` its
     * stage pin and its current text, as [QuestJournalText.currentText] renders one (the dark-blue
     * lines, tags stripped, joined by a space).
     */
    class JournalFile(val steps: List<Step>) {
        class Step(val stage: Int?, val current: String)

        companion object {
            fun load(row: String): JournalFile? {
                val text =
                    QuestJournalText::class.java.getResourceAsStream("/org/rsmod/content/quests/framework/journals/$row.journal")
                        ?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return null
                val steps = ArrayList<Step>()
                var stage: Int? = null
                var lines = ArrayList<String>()
                var open = false
                fun flush() {
                    if (open) steps += Step(stage, lines.filter { it.startsWith("<col=000080>") }.joinToString(" ") { strip(it) }.trim())
                }
                for (raw in text.lines()) {
                    val parts = raw.split('\t')
                    when (parts[0]) {
                        "step" -> {
                            flush()
                            open = true
                            stage = parts.getOrNull(2)?.trim()?.toIntOrNull()
                            lines = ArrayList()
                        }
                        "line" -> if (open) lines += parts.drop(1).joinToString("\t")
                        "done" -> {
                            flush()
                            open = false
                        }
                    }
                }
                flush()
                return JournalFile(steps)
            }
        }
    }
}
