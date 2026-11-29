package org.rsmod.content.quests.playthrough

import java.io.File
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.plugin.scripts.PluginScript

/**
 * Quest definition of done #4 for every built quest: at each quest state, every option branch of
 * every npc the quest binds via QuestTalk is walked (PlaythroughStep.WalkTalk); a crash, loop or
 * dead end fails. `-Dwalk.quests=` or env WALK_QUESTS="Dragon Slayer,Doric" limits the run (name substrings).
 * Report: build/dialogue-walk.txt (also printed as DIALOGUE-WALK lines).
 */
// Isolated: QuestTalk/ShopGates are JVM-global registries; a playthrough test booting the same
// quest concurrently collided ("ShopGates: two gates for npc").
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class DialogueTreeWalkTest {
    @Test
    fun GameTestState.`every quest npc dialogue branch is walkable`() {
        val filter =
            (System.getProperty("walk.quests") ?: System.getenv("WALK_QUESTS"))?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val quests = BuiltQuests.all.filter { q -> filter == null || filter.any { q.name.contains(it, true) } }
        val report = ArrayList<String>()
        var failed = 0
        for (quest in quests) {
            val scripts = scriptsOf(quest)
            if (scripts.isEmpty()) {
                report += "${quest.name}\tSKIP\tno PluginScript at ${quest.definedIn}"
                continue
            }
            val started = System.nanoTime()
            val result =
                runCatching {
                    runPlaythrough(
                        Playthrough(quest, scripts, listOf(PlaythroughStep.WalkTalk(null, null, MAX_PATHS)))
                    )
                }
            val ms = (System.nanoTime() - started) / 1_000_000
            val error = result.exceptionOrNull()
            if (error == null) {
                report += "${quest.name}\tOK\t${ms}ms"
            } else {
                // "no quest npcs" is a quest without QuestTalk binds: reported, not failed.
                val msg = error.message ?: error.toString()
                if ("no quest npcs bound" in msg) {
                    report += "${quest.name}\tSKIP\tno QuestTalk npcs"
                } else {
                    failed++
                    report += "${quest.name}\tFAIL\t${ms}ms\t" + msg.replace("\n", "\n\t\t")
                }
            }
        }
        val text = report.joinToString("\n")
        println("DIALOGUE-WALK ${quests.size} quests, $failed failed\n$text")
        runCatching { File("build").mkdirs(); File("build/dialogue-walk.txt").writeText(text) }
        // Baseline: quests known to fail may keep failing; a new failure fails, and a baseline
        // quest that now passes must be removed from the file (it only shrinks). A filtered run
        // (WALK_QUESTS) only checks the quests it ran.
        val baseline =
            File(repoRoot(), BASELINE).takeIf { it.isFile }?.readLines()
                ?.map { it.substringBefore('#').trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        val failing =
            report.filter { it.split('\t').getOrNull(1) == "FAIL" }.map { it.substringBefore('\t') }.toSet()
        val ran = quests.map { it.name }.toSet()
        val newFailures = failing - baseline
        val fixed = (baseline intersect ran) - failing
        println("DIALOGUE-WALK baseline: ${baseline.size} known, new=$newFailures, fixed=$fixed")
        check(newFailures.isEmpty() && fixed.isEmpty()) {
            "Dialogue walk: new failures $newFailures; fixed (remove from $BASELINE) $fixed\n$text"
        }
    }

    /** Every concrete PluginScript in the quest's package ([QuestDef.definedIn]). */
    @Suppress("UNCHECKED_CAST")
    private fun scriptsOf(quest: QuestDef): List<KClass<out PluginScript>> {
        val pkg = quest.definedIn
        val path = pkg.replace('.', '/')
        val loader = Thread.currentThread().contextClassLoader ?: javaClass.classLoader
        val names = LinkedHashSet<String>()
        for (url in loader.getResources(path).toList()) {
            when (url.protocol) {
                "file" ->
                    File(url.toURI()).listFiles()?.forEach { f ->
                        if (f.isFile && f.name.endsWith(".class")) names += f.name.removeSuffix(".class")
                    }
                "jar" -> {
                    val jar = (url.openConnection() as java.net.JarURLConnection).jarFile
                    for (entry in jar.entries()) {
                        val n = entry.name
                        if (n.startsWith("$path/") && n.endsWith(".class") && '/' !in n.removePrefix("$path/")) {
                            names += n.removePrefix("$path/").removeSuffix(".class")
                        }
                    }
                }
            }
        }
        return names
            .filter { '$' !in it }
            .mapNotNull { runCatching { Class.forName("$pkg.$it", false, loader) }.getOrNull() }
            .filter { PluginScript::class.java.isAssignableFrom(it) && !java.lang.reflect.Modifier.isAbstract(it.modifiers) }
            .map { (it as Class<out PluginScript>).kotlin }
    }

    private companion object {
        const val BASELINE = "content/quests/src/integration/resources/dialogue-walk-baseline.txt"

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")

        /** Paths per npc per state (each (menu, option) pair is explored once per state). */
        const val MAX_PATHS = 25
    }
}
