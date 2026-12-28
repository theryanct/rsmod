package org.rsmod.content.quests.framework

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.events.WorldMapFlagRequest
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onIfOpen
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.dbrow.DbRowTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * The quest journal. The rev 243 quest list (cs2 2633) makes one child per quest with child index =
 * the quest's id (dbtable `quest` column 0), ops 1 "View info", 2 "Read journal", ...; the client
 * only sends those clicks once the server enables the ops (IF_SETEVENTS).
 *
 * The text is the OSRS Wiki's journal transcript for the quest ([JournalBook], resources
 * `journals/<dbrow>.journal`, from tools/quests/journals_from_wiki.py), as in OSRS:
 * - not started: the start text, difficulty, length, ... and the requirements, struck through
 *   once met (red while not);
 * - in progress: every step so far, the finished ones struck through and the current one in the
 *   journal's colours (dark blue text, dark red names and places). The Wiki records one snapshot
 *   per milestone; the snapshot shown is the last one whose stage the quest has reached (a stage
 *   pinned in the file, else the snapshots are spread evenly over the quest's states; the current
 *   lines of earlier snapshots pinned to that same stage stay current, not struck);
 * - complete: the finished story, "QUEST COMPLETE!" and the rewards.
 * A built quest without a Wiki journal shows a short summary (and is logged once).
 */
class QuestJournal
@Inject
constructor(
    private val protectedAccess: ProtectedAccessLauncher,
    private val statTypes: StatTypeList,
    private val dbRows: DbRowTypeList,
) : PluginScript() {
    private val loggedMissing = HashSet<String>()
    private val loggedCut = HashSet<String>()
    /** Cache quest dbrow ids by name (quest_ids.txt's rows). */
    private val rowIds: Map<String, Int> by lazy {
        dbRows.values.mapNotNull { row -> row.internalName?.let { it to row.id } }.toMap()
    }

    override fun ScriptContext.startup() {
        onIfOpen(interfaces.questlist) { player.enableQuestOps() }
        for (list in JournalComponents.lists) {
            onIfOverlayButton(list) {
                // "Show on map" (cs2 questlist_draw's op 3): the world map, flagged at the quest's start.
                if (op == IfButtonOp.Op3) {
                    val start = startCoord(comsub)
                    GameplayLog.input(player) { "questlist show on map id=$comsub start=$start" }
                    if (start != null) eventBus.publish(WorldMapFlagRequest(player, start))
                    return@onIfOverlayButton
                }
                if (op == IfButtonOp.Op1 || op == IfButtonOp.Op2) {
                    val id = comsub
                    // Another quest clicked while our journal / overview is open switches to it
                    // (an open modal blocks protected access otherwise).
                    val open = player.ui.modals.values
                    if (JournalInterfaces.questjournal.id in open || JournalInterfaces.overview.id in open) {
                        player.ifClose(eventBus)
                    }
                    protectedAccess.launch(player) { openFromList(id) }
                }
            }
        }
        // Switch View (rev 243): journal <-> overview for the quest last opened.
        onIfModalButton(JournalComponents.switch) { latestQuestId()?.let { openOverview(it) } }
        onIfModalButton(OverviewComponents.switch) { latestQuestId()?.let { openJournal(it) } }
    }

    private fun Player.enableQuestOps() {
        for (list in JournalComponents.lists) {
            ifSetEvents(list, 0..MAX_QUEST_ID, IfEvent.Op1, IfEvent.Op2, IfEvent.Op3, IfEvent.Op4, IfEvent.Op5, IfEvent.Op6)
        }
    }

    /** The quest's start coord (cache dbrow column `quest:startcoord`), packed; null if none. */
    private fun startCoord(questId: Int): Int? {
        val name = QuestIds.byId[questId]?.row ?: return null
        val row = rowIds[name]?.let { dbRows[it] } ?: return null
        return (row.data[START_COORD_COLUMN]?.firstOrNull() as? Int)?.takeIf { it >= 0 }
    }

    /** The quest:id of the dbrow in `latest_quest_journal` (the quest whose page is open). */
    private fun ProtectedAccess.latestQuestId(): Int? {
        val row = vars[JournalVarps.latest]
        val name = rowIds.entries.firstOrNull { it.value == row }?.key ?: return null
        return QuestIds.byId.entries.firstOrNull { it.value.row == name }?.key
    }

    /** The list click: a quest not started yet opens its overview, as in OSRS. */
    private fun ProtectedAccess.openFromList(questId: Int) {
        val entry = QuestIds.byId[questId] ?: return openJournal(questId)
        val quest = BuiltQuests.all.firstOrNull { it.listRow == entry.row }
        val started = quest != null && player.questState(quest) > 0
        if (!started && rowIds[entry.row] != null) openOverview(questId) else openJournal(questId)
    }

    /**
     * The quest overview (questjournal_overview): the client's cs2 lists the cache quest row's
     * requirements and recommendations (skills, quests, quest points, combat) coloured met /
     * unmet. The server sends the start text and the components (Ryan 2026-11-29).
     */
    private fun ProtectedAccess.openOverview(questId: Int) {
        val entry = QuestIds.byId[questId]
        GameplayLog.input(player) { "questjournal overview id=$questId row=${entry?.row}" }
        if (entry == null) return
        val row = rowIds[entry.row] ?: return openJournal(questId)
        vars[JournalVarps.latest] = row
        ifOpenMainModal(JournalInterfaces.overview)
        ifSetText(OverviewComponents.title, entry.title)
        val o = OverviewComponents
        ClientScripts.questJournalOverview(
            player,
            row,
            QuestJournalText.startText(entry.row),
            listOf(o.universe, o.contentInner, o.contentOuter, o.scrollbar, o.inner, o.container, o.scroll)
                .map { it.packed },
            player.combatLevel,
        )
        ifSetEvents(o.switch, -1..-1, IfEvent.Op1)
    }

    private fun ProtectedAccess.openJournal(questId: Int) {
        val entry = QuestIds.byId[questId]
        GameplayLog.input(player) { "questjournal id=$questId row=${entry?.row}" }
        if (entry == null) return
        rowIds[entry.row]?.let { vars[JournalVarps.latest] = it }
        val quest = BuiltQuests.all.firstOrNull { it.listRow == entry.row }
        if (quest != null && !QuestJournalText.hasJournal(entry.row) && loggedMissing.add(entry.row)) {
            logger.info { "Quest journal: no Wiki journal for ${entry.row} (${entry.title})." }
        }
        val text = QuestJournalText.render(player, entry.row, statTypes).map { it.replace("{player}", player.displayName) }
        val lines =
            QuestJournalText.fit(text) {
                if (loggedCut.add(entry.row)) {
                    logger.warn { "Quest journal: ${entry.row} still over ${QuestJournalText.PAGE_LINES} lines without its struck lines; its start is cut." }
                }
            }
        ifOpenMainModal(JournalInterfaces.questjournal)
        ifSetText(JournalComponents.title, entry.title)
        for ((index, component) in JournalComponents.lines.withIndex()) {
            ifSetText(component, lines.getOrElse(index) { "" })
        }
        JournalComponents.resizeScroll(player, minOf(lines.size, JournalComponents.lines.size))
        ifSetEvents(JournalComponents.switch, -1..-1, IfEvent.Op1)
    }

    internal companion object {
        const val MAX_QUEST_ID = 300
        /** Cache dbcol `quest:startcoord` (dbtable quest, column 13). */
        const val START_COORD_COLUMN = 13
        /** Visible characters per journal line (the qj components' width in the p12 font). */
        const val LINE_WIDTH = 56

        /**
         * Splits [text] into journal lines of at most [LINE_WIDTH] visible characters at spaces,
         * re-opening the colour and strike tags that span the break (each component is one line).
         */
        fun wrap(text: String): List<String> {
            if (text.isEmpty()) return listOf("")
            val tokens = Regex("""<[^>]+>|[^<\s]+|\s+""").findAll(text).map { it.value }.toList()
            val out = ArrayList<String>()
            val open = ArrayList<String>()
            val line = StringBuilder()
            var width = 0
            fun flush() {
                val closes = open.asReversed().joinToString("") { if (it.startsWith("<col")) "</col>" else "</str>" }
                out += line.toString().trimEnd() + closes
                line.clear()
                line.append(open.joinToString(""))
                width = 0
            }
            for (token in tokens) {
                when {
                    token.startsWith("</") -> {
                        val idx = open.indexOfLast { (token == "</col>") == it.startsWith("<col") }
                        if (idx >= 0) open.removeAt(idx)
                        line.append(token)
                    }
                    token.startsWith("<") -> {
                        open += token
                        line.append(token)
                    }
                    token.isBlank() -> if (width > 0) {
                        line.append(' ')
                        width++
                    }
                    else -> {
                        if (width > 0 && width + token.length > LINE_WIDTH) flush()
                        line.append(token)
                        width += token.length
                    }
                }
            }
            out += line.toString().trimEnd()
            return out
        }
    }
}

/**
 * The quest journal's text, as the modal shows it before line wrapping (and `{player}`), for one
 * quest list row: the Wiki journal at the player's progress, or the built quest's summary. Shared
 * by [QuestJournal] and the integration check QuestJournalCoverageTest, so the check renders
 * exactly what the modal would.
 */
public object QuestJournalText {
    /** Text lines the journal window holds: questjournal:qj1..qj210 in the rev 243 cache. */
    public const val PAGE_LINES: Int = 210

    public fun hasJournal(row: String): Boolean = JournalBook.forRow(row) != null

    /**
     * [text]'s lines wrapped as the window fills them ([QuestJournal.wrap]), fitted to [max]
     * (rsmod-backlog#1639). A page that fits is returned as it is. A longer one used to lose its end (the newest
     * step, a done page's "Rewards:"); now its oldest struck-through lines (finished steps) are left out until it
     * fits, each with the blank line right after it, so no run of blanks is left where a step was. The first line
     * and every other line that isn't struck through stay. If it still doesn't fit, its
     * end is kept and [onCut] runs. Authored: the real journal is shorter than the Wiki quick guides ours come
     * from, and never needs this.
     */
    public fun fit(text: List<String>, max: Int = PAGE_LINES, onCut: () -> Unit = {}): List<String> {
        val wrapped = text.map { QuestJournal.wrap(it) }
        var total = wrapped.sumOf { it.size }
        if (total <= max) return wrapped.flatten()
        val keep = BooleanArray(text.size) { true }
        for (index in 1 until text.size) {
            if (total <= max) break
            if (keep[index] && struck(text[index])) {
                keep[index] = false
                total -= wrapped[index].size
                val next = index + 1
                if (next < text.size && blank(text[next])) {
                    keep[next] = false
                    total -= wrapped[next].size
                }
            }
        }
        val lines = wrapped.filterIndexed { index, _ -> keep[index] }.flatten()
        if (lines.size <= max) return lines
        onCut()
        return lines.takeLast(max)
    }

    /** [line] shows nothing (an empty line, or tags only). */
    private fun blank(line: String): Boolean = line.replace(Regex("<[^>]+>"), "").isBlank()

    /** Every visible character of [line] is inside <str>..</str> (a finished journal line). */
    private fun struck(line: String): Boolean {
        if ("<str>" !in line) return false
        val outside = line.replace(Regex("<str>.*?(</str>|$)"), "").replace(Regex("<[^>]+>"), "")
        return outside.isBlank()
    }

    /**
     * The overview's start text, after the client's "I can start this quest by ": from the Wiki
     * journal's first line ("I can start this quest by talking to the Cook in ..."), else blank.
     */
    public fun startText(row: String): String {
        val first = (JournalBook.forRow(row)?.before?.firstOrNull() as? JournalBook.Before.Text)?.text
        val plain = first?.removePrefix("<col=000080>")?.removeSuffix("</col>") ?: return ""
        val cut = Regex("^I can start this (?:mini)?quest by ").find(plain) ?: return ""
        return plain.substring(cut.range.last + 1)
    }

    /** [statTypes] null: skill requirement lines aren't judged (shown as not checkable). */
    public fun render(player: Player, row: String, statTypes: StatTypeList? = null): List<String> {
        val quest = BuiltQuests.all.firstOrNull { it.listRow == row }
        val book = JournalBook.forRow(row)
        return with(player) {
            when {
                quest == null -> book?.let { notStarted(it, statTypes) } ?: listOf("", "Not yet available on this server.")
                book == null -> summary(quest)
                else -> pages(quest, book, statTypes)
            }
        }
    }

    /**
     * What a journal file is missing whatever the state: snapshots without a line (they render
     * an empty journal) and an empty not-started text.
     */
    public fun emptyParts(row: String): List<String> {
        val book = JournalBook.forRow(row) ?: return emptyList()
        val out = ArrayList<String>()
        if (book.before.none { it.visible() }) out += "no not-started text"
        for ((index, step) in book.steps.withIndex()) {
            if (step.lines.none { visible(it) }) out += "step ${index + 1} has no lines"
        }
        return out
    }

    /**
     * The journal's pinning against its quest: 1-based `step` numbers with no stage (they fall back
     * to an even spread over the states, which rarely matches the quest: Observatory Quest showed
     * the lens step through the whole dungeon stage, live 2026-11-29).
     */
    public fun unpinnedSteps(row: String): List<Int> {
        val book = JournalBook.forRow(row) ?: return emptyList()
        return book.steps.withIndex().filter { it.value.pinned == null }.map { it.index + 1 }
    }

    /**
     * Pins that can't be right: below 1 or at/after [complete] (an in-progress page never reaches
     * them), or lower than an earlier step's (the earlier step could then never show).
     */
    public fun badPins(row: String, complete: Int): List<String> {
        val book = JournalBook.forRow(row) ?: return emptyList()
        val out = ArrayList<String>()
        var last = 0
        for ((index, step) in book.steps.withIndex()) {
            val pin = step.pinned ?: continue
            if (pin < 1 || pin >= complete) out += "step ${index + 1} pinned to $pin (states 1..${complete - 1})"
            if (pin < last) out += "step ${index + 1} pinned to $pin, below an earlier step's $last"
            last = maxOf(last, pin)
        }
        return out
    }

    /** Text with something to read once the colour/strike tags are gone. */
    public fun visible(line: String): Boolean = line.replace(Regex("<[^>]+>"), "").isNotBlank()

    private fun JournalBook.Before.visible(): Boolean =
        when (this) {
            is JournalBook.Before.Text -> visible(text)
            is JournalBook.Before.Requirement -> visible(text)
        }

    private fun Player.pages(quest: QuestDef, book: JournalBook, statTypes: StatTypeList?): List<String> {
        val state = questState(quest)
        return when {
            state <= 0 -> notStarted(book, statTypes)
            state >= quest.complete -> {
                // A quest with per-route endings (Shield of Arrav's gangs) picks its own.
                val own = JournalStages.doneFor(quest, this)?.let { book.steps.getOrNull(it - 1) }?.lines
                val done = own ?: book.done.ifEmpty { listOf("<col=ff0000>QUEST COMPLETE!</col>") }
                done + listOf("", "<col=000080>Rewards:</col>") + quest.rewards.map { "<col=800000>$it</col>" }
            }
            else -> (snapshot(quest, book, state) ?: summary(quest)) + JournalStages.extraFor(quest, this)
        }
    }

    /** The in-progress snapshot's lines: the quest's own pick ([JournalStages.register]), else by pins. */
    private fun Player.snapshot(quest: QuestDef, book: JournalBook, state: Int): List<String>? {
        val custom = JournalStages.snapshotFor(quest, this)?.let { book.steps.getOrNull(it - 1) }
        return custom?.lines ?: book.linesFor(state, quest.complete)
    }

    /**
     * The in-progress snapshot's current text: every unstruck dark-blue line of it, tags removed,
     * joined; not the [JournalStages.registerExtra] lines (Dragon Slayer's checklist) and blank when
     * not started or complete (no "Rewards:"). The playthrough runner's QH-TRACE line carries it
     * (tools/quest-check/qh_semantic.py TRACE-JOURNAL); it used to take the page's last dark-blue
     * line, which was a checklist entry, "Rewards:" or the last of a multi-line step.
     */
    public fun currentText(player: Player, row: String): String {
        val quest = BuiltQuests.all.firstOrNull { it.listRow == row } ?: return ""
        val book = JournalBook.forRow(row) ?: return ""
        return with(player) {
            val state = questState(quest)
            if (state <= 0 || state >= quest.complete) return ""
            val lines = snapshot(quest, book, state) ?: return ""
            lines
                .filter { it.startsWith("<col=000080>") }
                .joinToString(" ") { it.replace(Regex("<[^>]+>"), "").trim() }
                .trim()
        }
    }

    private fun Player.notStarted(book: JournalBook, statTypes: StatTypeList?): List<String> =
        book.before.map { line ->
            when (line) {
                is JournalBook.Before.Text -> line.text
                is JournalBook.Before.Requirement ->
                    when (meets(line.text, statTypes)) {
                        true -> "<str>${line.text}</str>"
                        false -> "<col=800000>${line.text}</col>"
                        // Not a skill/quest/points line (e.g. "Ability to defeat a level 70 monster").
                        null -> "<col=000080>${line.text}</col>"
                    }
            }
        }

    /**
     * A Wiki requirement line ("Level 20 Crafting", "32 Quest Points", a quest name...) met?
     * `null` when it isn't one the server can check.
     */
    private fun Player.meets(text: String, statTypes: StatTypeList?): Boolean? {
        val t = text.trim().removeSuffix(".")
        Regex("""^(?:Level )?(\d+) ([A-Za-z]+)(?: \(boostable\))?$""").find(t)?.let { m ->
            val level = m.groupValues[1].toInt()
            val name = m.groupValues[2]
            if (name.equals("Quest", true)) return questPoints >= level
            val stat = statTypes?.values?.firstOrNull { it.displayName.equals(name, ignoreCase = true) }
            if (stat != null) return statBase(stat) >= level
        }
        Regex("""^(\d+) Quest Points?$""", RegexOption.IGNORE_CASE).find(t)?.let {
            return questPoints >= it.groupValues[1].toInt()
        }
        Regex("""^Combat Level (\d+)$""", RegexOption.IGNORE_CASE).find(t)?.let {
            return combatLevel >= it.groupValues[1].toInt()
        }
        val name = t.removePrefix("Completion of ").trim()
        val quest = BuiltQuests.all.firstOrNull { it.name.equals(name, true) }
        if (quest != null) return isQuestComplete(quest)
        // An unbuilt quest can't be done yet; anything else isn't checkable.
        return if (QuestIds.byId.values.any { it.title.equals(name, true) }) false else null
    }

    private fun Player.summary(quest: QuestDef): List<String> {
        val state = questState(quest)
        return when {
            state <= 0 -> listOf("", "<col=000080>I haven't started this quest yet.</col>")
            state >= quest.complete ->
                listOf("", "<col=ff0000>QUEST COMPLETE!</col>", "", "<col=000080>Rewards:</col>") +
                    quest.rewards.map { "<col=800000>$it</col>" }
            else -> listOf("", "<col=000080>I have started this quest.</col>")
        }
    }
}

/**
 * Per-quest journal progress for quests whose progress isn't (only) the quest var, e.g. The
 * Fremennik Trials' trials in server varps: register from the quest's startup with the snapshot
 * (1-based `step` number in its journal file) to show, or `null` to fall back to the stage.
 */
public object JournalStages {
    private val hooks = HashMap<String, (Player) -> Int?>()
    private val doneHooks = HashMap<String, (Player) -> Int?>()
    private val extraHooks = HashMap<String, (Player) -> List<String>>()

    /**
     * The latest registration wins: a quest script's `startup()` runs again on every test scope
     * (the booted server already ran it), like [QuestRewards.register].
     */
    public fun register(quest: QuestDef, snapshot: (Player) -> Int?) {
        hooks[quest.listRow] = snapshot
    }

    /**
     * The completed page for quests with per-route endings: the 1-based `step` whose lines replace
     * the file's `done` text (the rewards are still added), or `null` for the `done` text.
     */
    public fun registerDone(quest: QuestDef, snapshot: (Player) -> Int?) {
        doneHooks[quest.listRow] = snapshot
    }

    /**
     * Live lines added under the in-progress snapshot (not the not-started or completed pages),
     * e.g. Rag and Bone Man's wish list: every bone with its creature and place, struck once
     * handed in, as the OSRS journal lists them.
     */
    public fun registerExtra(quest: QuestDef, lines: (Player) -> List<String>) {
        extraHooks[quest.listRow] = lines
    }

    internal fun snapshotFor(quest: QuestDef, player: Player): Int? = hooks[quest.listRow]?.invoke(player)

    internal fun extraFor(quest: QuestDef, player: Player): List<String> =
        extraHooks[quest.listRow]?.invoke(player) ?: emptyList()

    internal fun doneFor(quest: QuestDef, player: Player): Int? = doneHooks[quest.listRow]?.invoke(player)
}

/** One quest's Wiki journal, from resources `journals/<dbrow>.journal`. */
internal class JournalBook(val before: List<Before>, val steps: List<Step>, val done: List<String>) {
    sealed class Before {
        class Text(val text: String) : Before()

        class Requirement(val text: String) : Before()
    }

    class Step(val pinned: Int?, val lines: List<String>)

    /** The last snapshot reached at [state] (pinned stages, else spread over 1 until [complete]). */
    fun stepFor(state: Int, complete: Int): Step? {
        var current = steps.firstOrNull() ?: return null
        for ((index, step) in steps.withIndex()) {
            val from = step.pinned ?: (1 + index * (complete - 1) / steps.size)
            if (state >= from) current = step
        }
        return current
    }

    /**
     * [stepFor]'s lines, with the current lines of every earlier step pinned to the same stage shown
     * current again (dark blue, not struck): a stage the Wiki splits into several snapshots showed only
     * its last one, the earlier ones struck through as if done (Tale of the Righteous 3: "Investigate the
     * skeleton" while the device was still to push; 56 such steps in 7 journals, 2026-11-30). Steps
     * pinned to 1 stay struck: the start actions (Queen of Thieves pins steps 1 and 2 to 1, Tale of
     * the Righteous's step 2 "Speak to Phileas Rimor" is pinned 1). Checked on the 7 journals: every
     * other earlier same-pin step whose text QH matches is pending at that stage (none only done).
     */
    fun linesFor(state: Int, complete: Int): List<String>? {
        val step = stepFor(state, complete) ?: return null
        // Not the stage-1 group: its earlier steps are the start actions, done once the quest is started.
        val pin = step.pinned?.takeIf { it > 1 } ?: return step.lines
        val index = steps.indexOf(step)
        var first = index
        while (first > 0 && steps[first - 1].pinned == pin) first--
        if (first == index) return step.lines
        val current = HashMap<String, String>()
        for (k in first until index) {
            for (line in steps[k].lines) if (line.startsWith(CURRENT)) current[plain(line)] = line
        }
        return step.lines.map { line -> if (line.startsWith("<str>")) current[plain(line)] ?: line else line }
    }

    companion object {
        private const val CURRENT = "<col=000080>"
        private val TAG = Regex("<[^>]+>")
        private val cache = HashMap<String, JournalBook?>()

        private fun plain(line: String): String = line.replace(TAG, "").trim()

        fun forRow(row: String): JournalBook? =
            synchronized(cache) { cache.getOrPut(row) { load(row) } }

        private fun load(row: String): JournalBook? {
            val stream = JournalBook::class.java.getResourceAsStream("journals/$row.journal") ?: return null
            val before = ArrayList<Before>()
            val steps = ArrayList<Step>()
            val done = ArrayList<String>()
            var lines: MutableList<String>? = null
            var pinned: Int? = null
            fun close() {
                lines?.let { steps += Step(pinned, it) }
                lines = null
            }
            stream.bufferedReader().useLines { input ->
                for (raw in input) {
                    if (raw.startsWith("#") || raw.isBlank()) continue
                    val p = raw.split('\t')
                    val text = p.getOrElse(1) { "" }
                    when (p[0]) {
                        "before" -> before += Before.Text(text)
                        "req" -> before += Before.Requirement(text)
                        "step" -> {
                            close()
                            pinned = p.getOrNull(2)?.toIntOrNull()
                            lines = ArrayList()
                        }
                        "line" -> lines?.add(text)
                        "done" -> done += text
                    }
                }
            }
            close()
            if (steps.isEmpty() && done.isEmpty()) return null
            return JournalBook(before, steps, done)
        }
    }
}

/** Quest id (the quest list child index) -> dbrow name and title, from `quest_ids.txt`. */
internal object QuestIds {
    class Entry(val row: String, val title: String)

    val byId: Map<Int, Entry> by lazy {
        val stream =
            checkNotNull(QuestIds::class.java.getResourceAsStream("quest_ids.txt")) { "quest_ids.txt missing" }
        stream.bufferedReader().useLines { lines ->
            lines
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size >= 3 }
                .associate { it[0].toInt() to Entry(it[1], it[2]) }
        }
    }
}

internal object JournalInterfaces : InterfaceReferences() {
    val questjournal = find("questjournal")
    val overview = find("questjournal_overview")
}

internal object JournalVarps : VarpReferences() {
    /** The quest dbrow whose journal / overview was opened last (the cs2 shows Switch by it). */
    val latest = find("latest_quest_journal")
}

internal object OverviewComponents : ComponentReferences() {
    val universe = find("questjournal_overview:universe")
    val inner = find("questjournal_overview:inner")
    val scroll = find("questjournal_overview:scroll")
    val container = find("questjournal_overview:container")
    val title = find("questjournal_overview:title")
    val contentOuter = find("questjournal_overview:content_outer")
    val contentInner = find("questjournal_overview:content_inner")
    val scrollbar = find("questjournal_overview:scrollbar")
    val switch = find("questjournal_overview:switch")
}

internal object JournalComponents : ComponentReferences() {
    /** The list's layers (the cs2 creates the quest children on one of them). */
    val lists = listOf(find("questlist:list"), find("questlist:list_container"), find("questlist:container"))
    val title = find("questjournal:title")
    val switch = find("questjournal:switch")
    /** The journal's text lines (qj1-qj210). */
    val lines = (1..LINES).map { find("questjournal:qj$it") }
    private val universe = find("questjournal:universe")
    private val inner = find("questjournal:inner")
    private val container = find("questjournal:container")
    private val scroll = find("questjournal:scroll")
    private val scrollbar = find("questjournal:scrollbar")
    private val textlayer = find("questjournal:textlayer")

    /**
     * Once the lines are in: the window frame ([ClientScripts.questJournalSize]) and the scroll
     * height for [lineCount] lines ([ClientScripts.questJournalLines]; this one makes it scroll).
     */
    fun resizeScroll(player: Player, lineCount: Int) {
        ClientScripts.questJournalSize(
            player,
            universe.packed,
            inner.packed,
            container.packed,
            scroll.packed,
            scrollbar.packed,
            textlayer.packed,
        )
        // Last, so the line count wins over any scrollbar refresh the frame resize does.
        ClientScripts.questJournalLines(player, lineCount)
    }

    private const val LINES = QuestJournalText.PAGE_LINES
}

/**
 * Opens the quest journal window with [title] and [text] (wrapped like a quest's journal), for
 * other journals that use it: the Achievement Diary task lists.
 */
public fun ProtectedAccess.openTextJournal(title: String, text: List<String>) {
    val lines = text.flatMap { QuestJournal.wrap(it) }
    ifOpenMainModal(JournalInterfaces.questjournal)
    ifSetText(JournalComponents.title, title)
    for ((index, component) in JournalComponents.lines.withIndex()) {
        ifSetText(component, lines.getOrElse(index) { "" })
    }
    JournalComponents.resizeScroll(player, minOf(lines.size, JournalComponents.lines.size))
}
