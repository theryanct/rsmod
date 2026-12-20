package org.rsmod.content.quests.framework

import java.nio.file.Files
import java.nio.file.Path
import org.rsmod.game.hook.StartupHooks
import org.rsmod.game.type.CacheType

/**
 * Recording-only registry of what each quest binds, for ui's boot-time QUEST CHECK
 * (`QuestAudit.manifest()` after startup) and a TSV dump. No behaviour depends on it.
 *
 * Recorded automatically by the framework helpers:
 * - [QuestTalk] `register` / `default` / `forwardBase` (npc, how, and the quest for `register`);
 * - `onNpcOpLabel` / `onLocOpLabel` / `onHeldOpLabel` (type, bound op slot + label).
 * Direct `onOpNpcN` / `onOpLocN` / `onOpLocU` calls in quest code aren't seen here (extract those
 * statically). Each bind keeps the class that made it; a quest's manifest is the binds made from
 * its package (where its [QuestDef] was created, [QuestDef.definedIn]) plus its QuestTalk
 * registrations wherever they live.
 */
public object QuestAudit {
    public enum class Kind {
        Npc,
        Loc,
        Obj,
    }

    /**
     * One binding. [use] is e.g. "op1 Talk-to", "QuestTalk.register", "QuestTalk.default",
     * "QuestTalk.forwardBase <- base_name".
     */
    public data class Bind(
        val kind: Kind,
        val id: Int,
        val name: String?,
        val use: String,
        val site: String,
        val quest: String?,
    )

    public data class QuestManifest(
        val quest: QuestDef,
        val definedIn: String,
        val varKind: String,
        val varName: String?,
        val complete: Int,
        val binds: List<Bind>,
    )

    /**
     * Each bind once, in the order they came. Test worlds start the same scripts again and again in one
     * process: a plain list grew with every world until the memory ran out (rsmod-backlog#1348).
     */
    private val binds = LinkedHashSet<Bind>()

    private val walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)

    /**
     * The first calling class outside this framework package (the quest script). A script that
     * lives in the framework package itself (ArceuusLibraryShelves) has no such frame, only the
     * server's startup: then its own class, the first framework frame that isn't a helper file.
     */
    internal fun callerClass(): String =
        walker.walk { frames ->
            val names = frames.map { it.declaringClass.name }.toList()
            names.firstOrNull {
                !it.startsWith(FRAMEWORK) && !it.startsWith("kotlin.") && !it.startsWith(PLUGIN_SCRIPTS)
            }?.takeIf { it.startsWith(CONTENT) }
                ?: names.firstOrNull { it.startsWith(FRAMEWORK) && !isHelperFrame(it) }
                ?: "?"
        }

    /** The framework's helper frames: QuestHelpers' top-level binders (`*Kt`), QuestAudit, QuestTalk. */
    private fun isHelperFrame(name: String): Boolean {
        val cls = name.substringBefore('$')
        return cls.endsWith("Kt") || cls.endsWith(".QuestAudit") || cls.endsWith(".QuestTalk")
    }

    internal fun record(kind: Kind, type: CacheType, use: String, quest: QuestDef? = null) {
        val bind = Bind(kind, type.id, type.internalName, use, callerClass(), quest?.name)
        synchronized(binds) { binds += bind }
    }

    /**
     * A label bind that found no op with that label (the helper returned `false`; nothing is
     * bound, so the content silently does nothing unless the caller handles it). [ops] is the
     * type's op list as the cache has it.
     */
    public data class Miss(
        val kind: Kind,
        val id: Int,
        val name: String?,
        val label: String,
        val ops: String,
        val site: String,
    )

    private val misses = StartupHooks<Miss>()

    internal fun recordMiss(kind: Kind, type: CacheType, label: String, ops: Array<String?>) {
        misses += Miss(kind, type.id, type.internalName, label, ops.joinToString("|") { it ?: "-" }, callerClass())
    }

    /** Every label bind that missed so far (QUEST CHECK's 8-oplabel). */
    public fun misses(): List<Miss> = misses.toList()

    public fun binds(): List<Bind> = synchronized(binds) { binds.toList() }

    public fun manifest(): List<QuestManifest> {
        val all = binds()
        return BuiltQuests.all.map { quest ->
            val pkg = quest.definedIn
            val mine = all.filter { it.quest == quest.name || (it.quest == null && it.site.substringBeforeLast('.') == pkg) }
            QuestManifest(
                quest = quest,
                definedIn = pkg,
                varKind = if (quest.varp != null) "varp" else "varbit",
                varName = runCatching { (quest.varp?.invoke() ?: quest.varbit?.invoke())?.internalName }.getOrNull(),
                complete = quest.complete,
                binds = mine,
            )
        }
    }

    /** Writes `.data/logs/quest-manifest.tsv` (one row per quest bind; quests with none get one row). */
    public fun dump(out: Path = Path.of(".data", "logs", "quest-manifest.tsv")): Path {
        Files.createDirectories(out.parent)
        Files.newBufferedWriter(out).use { w ->
            w.write("quest\tdefined_in\tvar_kind\tvar\tcomplete\tkind\tid\tname\tuse\tsite\n")
            for (m in manifest()) {
                val head = "${m.quest.name}\t${m.definedIn}\t${m.varKind}\t${m.varName}\t${m.complete}"
                if (m.binds.isEmpty()) w.write("$head\t\t\t\t\t\n")
                for (b in m.binds) w.write("$head\t${b.kind}\t${b.id}\t${b.name}\t${b.use}\t${b.site}\n")
            }
        }
        return out
    }

    private const val FRAMEWORK = "org.rsmod.content.quests.framework."

    /** PluginScript.kt inline helpers (their own frames hide the script that called them). */

    private const val PLUGIN_SCRIPTS = "org.rsmod.plugin.scripts."
    private const val CONTENT = "org.rsmod.content."
}
