package org.rsmod.content.quests.playthrough

import java.io.File

/**
 * SpecPlayer M4 stand_in rules (checker OK 12-09): a var the run sets (a HookDriver's setVar, a
 * pin) that ANY main-source code writes stands in for real play unless it is a declared pin; the
 * quest's own state varp/varbit always does. Write forms: `vars[varbits.x] = ..`, `vars[x] = ..`,
 * `player.vars[...] =` (also +=, -=), setVarbit / setVarp, VarPlayerIntMapSetter.set; `x` resolved
 * through `find("<var>")` fields. Non-quest vars (option_*, setting_*) are setup, never stand_in.
 */
internal object StandIns {
    private val ALLOW = listOf("option_", "setting_")

    fun allowlisted(v: String): Boolean = ALLOW.any { v.startsWith(it) }

    /** Var name -> the main files that write it (built once from the repo's main sources). */
    val writers: Map<String, Set<String>> by lazy { scan(repoRoot()) }

    fun writtenByMain(v: String): Boolean = writers[v].orEmpty().isNotEmpty()

    fun repoRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")

    private val FIND = Regex("""val\s+(\w+)\s*(?::\s*[\w<>?]+)?\s*=\s*find\("([a-z0-9_]+)"""")

    internal fun scan(root: File): Map<String, Set<String>> {
        val files =
            listOf("content", "api").map { File(root, it) }.filter { it.isDirectory }.flatMap { dir ->
                dir.walkTopDown().filter { it.isFile && it.extension == "kt" && "${File.separator}src${File.separator}main${File.separator}" in it.path }.toList()
            }
        val texts = files.associateWith { it.readText() }
        // field -> var names (the same field name may be declared in several objects).
        val fields = HashMap<String, MutableSet<String>>()
        for (t in texts.values) for (m in FIND.findAll(t)) fields.getOrPut(m.groupValues[1]) { HashSet() } += m.groupValues[2]
        val out = HashMap<String, MutableSet<String>>()
        for ((file, t) in texts) {
            for ((field, vars) in fields) {
                if (field !in t) continue
                val f = Regex.escape(field)
                val writes =
                    Regex("""\[\s*(?:\w+\.)*$f\s*]\s*(?:=|\+=|-=)(?!=)""").containsMatchIn(t) ||
                        Regex("""set(?:Varbit|Varp)\(\s*(?:\w+\.)*$f\b""").containsMatchIn(t) ||
                        Regex("""VarPlayerIntMapSetter\.set\([^)]*\b$f\b""").containsMatchIn(t)
                if (writes) for (v in vars) out.getOrPut(v) { HashSet() } += file.relativeTo(root).path
            }
        }
        return out
    }
}
