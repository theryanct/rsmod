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
 * Baseline `specplayer-baseline.txt` (manager 12-09: progress never reds the suite):
 * - `key<TAB>walked<TAB>N`: the quest's walked-edge floor. Fewer edges walked = regression (fail).
 * - `key<TAB>kind<TAB>edge`: its known gaps. At the floor, a gap not listed fails (a new gap at
 *   the same progress); past the floor, new gaps are expected downstream (pass; the log says
 *   to raise the floor and refresh the rows). FINAL = walked == edges and no rows.
 * REPORT-ONLY: the floor check prints FLOOR OK / FLOOR REGRESSION lines and fails only with
 * SPECPLAYER_STRICT=1 (not a FINAL requirement until Ryan decides). Report: build/specplayer/ALL.txt
 * (also SPECPLAYER-ALL lines, read by tools/ci/specplayer_report.py in nightly).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class SpecPlayAllTest {
    @Test
    fun GameTestState.`every spec plays and its gaps are known`() {
        val root = StandIns.repoRoot()
        val keys = File(root, SPECS).listFiles { f -> f.extension == "toml" }.orEmpty().map { it.nameWithoutExtension }.sorted()
        check(keys.isNotEmpty()) { "no specs under $SPECS" }
        val baseline =
            File(root, BASELINE).takeIf { it.isFile }?.readLines().orEmpty()
                .map { it.substringBefore('#').trimEnd() }.filter { it.isNotBlank() }.map { it.split('\t') }
        val floors = baseline.filter { it.size == 3 && it[1] == "walked" }.associate { it[0] to it[2].trim().toInt() }
        val known = baseline.filter { it.size == 3 && it[1] != "walked" }.map { it.joinToString("\t") }.toSet()
        val problems = ArrayList<String>()
        val hints = ArrayList<String>()
        val lines = ArrayList<String>()
        for (key in keys) {
            val spec = QuestSpecs.load(key)
            val def = BuiltQuests.all.firstOrNull { it.name == (spec.defName ?: spec.name) || it.name.equals(spec.name, ignoreCase = true) }
            val gaps: Set<String>
            val walked: Int
            if (def == null) {
                lines += "SPECPLAYER $key verdict=GAPS (QuestDef '${spec.defName ?: spec.name}' not in BuiltQuests.all)"
                gaps = setOf("$key\tunregistered\t-")
                walked = 0
            } else {
                val report = playSpec(spec, def, *packageScripts(def.definedIn).toTypedArray())
                lines += report.summary
                gaps = report.rows.filter { it.isGap }.map { "$key\t${it.kind}\t${it.edge}" }.toSet()
                walked = Regex(""" walked=(\d+) """).find(report.summary)?.groupValues?.get(1)?.toInt() ?: 0
            }
            gaps.forEach { lines += "GAP\t$it" }
            val floor = floors[key] ?: 0
            when {
                walked < floor -> problems += "$key walked $walked < floor $floor (regression)"
                walked == floor -> (gaps - known).takeIf { it.isNotEmpty() }?.let { problems += "$key new gaps at the same progress: $it" }
                else -> hints += "$key walked $walked > floor $floor: raise `$key\twalked\t$walked` and refresh its gap rows"
            }
            val stale = known.filter { it.startsWith("$key\t") } - gaps
            if (walked >= floor && stale.isNotEmpty()) hints += "$key: no longer seen (remove): $stale"
        }
        val floor = if (problems.isEmpty()) listOf("FLOOR\tOK") else problems.map { "FLOOR\tREGRESSION\t$it" }
        val text = (lines + hints.map { "HINT\t$it" } + floor).joinToString("\n")
        runCatching { File("build/specplayer").mkdirs(); File("build/specplayer/ALL.txt").writeText(text) }
        text.lines().forEach { println("SPECPLAYER-ALL $it") }
        // REPORT-ONLY (manager 12-09): not part of FINAL / the ship gate yet. Nightly's
        // tools/ci/specplayer_report.py reads the FLOOR lines; SPECPLAYER_STRICT=1 makes it fail here.
        if (System.getenv("SPECPLAYER_STRICT") == "1") check(problems.isEmpty()) { "SpecPlayer ($BASELINE): $problems" }
    }

    private companion object {
        const val SPECS = "content/quests/specs"
        const val BASELINE = "content/quests/src/integration/resources/specplayer-baseline.txt"
    }
}
