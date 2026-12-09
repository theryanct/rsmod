package org.rsmod.content.quests.framework.spec

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.toml.TomlFactory

/**
 * A quest spec (content/quests/specs/<key>.toml, format in QUEST_SCHEMA.md). The quest's own
 * script (its Kotlin anchor) declares the QuestDef from it and calls [QuestSpecRunner.bind].
 */
public data class QuestSpec(
    val key: String,
    val name: String,
    val wikiPage: String,
    val varp: String?,
    val varbit: String?,
    val complete: Int,
    val questPoints: Int,
    val scrollObj: String,
    val dialogue: String,
    val qh: String?,
    val items: Map<String, List<String>>,
    val journal: List<JournalRule>,
    val talks: List<Talk>,
    val rewards: Rewards,
) {
    public data class JournalRule(val whenAll: List<String>, val step: Int)

    public data class Talk(
        val npcs: List<String>,
        /** Objs (or one `[items]` set) whose use on the npc runs the same talk. */
        val useItems: List<String>,
        val rules: List<TalkRule>,
        /** Transcript `cond` text -> predicate. */
        val conditions: Map<String, String>,
        /** Transcript option label -> actions. */
        val options: Map<String, List<String>>,
    )

    public data class TalkRule(
        val whenAll: List<String>,
        val section: String?,
        val then: List<String>,
        val after: List<After>,
        val authored: Authored?,
    )

    public data class After(val ifAll: List<String>, val actions: List<String>)

    public data class Authored(val mood: String, val text: String)

    public data class Rewards(val lines: List<String>, val xp: List<Xp>, val items: List<Item>)

    public data class Xp(val stat: String, val amount: Double)

    public data class Item(val obj: String, val count: Int)
}

public class QuestSpecException(message: String) : RuntimeException(message)

public object QuestSpecs {
    public const val SCHEMA_VERSION: Int = 1
    private const val DIR = "/org/rsmod/content/quests/specs"

    private val mapper = ObjectMapper(TomlFactory())
    private val cache = HashMap<String, QuestSpec>()

    /**
     * Predicates and actions the runner implements (QUEST_SCHEMA.md "Expressions"). Anything else
     * fails the load, so a spec never carries vocabulary that is silently ignored.
     */
    public val BUILT_PREDICATES: Set<String> =
        setOf("state", "started", "complete", "not_started", "carries", "carries_all", "carries_any", "carries_none")
    public val BUILT_ACTIONS: Set<String> = setOf("set_state", "take", "take_all", "give", "section", "complete", "mes")
    public val BUILT_MOODS: Set<String> = setOf("neutral", "happy", "sad", "angry", "confused", "shocked", "laugh")

    /** Top-level tables the loader reads; any other (spawns, passages…) is not built yet. */
    private val BUILT_TABLES =
        setOf("schema_version", "quest", "requirements", "items", "journal", "talk", "rewards", "test")

    @Synchronized
    public fun load(key: String): QuestSpec = cache.getOrPut(key) { parse(key, read("$key.toml")) }

    /** Parses [text] as spec [key] (tests). */
    public fun parseText(key: String, text: String): QuestSpec {
        @Suppress("UNCHECKED_CAST")
        return parse(key, mapper.readValue(text, Map::class.java) as Map<String, Any?>)
    }

    private fun read(file: String): Map<String, Any?> {
        val stream =
            QuestSpecs::class.java.getResourceAsStream("$DIR/$file")
                ?: throw QuestSpecException("quest spec file missing from resources: $file")
        @Suppress("UNCHECKED_CAST")
        return stream.use { mapper.readValue(it, Map::class.java) as Map<String, Any?> }
    }

    private fun parse(key: String, data: Map<String, Any?>): QuestSpec {
        val errors = ArrayList<String>()
        val version = (data["schema_version"] as? Number)?.toInt()
        if (version != SCHEMA_VERSION) errors += "schema_version is $version, this loader reads $SCHEMA_VERSION"
        for (table in data.keys) if (table !in BUILT_TABLES) errors += "[$table] is not built yet"
        val quest = data.table("quest")
        val requirements = data.table("requirements")
        if (requirements.list("quests").isNotEmpty() || requirements.list("skills").isNotEmpty()) {
            errors += "[requirements] quests/skills are not built yet"
        }
        @Suppress("UNCHECKED_CAST")
        val items = data.table("items").mapValues { (_, v) -> (v as? List<Any?>).orEmpty().map { it.toString() } }
        val journal = data.tables("journal").map { QuestSpec.JournalRule(it.strings("when"), it.int("step")) }
        val talks = data.tables("talk").map { talk(it) }
        val rewards = data.table("rewards")
        val spec =
            QuestSpec(
                key = quest.str("key"),
                name = quest.str("name"),
                wikiPage = quest.str("wiki_page"),
                varp = quest["varp"] as? String,
                varbit = quest["varbit"] as? String,
                complete = quest.int("complete"),
                questPoints = quest.int("quest_points"),
                scrollObj = quest.str("scroll_obj"),
                dialogue = quest.str("dialogue"),
                qh = quest["qh"] as? String,
                items = items,
                journal = journal,
                talks = talks,
                rewards =
                    QuestSpec.Rewards(
                        lines = rewards.strings("lines"),
                        xp = rewards.tables("xp").map { QuestSpec.Xp(it.str("stat"), it.num("amount")) },
                        items = rewards.tables("items").map { QuestSpec.Item(it.str("obj"), (it["count"] as? Number)?.toInt() ?: 1) },
                    ),
            )
        if (spec.key != key) errors += "[quest] key '${spec.key}' does not match the file name"
        if ((spec.varp == null) == (spec.varbit == null)) errors += "[quest] needs exactly one of varp / varbit"
        errors += validateExpressions(spec)
        if (errors.isNotEmpty()) throw QuestSpecException("quest spec $key:\n  " + errors.joinToString("\n  "))
        return spec
    }

    private fun talk(t: Map<String, Any?>): QuestSpec.Talk {
        val use = t["use_items"]
        val useItems =
            when (use) {
                null -> emptyList()
                is String -> listOf(use)
                is List<*> -> use.map { it.toString() }
                else -> throw QuestSpecException("[[talk]] use_items must be a string or a list")
            }
        @Suppress("UNCHECKED_CAST")
        val options =
            (t["options"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.asStrings() }
        @Suppress("UNCHECKED_CAST")
        val conditions = (t["conditions"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.toString() }
        val rules =
            t.tables("rules").map { r ->
                @Suppress("UNCHECKED_CAST")
                val authored = (r["authored"] as? Map<String, Any?>)?.let { QuestSpec.Authored(it.str("mood"), it.str("text")) }
                QuestSpec.TalkRule(
                    whenAll = r.strings("when"),
                    section = r["section"] as? String,
                    then = r.strings("then"),
                    after = r.tables("after").map { QuestSpec.After(it["if"].asStrings(), it["do"].asStrings()) },
                    authored = authored,
                )
            }
        return QuestSpec.Talk(t.strings("npcs"), useItems, rules, conditions, options)
    }

    /** Every predicate/action in [spec] is one the runner builds, with its set or section named. */
    public fun validateExpressions(spec: QuestSpec): List<String> {
        val errors = ArrayList<String>()
        fun predicate(p: String, where: String) {
            val bare = p.removePrefix("!")
            val name = bare.substringBefore(':').substringBefore('=').substringBefore('<').substringBefore('>').trim()
            if (name !in BUILT_PREDICATES) errors += "$where: predicate '$p' is not built yet"
            if (name in setOf("carries_all", "carries_any", "carries_none") && bare.substringAfter(':') !in spec.items) {
                errors += "$where: '$p' names no [items] set"
            }
        }
        fun action(a: String, where: String) {
            val name = a.substringBefore(':')
            if (name !in BUILT_ACTIONS) errors += "$where: action '$a' is not built yet"
            if (name == "take_all" && a.substringAfter(':') !in spec.items) errors += "$where: '$a' names no [items] set"
        }
        for ((i, rule) in spec.journal.withIndex()) rule.whenAll.forEach { predicate(it, "journal[$i]") }
        for ((t, talk) in spec.talks.withIndex()) {
            if (talk.npcs.isEmpty()) errors += "talk[$t]: no npcs"
            for ((r, rule) in talk.rules.withIndex()) {
                val where = "talk[$t].rules[$r]"
                rule.whenAll.forEach { predicate(it, where) }
                rule.then.forEach { action(it, where) }
                for (after in rule.after) {
                    after.ifAll.forEach { predicate(it, "$where.after") }
                    after.actions.forEach { action(it, "$where.after") }
                }
                if ((rule.section == null) == (rule.authored == null)) errors += "$where: needs exactly one of section / authored"
                rule.authored?.let { if (it.mood !in BUILT_MOODS) errors += "$where: mood '${it.mood}' is not built yet" }
            }
            talk.conditions.forEach { (text, p) -> predicate(p, "talk[$t].conditions '$text'") }
            talk.options.forEach { (label, actions) -> actions.forEach { action(it, "talk[$t].options '$label'") } }
        }
        return errors
    }

    private fun Map<String, Any?>.str(k: String): String =
        this[k] as? String ?: throw QuestSpecException("missing string '$k'")

    private fun Map<String, Any?>.int(k: String): Int =
        (this[k] as? Number)?.toInt() ?: throw QuestSpecException("missing int '$k'")

    private fun Map<String, Any?>.num(k: String): Double =
        (this[k] as? Number)?.toDouble() ?: throw QuestSpecException("missing number '$k'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(k: String): List<Any?> = this[k] as? List<Any?> ?: emptyList()

    private fun Map<String, Any?>.strings(k: String): List<String> = this[k].asStrings()

    private fun Any?.asStrings(): List<String> =
        when (this) {
            null -> emptyList()
            is String -> listOf(this)
            is List<*> -> map { it.toString() }
            else -> throw QuestSpecException("expected a string or a list, got $this")
        }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.table(k: String): Map<String, Any?> = this[k] as? Map<String, Any?> ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.tables(k: String): List<Map<String, Any?>> =
        (this[k] as? List<Any?>).orEmpty().map { it as Map<String, Any?> }
}
