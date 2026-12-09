package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * SpecPlayer design 6 (M4): plays EVERY spec in content/quests/specs (setup = its [requirements],
 * pins; drivers from HookDrivers) and prints one SPECPLAYER summary line + TSV per quest.
 *
 * Baseline `specplayer-baseline.txt` (`key<TAB>kind<TAB>edge`, shrink-only): known gaps may stay;
 * a new gap fails, and a baseline row that no longer occurs must be removed. FINAL for a spec'd
 * quest = zero rows for it here. Report: build/specplayer/ALL.txt (also SPECPLAYER-ALL lines).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class SpecPlayAllTest {
    @Test
    fun GameTestState.`every spec plays and its gaps are known`() {
        val root = StandIns.repoRoot()
        val keys = File(root, SPECS).listFiles { f -> f.extension == "toml" }.orEmpty().map { it.nameWithoutExtension }.sorted()
        check(keys.isNotEmpty()) { "no specs under $SPECS" }
        val seen = LinkedHashSet<String>()
        val summary = ArrayList<String>()
        for (key in keys) {
            val spec = QuestSpecs.load(key)
            val def = BuiltQuests.all.firstOrNull { it.name == (spec.defName ?: spec.name) || it.name.equals(spec.name, ignoreCase = true) }
            if (def == null) {
                seen += "$key\tunregistered\t-"
                summary += "SPECPLAYER $key verdict=GAPS (QuestDef '${spec.defName ?: spec.name}' not in BuiltQuests.all)"
                continue
            }
            val report = playSpec(spec, def, *packageScripts(def.definedIn).toTypedArray())
            summary += report.summary
            for (row in report.rows.filter { it.isGap }) seen += "$key\t${row.kind}\t${row.edge}"
        }
        val baseline =
            File(root, BASELINE).takeIf { it.isFile }?.readLines().orEmpty()
                .map { it.substringBefore('#').trimEnd() }.filter { it.isNotBlank() }.toSet()
        val newGaps = seen - baseline
        val fixed = baseline - seen
        val text = (summary + seen.map { "GAP\t$it" }).joinToString("\n")
        runCatching { File("build/specplayer").mkdirs(); File("build/specplayer/ALL.txt").writeText(text) }
        text.lines().forEach { println("SPECPLAYER-ALL $it") }
        check(newGaps.isEmpty() && fixed.isEmpty()) {
            "SpecPlayer: new gaps (fix, or add to $BASELINE with an owner) $newGaps; fixed (remove from $BASELINE) $fixed"
        }
    }

    private companion object {
        const val SPECS = "content/quests/specs"
        const val BASELINE = "content/quests/src/integration/resources/specplayer-baseline.txt"
    }
}
