package org.rsmod.content.quests.framework

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.game.type.npc.NpcType

/**
 * A quest's dialogue tree, generated from the OSRS Wiki "Transcript:<Quest>" page by
 * tools/quests/transcript_to_dialogue.py (`<quest>.dialogue` resource next to the quest).
 *
 * Each section ("Starting off", "Talking to the Cook again", ...) is a list of nodes; option and
 * condition nodes own the deeper nodes that follow them.
 */
public class QuestDialogue
private constructor(
    private val sections: Map<String, List<Node>>,
    /** The package of the class it was [load]ed next to ("" when parsed directly). */
    public val origin: String = "",
) {
    public sealed class Node(public val children: MutableList<Node> = mutableListOf()) {
        /** The dialogue this node was parsed from (for cross-section `above` lookups). */
        internal var owner: QuestDialogue? = null

        public class Line(public val speaker: String, public val text: String) : Node()

        public class Select(public val title: String) : Node()

        public class Option(public val label: String) : Node()

        public class Cond(public val text: String) : Node()

        public class Box(public val text: String) : Node()

        public class Action(public val tag: String) : Node()
    }

    internal fun allSections(): Collection<List<Node>> = sections.values

    public fun section(title: String): List<Node> {
        recorder?.invoke(this, title)
        return sections[title] ?: error("Quest dialogue has no section \"$title\".")
    }

    /** [title]'s nodes without recording a lookup (null when there is no such section). */
    public fun peek(title: String): List<Node>? = sections[title]

    /** Every section title, in transcript order. */
    public fun titles(): List<String> = sections.keys.toList()

    /**
     * The nodes under [section]'s first option labelled [option] (searched depth-first), for when
     * a conversation starts mid-menu (e.g. an item used on an npc whose Talk-to another module
     * owns).
     */
    public fun branch(section: String, option: String): List<Node> {
        fun find(nodes: List<Node>): List<Node>? {
            for (node in nodes) {
                if (node is Node.Option && node.label == option) return node.children
                find(node.children)?.let { return it }
            }
            return null
        }
        return find(section(section)) ?: error("Section \"$section\" has no option \"$option\".")
    }

    /** How many lines of [section] (at any depth) say exactly [text]; 0 when there is no such section. */
    public fun lineCount(section: String, text: String): Int {
        fun count(nodes: List<Node>): Int =
            nodes.sumOf { (if (it is Node.Line && it.text == text) 1 else 0) + count(it.children) }
        return count(peek(section) ?: return 0)
    }

    /** How many of [section]'s own (top-level) lines say exactly [text]; 0 when there is no such section. */
    public fun topLevelCount(section: String, text: String): Int =
        peek(section)?.count { it is Node.Line && it.text == text } ?: 0

    /**
     * [section] up to and including its top-level line saying [text]: a scene that breaks part-way (the rest
     * picked up later with [from]). The line must be one of the section's own, not inside a menu or branch.
     */
    public fun until(section: String, text: String): List<Node> {
        val nodes = section(section)
        val at = nodes.indexOfFirst { it is Node.Line && it.text == text }
        check(at >= 0) { "Section \"$section\" has no top-level line \"$text\"." }
        return nodes.subList(0, at + 1)
    }

    /**
     * [section] picked up at its one line saying [text] (a resume point: the chat was closed
     * after it): that line and what follows it, then, outward, what follows each enclosing node,
     * as the section would have gone on. An enclosing option or condition skips the rest of its
     * group (the menu or branch was already decided).
     */
    public fun from(section: String, text: String): List<Node> {
        fun path(nodes: List<Node>): List<Pair<List<Node>, Int>>? {
            for ((i, node) in nodes.withIndex()) {
                if (node is Node.Line && node.text == text) return listOf(nodes to i)
                path(node.children)?.let { return it + (nodes to i) }
            }
            return null
        }
        val found = path(section(section)) ?: error("Section \"$section\" has no line \"$text\".")
        val out = ArrayList<Node>()
        for ((depth, step) in found.withIndex()) {
            val (nodes, i) = step
            var next = if (depth == 0) i else i + 1
            val held = nodes[i]
            if (depth > 0 && (held is Node.Option || held is Node.Cond)) {
                while (next < nodes.size && nodes[next]::class == held::class) next++
            }
            out += nodes.subList(next, nodes.size)
        }
        return out
    }

    public companion object {
        /**
         * Test-only (SharedNpcTalkTest): called with (dialogue, title) each time a [section] is
         * looked up to be played. Recording only; null outside that test.
         */
        @Volatile public var recorder: ((QuestDialogue, String) -> Unit)? = null

        /** Loads `<name>.dialogue` from [anchor]'s resource package. */
        public fun load(anchor: Class<*>, name: String): QuestDialogue {
            val input =
                checkNotNull(anchor.getResourceAsStream("$name.dialogue")) {
                    "$name.dialogue not found next to ${anchor.name}"
                }
            val lines = input.bufferedReader().use { it.readLines() }
            return parse(lines, anchor.packageName)
        }

        internal fun parse(lines: List<String>, origin: String = ""): QuestDialogue {
            val sections = LinkedHashMap<String, MutableList<Node>>()
            var current: MutableList<Node>? = null
            // Stack of (depth, node) for attaching children to the nearest shallower node.
            val stack = ArrayDeque<Pair<Int, Node>>()
            for (raw in lines) {
                if (raw.isBlank() || raw.startsWith("#")) continue
                val p = raw.split('\t')
                val depth = p[0].toInt()
                if (p[1] == "section") {
                    // Repeated Wiki headings become "Title (2)", "Title (3)", ...
                    var title = p[2]
                    var copy = 2
                    while (title in sections) title = "${p[2]} (${copy++})"
                    current = mutableListOf<Node>().also { sections[title] = it }
                    stack.clear()
                    continue
                }
                val list = current ?: continue
                val node =
                    when (p[1]) {
                        "line" -> Node.Line(p[2], p.getOrElse(3) { "" })
                        "select" -> Node.Select(p[2])
                        "option" -> Node.Option(p[2])
                        "cond" -> Node.Cond(p[2])
                        "box" -> Node.Box(p[2])
                        "action" -> Node.Action(p[2])
                        else -> continue
                    }
                while (stack.isNotEmpty() && stack.last().first >= depth) {
                    stack.removeLast()
                }
                val parent = stack.lastOrNull()?.second
                if (parent != null) parent.children += node else list += node
                stack.addLast(depth to node)
            }
            for (nodes in sections.values) hoistSelectOptions(nodes)
            for (nodes in sections.values) foldStrays(nodes)
            val dialogue = QuestDialogue(sections, origin)
            fun own(nodes: List<Node>) {
                for (node in nodes) {
                    node.owner = dialogue
                    own(node.children)
                }
            }
            for (nodes in sections.values) own(nodes)
            return dialogue
        }

        /**
         * Some Wiki transcripts indent a menu's options one level under its `tselect` (The
         * Fremennik Trials: Brundt's "Start The Fremennik Trials quest?"). Parsed as the select's
         * children, those options were never offered and the menu was skipped. They are moved up
         * to follow the select, as the usual same-depth layout has them.
         */
        private fun hoistSelectOptions(nodes: MutableList<Node>) {
            var i = 0
            while (i < nodes.size) {
                val node = nodes[i]
                if (node is Node.Select && node.children.isNotEmpty() && node.children.all { it is Node.Option }) {
                    nodes.addAll(i + 1, node.children)
                    node.children.clear()
                }
                i++
            }
            for (node in nodes) hoistSelectOptions(node.children)
        }

        /**
         * Wiki transcripts sometimes indent a branch's last line one level too shallow, leaving it
         * between two options of the same menu (Restless Ghost: Father Aereck's "Take care
         * travelling..." sits between "Yes" and "No"). That split the menu, so its options ran
         * without being offered. A run of lines/boxes/actions between two options is folded into
         * the preceding option's branch.
         */
        private fun foldStrays(nodes: MutableList<Node>) {
            var i = 0
            while (i < nodes.size) {
                val node = nodes[i]
                if (node is Node.Option) {
                    var j = i + 1
                    while (j < nodes.size && nodes[j].isStray()) j++
                    if (j > i + 1 && j < nodes.size && nodes[j] is Node.Option) {
                        val strays = nodes.subList(i + 1, j)
                        node.children += strays
                        strays.clear()
                    }
                }
                i++
            }
            for (node in nodes) foldStrays(node.children)
        }

        private fun Node.isStray(): Boolean = this is Node.Line || this is Node.Box || this is Node.Action
    }
}

/** What a quest supplies to run its transcript: conditions, option/box side effects. */
public interface QuestDialogueHooks {
    /** Whether the transcript condition (exact Wiki text) holds; unknown conditions are false. */
    public fun condition(text: String): Boolean = false

    /** Called when the player picks [label], before its branch runs (e.g. start the quest). */
    public suspend fun Dialogue.onOption(label: String) {}

    /**
     * A transcript box (item hand-ins etc.). Return `true` when the quest handled it itself;
     * otherwise the text is shown in a message box.
     */
    public suspend fun Dialogue.onBox(text: String): Boolean = false

    /**
     * Every transcript action except end / initial: "continues" etc., and also the flow tags
     * above / below / other / previous (which then re-show the enclosing menu, unless
     * [takesOver] says the hook replaces that flow).
     */
    public suspend fun Dialogue.onAction(tag: String) {}

    /** Just before a transcript line (exact Wiki text) is shown: a spec's `marks` (resume points). */
    public suspend fun Dialogue.onLine(text: String) {}

    /**
     * Whether [onAction] replaces the flow of tag above / below / other / previous (it runs the
     * follow-up itself, e.g. "below" continues in another Wiki section): the conversation ends
     * after the hook instead of re-showing the menu.
     */
    public fun takesOver(tag: String): Boolean = false

    /** Fills Wiki placeholders such as "[1-19]" in a line or box before it is shown. */
    public fun rewrite(text: String): String = text

    /**
     * Whether menu option [label] is offered right now (Wiki transcripts list every option a menu
     * can ever have, e.g. an evidence line that needs the item). Hidden options are skipped.
     */
    public fun visible(label: String): Boolean = true
}

/**
 * Walks a [QuestDialogue] section inside a [Dialogue]:
 * - lines are chat (the player's or the npc's), `{player}` becomes the player's name and
 *   gendered "[lad/lass]" pairs pick by body type (A first, B second);
 * - consecutive options form one menu (hooks can hide some; past 5 it pages with "More...");
 *   a lone option just runs;
 * - consecutive conditions form one branch: the first that [QuestDialogueHooks.condition] accepts;
 * - action `end` stops, `above` / `other` / `previous` show the enclosing menu again (also for
 *   a bare `above`, as long as the menu has a real choice; a bare `above` first runs the earlier
 *   option with the same label if the section has one), `initial` goes back to the section's
 *   first menu; an
 *   "action" whose text reads like a condition ("If ...", "On ...") is treated as one (a Wiki
 *   markup slip);
 * - nodes nested under a line or box (inconsistent Wiki indentation) run right after it;
 * - lines by a speaker in `speakers` (e.g. voices through a grill) use that npc's chathead,
 *   others go to the dialogue's npc.
 */
public class QuestDialogueRunner(
    private val hooks: QuestDialogueHooks,
    private val speakers: Map<String, NpcType> = emptyMap(),
) {
    private companion object {
        val CONDITION_TEXT = Regex("^(If|On|When) ", RegexOption.IGNORE_CASE)
        /** Random-variant sub-headings ("Dialogue 1", "Dialogue 2", ...). */
        val VARIANT_LABEL = Regex("^Dialogue ?[0-9]+$", RegexOption.IGNORE_CASE)
        const val LEVEL_WARNING = "Before starting this quest, be aware that"
        val RECOMMENDED_LEVEL = Regex("recommended level of ([0-9]+)")
        /** Guard for a first menu that loops back without a choice (single option -> initial). */
        const val MAX_INITIAL_ROUNDS = 50
        const val MAX_MENU = 5
        const val MORE_LABEL = "More..."
        val logger = InlineLogger()
    }

    private enum class Flow {
        Continue,
        Repeat,
        /** Back to the conversation's first menu (Wiki `action initial`). */
        Initial,
        End,
    }

    /** The section being run (for resolving a bare `above` to an earlier same-label option). */
    private var root: List<Node> = emptyList()
    private var menuDepth = 0

    public suspend fun run(dialogue: Dialogue, nodes: List<Node>) {
        root = nodes
        var flow = dialogue.runNodes(nodes, menuTitle = null)
        // `initial`: re-run from the section's first menu (its Select title, if any, and options),
        // skipping the opening lines. A section without a menu just ends.
        val first = nodes.indexOfFirst { it is Node.Option }
        val start = if (first > 0 && nodes[first - 1] is Node.Select) first - 1 else first
        var rounds = 0
        while (flow == Flow.Initial && start >= 0 && rounds++ < MAX_INITIAL_ROUNDS) {
            flow = dialogue.runNodes(nodes.subList(start, nodes.size), menuTitle = null)
        }
    }

    private suspend fun Dialogue.runNodes(nodes: List<Node>, menuTitle: String?): Flow {
        var index = 0
        var title = menuTitle
        while (index < nodes.size) {
            when (val node = nodes[index]) {
                is Node.Line -> {
                    with(hooks) { onLine(node.text) }
                    line(node)
                    val flow = runNodes(node.children, title)
                    if (flow != Flow.Continue) return flow
                }
                is Node.Box -> {
                    if (!isUnmetLevelWarning(node.text)) {
                        with(hooks) {
                            if (!onBox(node.text)) mesbox(personalise(hooks.rewrite(node.text)))
                        }
                    }
                    val flow = runNodes(node.children, title)
                    if (flow != Flow.Continue) return flow
                }
                is Node.Select -> title = node.title
                is Node.Action ->
                    when (node.tag.lowercase()) {
                        "end" -> return Flow.End
                        "above",
                        "below",
                        "other",
                        "previous" -> {
                            // These never reached the hooks (Haunted Mine, Troll Romance and
                            // Wanted's "below" hooks were dead).
                            with(hooks) { onAction(node.tag) }
                            return if (hooks.takesOver(node.tag)) Flow.End else Flow.Repeat
                        }
                        "initial" -> return Flow.Initial
                        else ->
                            if (CONDITION_TEXT.containsMatchIn(node.tag)) {
                                if (hooks.condition(node.tag)) {
                                    val flow = runNodes(node.children, title)
                                    if (flow != Flow.Continue) return flow
                                }
                            } else {
                                with(hooks) { onAction(node.tag) }
                            }
                    }
                is Node.Option -> {
                    val group = nodes.drop(index).takeWhile { it is Node.Option }
                    index += group.size
                    val flow = menu(group.map { it as Node.Option }, title)
                    // Repeat comes back from a nested confirm or an exhausted inner menu: the
                    // menu around it re-shows.
                    if (flow != Flow.Continue) return flow
                    title = null
                    continue
                }
                is Node.Cond -> {
                    val group = nodes.drop(index).takeWhile { it is Node.Cond }
                    index += group.size
                    val branch = group.firstOrNull { hooks.condition((it as Node.Cond).text) }
                    if (branch != null) {
                        val flow = runNodes(branch.children, title)
                        if (flow != Flow.Continue) return flow
                    }
                    continue
                }
            }
            index++
        }
        return Flow.Continue
    }

    private suspend fun Dialogue.menu(all: List<Node.Option>, title: String?): Flow {
        // Wiki "Dialogue 1..N" sub-headings are random variants of one chat (General Bentnoze's
        // arguments), not choices: play one at random, no menu.
        if (all.size > 1 && all.all { VARIANT_LABEL.matches(it.label) }) {
            val picked = all[DialogueVariants.fixed?.coerceIn(all.indices) ?: access.random.ambient().of(all.size)]
            with(hooks) { onOption(picked.label) }
            return when (val flow = runNodes(picked.children, menuTitle = null)) {
                Flow.End, Flow.Initial -> flow
                else -> Flow.Continue
            }
        }
        menuDepth++
        try {
            return menuLoop(all, title, nested = menuDepth > 1)
        } finally {
            menuDepth--
        }
    }

    private suspend fun Dialogue.menuLoop(
        all: List<Node.Option>,
        title: String?,
        nested: Boolean,
    ): Flow {
        val answered = HashSet<Node.Option>()
        while (true) {
            // Re-checked on every re-show: a hook's answer can change after a pick.
            val options = all.filter { hooks.visible(it.label) }.ifEmpty { all }
            val picked = if (options.size == 1) options[0] else page(options, title)
            with(hooks) { onOption(picked.label) }
            // A bare `above` usually means "same as the earlier option with this label" (world:
            // Rune Mysteries "Yes, certainly."): run that option's answer if the section has one.
            val target = if (picked.isBareAbove()) sameLabelEarlier(picked) else null
            if (picked.isBareAbove() && target == null && options.all { it.isBareAbove() }) {
                // Nothing to resolve and no real option to pick instead: re-showing the menu
                // would trap the player (playthrough runner: Sir Tiffy, Betty, Talia).
                return Flow.Continue
            }
            val children = target?.children ?: picked.children
            when (runNodes(children, menuTitle = null)) {
                Flow.End -> return Flow.End
                Flow.Initial -> return Flow.Initial
                // Re-show the menu (also for an option whose only child is `above`: skilling's
                // review found those ended the chat). With a single option there's no choice to
                // wait on, so that would spin: carry on instead.
                Flow.Repeat -> {
                    if (options.size <= 1) return Flow.Continue
                    // A nested Yes/No confirm (Jack's body "Take the letter?" Yes -> other /
                    // No -> end): re-showing it offers nothing new, so back to the menu around it.
                    if (nested && isYesNoConfirm(options, picked)) return Flow.Repeat
                    // A nested Yes/No whose both answers say `other` (Yarlo's "Would you like a
                    // hammer?" Yes/No -> other): back to the menu around it, not the same prompt.
                    if (nested && isYesNoLoop(options)) return Flow.Repeat
                    answered += picked
                    // Every (visible) option looped back (`other`): no way out, so hand the
                    // repeat to the enclosing menu (Dragon Slayer's map-piece submenu).
                    if (options.all { it in answered }) return Flow.Repeat
                    continue
                }
                Flow.Continue -> return Flow.Continue
            }
        }
    }

    /**
     * A nested Yes/No prompt whose "Yes" loops back (`other`) and whose "No" just ends. Kept that
     * narrow on purpose: 160+ other nested menus have the [question -> other, leave -> end] shape
     * and there re-showing the inner menu is the literal reading (quest-wide scan, 2026-11-29).
     */
    private fun isYesNoConfirm(options: List<Node.Option>, picked: Node.Option): Boolean {
        if (options.size != 2) return false
        val other = options.first { it !== picked }
        return picked.label.startsWith("Yes", ignoreCase = true) &&
            other.label.startsWith("No", ignoreCase = true) &&
            other.endsOnly()
    }

    /** Exactly a Yes.../No... pair whose both answers end in `other` (nothing new to offer). */
    private fun isYesNoLoop(options: List<Node.Option>): Boolean {
        if (options.size != 2) return false
        val yes = options.firstOrNull { it.label.startsWith("Yes", ignoreCase = true) } ?: return false
        val no = options.first { it !== yes }
        return no.label.startsWith("No", ignoreCase = true) && yes.loopsOther() && no.loopsOther()
    }

    private fun Node.Option.loopsOther(): Boolean =
        children.lastOrNull().let { it is Node.Action && it.tag.equals("other", ignoreCase = true) }

    private fun Node.Option.endsOnly(): Boolean =
        children.isNotEmpty() &&
            children.last().let { it is Node.Action && it.tag.equals("end", ignoreCase = true) } &&
            children.none { it is Node.Option || it is Node.Select }

    /** More than 5 options: 4 per page plus "More..."; the last page holds the rest. */
    private suspend fun Dialogue.page(options: List<Node.Option>, title: String?): Node.Option {
        if (options.size <= MAX_MENU) return choose(options, title)
        var start = 0
        while (true) {
            val rest = options.size - start
            if (rest <= MAX_MENU && start > 0) {
                return choose(options.subList(start, options.size), title)
            }
            val chunk = options.subList(start, start + minOf(MAX_MENU - 1, rest))
            val more = Node.Option(MORE_LABEL)
            val picked = choose(chunk + more, title)
            if (picked !== more) return picked
            start += chunk.size
        }
    }

    /**
     * An option whose only answer is `above` or `below`: "same as the option with this label
     * elsewhere in the section" (Knight's Sword: Thurgo's "Would you like a redberry pie?" ->
     * below; it used to end the chat silently).
     */
    private fun Node.Option.isBareAbove(): Boolean =
        children.size == 1 &&
            (children[0] as? Node.Action)?.tag?.lowercase().let { it == "above" || it == "below" }

    /**
     * Depth-first, the first other option labelled like [option] that has a real answer: in the
     * running section first, then in every section of the same dialogue file (Wiki "above" often
     * points at the first conversation, e.g. "Talking to Sir Tiffy ... again").
     */
    private fun sameLabelEarlier(option: Node.Option): Node.Option? {
        fun find(nodes: List<Node>): Node.Option? {
            for (node in nodes) {
                val same = node is Node.Option && node !== option && node.label == option.label
                if (same && !(node as Node.Option).isBareAbove()) return node
                find(node.children)?.let { return it }
            }
            return null
        }
        find(root)?.let { return it }
        val all = option.owner?.allSections() ?: return null
        for (nodes in all) find(nodes)?.let { return it }
        return null
    }

    private suspend fun Dialogue.choose(options: List<Node.Option>, title: String?): Node.Option {
        // Shown rewritten (e.g. "[NPC] says..." -> the witness's name); hooks still match the
        // picked option by its raw Wiki label.
        val labels = options.map { option -> personalise(hooks.rewrite(option.label)).ifBlank { option.label } }
        val header = title ?: "Select an option"
        val index =
            when (labels.size) {
                2 -> choice2(labels[0], 0, labels[1], 1, title = header)
                3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2, title = header)
                4 ->
                    choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, title = header)
                else ->
                    choice5(
                        labels[0],
                        0,
                        labels[1],
                        1,
                        labels[2],
                        2,
                        labels[3],
                        3,
                        labels[4],
                        4,
                        title = header,
                    )
            }
        return options[index]
    }

    /**
     * `{player}` -> name; "[lad/lass]" -> first word for body type A, second for B (with a third
     * "/" option, the first two are used whatever they say); "[Good stuff, old boy|Good lass]" (Wiki pipe pair, any text) -> the
     * same split on "|".
     */
    /**
     * The Wiki's quest-start "Before starting this quest, be aware that your combat level is lower
     * than the recommended level of N" box carries no condition in most transcripts, so everyone
     * saw it (Fight Arena and ~8 others). Shown only when the combat level really is below N; the
     * skill-only variant can't be judged here, so it is skipped.
     */
    private fun Dialogue.isUnmetLevelWarning(text: String): Boolean {
        if (!text.startsWith(LEVEL_WARNING)) return false
        val recommended = RECOMMENDED_LEVEL.find(text)?.groupValues?.get(1)?.toIntOrNull()
        return recommended == null || player.combatLevel >= recommended
    }

    private fun Dialogue.personalise(text: String): String {
        val first = player.appearance.bodyType == constants.bodytype_a
        return text
            .replace("{player}", player.displayName)
            .replace(PIPE_PAIR) { if (first) it.groupValues[1] else it.groupValues[2] }
            .replace(GENDERED) {
                val (a, b, c) = it.destructured
                when {
                    // A three-way "[Thank you sir/Thank you m'lady/Thank you]" is always the
                    // Wiki's male/female/neutral form (Ernest the Chicken).
                    c.isEmpty() && (a.lowercase() to b.lowercase()) !in GENDER_PAIRS -> it.value
                    first -> a
                    else -> b
                }
            }
    }

    private suspend fun Dialogue.line(node: Node.Line) {
        val text = personalise(hooks.rewrite(node.text))
        val other = speakers[node.speaker]
        when {
            node.speaker.equals("Player", ignoreCase = true) -> chatPlayer(neutral, text)
            other != null ->
                chatNpcSpecific(speakerName(node.speaker), other, neutral, text)
            this.npc != null -> chatNpc(neutral, text)
            // No npc to speak (a loc/item section with npc lines and no `speakers` entry): show
            // the line in a message box instead of throwing (which logs the player out).
            else -> {
                logger.warn { "Quest dialogue: no npc for speaker '${node.speaker}'; shown as a mesbox." }
                mesbox("${speakerName(node.speaker)}: $text")
            }
        }
    }
}

/** Wiki "[A/B]" pairs that are body-type words; others ("[red/green]") are left for hooks. */
private val GENDER_PAIRS =
    setOf(
        "lad" to "lass",
        "sir" to "madam",
        "sir" to "lady",
        "man" to "woman",
        "man" to "lady",
        "a man" to "a lady",
        "strongman" to "strongwoman",
        "sir" to "miss",
        "boy" to "girl",
        "he" to "she",
        "him" to "her",
        "his" to "her",
        "brother" to "sister",
        "son" to "daughter",
        "gentleman" to "lady",
        "mister" to "miss",
        "king" to "queen",
        "lord" to "lady",
    )

/** "Mourner (2)" -> "Mourner"; "[Northern Local Gnomes]" -> "Northern Local Gnomes". */
private fun speakerName(speaker: String): String =
    speaker.replace(SPEAKER_NUMBER, "").removePrefix("[").removeSuffix("]")

/* "Mourner (2)": a second speaker of the same kind, shown without the number. */
private val SPEAKER_NUMBER = Regex(""" \(\d+\)$""")

/* "[lad/lass]", also "[lad/lass/kid]" (the third, neutral option is dropped). */
/** "[A|B]": a Wiki body-type pair written with a pipe (Slug Menace's Sir Tiffy). */
private val PIPE_PAIR = Regex("""\[([^\]|/]+)\|([^\]|/]+)]""")

private val GENDERED = Regex("""\[([A-Za-z' ]+)/([A-Za-z' ]+)(?:/([A-Za-z' ]+))?]""")

/**
 * Random "Dialogue 1..N" variants: [fixed] (0-based) plays that variant instead of a random one, so
 * playthrough tests can drive a quest start that opens with a random chat (Goblin Diplomacy). Tests
 * set it back to null.
 */
public object DialogueVariants {
    @Volatile public var fixed: Int? = null
}
