package org.rsmod.content.quests.playthrough

import java.io.File
import java.lang.reflect.Method
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState

/**
 * REPORT-ONLY strict run (README "Strict mode"): every `*PlaythroughTest` class's main
 * playthrough (its enabled test whose playthrough ends complete with the most steps) is played
 * with [PlaythroughMode.strict] on. Never fails the build: per quest it records pass/fail, the
 * first failing step and why (with a failure class), ticks walked and transports used, and writes
 * `build/reports/strict-quest-report.md` + `.tsv` (rewritten after every quest).
 *
 * Off unless `STRICT_QUESTS=1` (env) or `-Pstrict=true` (system property `strict`). Env:
 * `STRICT_FILTER=Cook,Demon` (class-name substrings), `STRICT_SHARDS=n` + `STRICT_SHARD=i`
 * (0-based; every n-th class from i, report files suffixed `-shard<i>`).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictQuestReportTest {
    private class Row(
        val quest: String,
        val test: String,
        val result: String,
        val step: String,
        val kind: String,
        val reason: String,
        val ticks: Int,
        val transports: Int,
        val warns: Int,
        val ms: Long,
        val teleports: List<String> = emptyList(),
        val scope: String = "-",
        /** Steps got through (all of the test's playthroughs); strict_gate.py ratchets on it. */
        val stepsDone: Int = 0,
        /** Steps the main test's captured playthroughs hold (the denominator for [stepsDone]). */
        val stepsTotal: Int = 0,
        /** Pinned random values nothing rolled for (report only, triage L14). */
        val unusedPins: Int = 0,
        /** Random draws per stream, "step/ticker/ambient#hash of the drawn values" (the determinism check compares it). */
        val draws: String = "-",
        /** Places the test put the player without a way a player has ([PlaythroughMode.strictJumps]). */
        val jumps: List<String> = emptyList(),
        /** Places the test marks as a teleport, not reached because the run failed before them. */
        val jumpsUnseen: List<String> = emptyList(),
        /** "whole", or "part: why" when the test covers only part of the quest. */
        val coverage: String = "-",
        /** [jumps] again, with where the player stood and why strict found no way. */
        val jumpReasons: List<String> = PlaythroughMode.strictJumps.values.toList(),
    )

    @Test
    fun GameTestState.`strict quest report`() {
        val enabled = System.getenv("STRICT_QUESTS") == "1" || System.getProperty("strict") == "true"
        Assumptions.assumeTrue(enabled, "strict report off (STRICT_QUESTS=1 or -Pstrict=true)")
        orderSeed = System.getenv("STRICT_ORDER_SEED")?.trim()?.toLongOrNull()
        val shards = System.getenv("STRICT_SHARDS")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val shard = System.getenv("STRICT_SHARD")?.toIntOrNull()?.coerceIn(0, shards - 1) ?: 0
        // An empty STRICT_FILTER (the workflow always sets it) means all quests, not none.
        val filter =
            System.getenv("STRICT_FILTER")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
        val classes =
            playthroughTestClasses()
                .filter { cls -> filter == null || filter.any { cls.simpleName!!.contains(it, ignoreCase = true) } }
                .filterIndexed { i, _ -> i % shards == shard }
                .let { picked ->
                    // STRICT_ORDER_SEED: run this shard's quests in a shuffled order (the seed is in the
                    // report), to show no quest's result depends on the quests run before it.
                    val seed = orderSeed ?: return@let picked
                    picked.shuffled(java.util.Random(seed))
                }
        val suffix = if (shards > 1) "-shard$shard" else ""
        val hooked = StrictProblems.install()
        // The one-pass probe of every live script (also covers the custom-scope wrappers).
        PlaythroughMode.strict = true
        runCatching { StrictScripts.probe(this) }
        PlaythroughMode.reset()
        val rows = ArrayList<Row>()
        val started = System.nanoTime()
        try {
            for (cls in classes) {
                rows += runCatching { runOne(cls) }.getOrElse { e ->
                    Row(cls.simpleName!!.removeSuffix("PlaythroughTest"), "-", "ERROR", "-", "RUNNER", oneLine(e.toString()), 0, 0, 0, 0)
                }
                runCatching { write(rows, suffix, hooked, classes.size, System.nanoTime() - started) }
            }
        } finally {
            PlaythroughMode.reset()
            StrictProblems.uninstall()
            runCatching { write(rows, suffix, hooked, classes.size, System.nanoTime() - started) }
        }
        val failed = rows.count { it.result != "PASS" }
        println("STRICT-QUESTS ${rows.size} quests, ${rows.size - failed} pass, $failed fail (report only)")
    }

    private fun GameTestState.runOne(cls: KClass<*>): Row {
        val name = cls.simpleName!!.removeSuffix("PlaythroughTest")
        val main = mainTest(cls) ?: return Row(name, "-", "SKIP", "-", "NO_TEST", "no enabled playthrough test", 0, 0, 0, 0)
        val captured = runCatching { capturePlaythroughs(main) }.getOrDefault(emptyList())
        val total = captured.sumOf { it.steps.size }
        val started = System.nanoTime()
        PlaythroughMode.reset()
        PlaythroughMode.strict = true
        PlaythroughMode.strictListed += listedPlaces(name).keys
        try {
            invokePlaythroughTest(main)
            val ms = (System.nanoTime() - started) / 1_000_000
            val jumps = PlaythroughMode.strictJumps
            // A place whose way another test proves (tools/ci/strict_jumps.tsv) doesn't stop a PASS; the gate counts it.
            val open = jumps.filterKeys { listedPlaces(name)[it].let { proof -> proof == null || proof == "-" } }
            val jumped = open.isNotEmpty()
            // Every step worked, but not from where a player would stand: that is no PASS.
            return Row(
                name, main.name, if (jumped) "FAIL" else "PASS", if (jumped) "to ${open.keys.first()}" else "-",
                if (jumped) "UNPROVEN_JUMP" else "-",
                if (jumped) oneLine("${open.size} place(s) without a way a player has: ${open.values.joinToString("; ")}") else "-",
                PlaythroughMode.strictTicks,
                PlaythroughMode.strictTransports, PlaythroughMode.strictWarns.size, ms,
                PlaythroughMode.strictTeleportsUsed.toList(), PlaythroughMode.strictScope,
                PlaythroughMode.strictStepsDone, total, PlaythroughMode.strictUnusedPins, draws(),
                jumps.keys.toList(), emptyList(), coverage(captured),
            )
        } catch (e: Throwable) {
            val ms = (System.nanoTime() - started) / 1_000_000
            val raw = e.message ?: e.toString()
            val message = oneLine(raw)
            val step = PlaythroughMode.strictFailStep ?: "-"
            // A crash (not a PlaythroughFailure) names its first frames: the message alone ("Index 13 out
            // of bounds for length 3") says nothing about where.
            val frames = if (e is PlaythroughFailure) "" else " @ " + e.stackTrace.take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            val reason = message.substringAfter("$step: ", message) + frames
            return Row(
                name, main.name, "FAIL", step, kind(raw, e), reason, PlaythroughMode.strictTicks,
                PlaythroughMode.strictTransports, PlaythroughMode.strictWarns.size, ms,
                PlaythroughMode.strictTeleportsUsed.toList(), PlaythroughMode.strictScope,
                PlaythroughMode.strictStepsDone, total, PlaythroughMode.strictUnusedPins, draws(),
                PlaythroughMode.strictJumps.keys.toList(), unseenJumps(captured), coverage(captured),
            )
        } finally {
            PlaythroughMode.reset()
        }
    }

    /** The places the test marks as a teleport that this (failed) run never proved or disproved. */
    private fun unseenJumps(captured: List<Playthrough>): List<String> {
        val steps = captured.flatMap { it.steps }.drop(PlaythroughMode.strictStepsDone)
        val marked =
            steps.mapNotNull { step ->
                when (step) {
                    is PlaythroughStep.StandAt -> step.coords.takeIf { step.teleport }
                    is PlaythroughStep.CastOnObjFrom -> step.from
                    else -> null
                }
            }
        val areas = captured.flatMap { it.strictTeleports }.map { it.key }
        return (marked.map { jumpKey(it) } + areas).distinct().filter { it !in PlaythroughMode.strictJumps }
    }

    /** The places of [quest] in tools/ci/strict_jumps.tsv (rows "quest, place, proof") with their proof, "-" for an open one. */
    private fun listedPlaces(quest: String): Map<String, String> =
        File("tools/ci/strict_jumps.tsv").takeIf { it.exists() }?.readLines().orEmpty()
            .filter { !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.size == 3 && it[0] == quest }
            .associate { it[1] to it[2].trim() }

    /** Whether the test plays the quest from its start to "complete", or only a part of it. */
    private fun coverage(captured: List<Playthrough>): String {
        val why = ArrayList<String>()
        if (captured.none { p -> p.steps.any { it is PlaythroughStep.ExpectComplete } }) why += "never checks that the quest is complete"
        val forced = captured.flatMap { it.steps }.count { it is PlaythroughStep.ForceState }
        val set = PlaythroughMode.strictStagesSet
        if (set.isNotEmpty()) why += "the test sets the stage itself (${set.size}x, first ${set.first()})"
        else if (forced > 0) why += "the test sets the stage itself (${forced}x)"
        return if (why.isEmpty()) "whole" else oneLine("part: ${why.joinToString("; ")}").take(REASON_CHARS)
    }

    /** The enabled test whose (captured) playthrough ends complete with the most steps. */
    private fun GameTestState.mainTest(cls: KClass<*>): Method? {
        val tests = enabledPlaythroughTests(cls)
        if (tests.isEmpty()) return null
        return tests.maxByOrNull { test ->
            val captured = runCatching { capturePlaythroughs(test) }.getOrDefault(emptyList())
            val complete = captured.any { p -> p.steps.lastOrNull { it.isExpect() } is PlaythroughStep.ExpectComplete }
            val steps = captured.sumOf { it.steps.size }
            (if (complete) 1_000_000 else 0) + steps
        }
    }

    private fun PlaythroughStep.isExpect(): Boolean =
        this is PlaythroughStep.ExpectComplete || this is PlaythroughStep.ExpectState

    private var orderSeed: Long? = null

    private fun draws(): String =
        "${PlaythroughMode.strictStepDraws}/${PlaythroughMode.strictTickerDraws}/${PlaythroughMode.strictAmbientDraws}" +
            "#" + Integer.toHexString(PlaythroughMode.strictDrawHash)

    private fun kind(raw: String, e: Throwable): String = strictFailureClass(raw, e)

    private fun write(rows: List<Row>, suffix: String, hooked: Boolean, total: Int, nanos: Long) {
        val dir = File("build/reports").apply { mkdirs() }
        val tsv = StringBuilder("quest\ttest\tresult\tfirst_failing_step\tclass\treason\tticks_walked\ttransports\twarns\tms\tsteps_done\tsteps_total\tunused_pins\tdraws\tjumps\tcoverage\tjump_places\tjump_places_unseen\n")
        for (r in rows) {
            tsv.append(listOf(r.quest, r.test, r.result, r.step, r.kind, r.reason, r.ticks, r.transports, r.warns, r.ms, r.stepsDone, r.stepsTotal, r.unusedPins, r.draws, r.jumps.size, r.coverage, r.jumps.joinToString("|").ifEmpty { "-" }, r.jumpsUnseen.joinToString("|").ifEmpty { "-" }).joinToString("\t") { it.toString().replace('\t', ' ') })
            tsv.append('\n')
        }
        File(dir, "strict-quest-report$suffix.tsv").writeText(tsv.toString())

        val pass = rows.count { it.result == "PASS" }
        val fail = rows.count { it.result == "FAIL" || it.result == "ERROR" }
        val md = StringBuilder()
        md.append("# Strict quest report$suffix\n\n")
        md.append("Report only (never fails the build). Strict mode: no teleports (walked with the engine's route finder, ")
        md.append("real doors / ladders / stairs), world-spawned npcs only, and any REACH_REFUSED / NOTHING / NOOP / ")
        md.append("UNHANDLED / SCRIPT_ERROR line or a dialogue ending without its expected state fails the step.\n\n")
        md.append("- quests: ${rows.size} of $total run, **$pass pass**, **$fail fail**, ${rows.count { it.result == "SKIP" }} skipped\n")
        md.append("- runtime: ${nanos / 1_000_000_000}s; ticks walked: ${rows.sumOf { it.ticks }}; transports used: ${rows.sumOf { it.transports }}\n")
        md.append("- quest order: ${orderSeed?.let { "shuffled, STRICT_ORDER_SEED=$it" } ?: "default"}\n")
        md.append("- gameplay-problems hook: ${if (hooked) "listening (logback appender)" else "NOT installed (no logback binding)"}\n\n")
        md.append("## Failure classes\n\n| class | quests |\n|---|---|\n")
        rows.filter { it.result == "FAIL" || it.result == "ERROR" }.groupingBy { it.kind }.eachCount()
            .entries.sortedByDescending { it.value }
            .forEach { (k, n) -> md.append("| $k | $n |\n") }
        md.append("\n## Quests\n\n| quest | result | steps | jumps | covers | first failing step | class | reason | ticks | transports | ms |\n|---|---|---|---|---|---|---|---|---|---|---|\n")
        for (r in rows) {
            val reason = r.reason.take(REASON_CHARS).replace("|", "\\|")
            md.append("| ${r.quest} | ${r.result} | ${r.stepsDone}/${r.stepsTotal} | ${r.jumps.size} | ${r.coverage.replace("|", "\\|")} | ${r.step.replace("|", "\\|")} | ${r.kind} | $reason | ${r.ticks} | ${r.transports} | ${r.ms} |\n")
        }
        md.append("\n## Places without a way (proofs: tools/ci/strict_jumps.tsv)\n\n")
        for (r in rows) for (why in r.jumpReasons) md.append("- ${r.quest}: ${oneLine(why)}\n")
        md.append("\n## Strict test-world probe (every live script, one pass)\n\n")
        md.append("- all-modules child module: ${StrictScripts.moduleError ?: "ok"}\n")
        md.append("- scripts left out: ${StrictScripts.probeFailures.size} (static exclusions: ${StrictScripts.EXCLUDED.size} scripts, ${StrictScripts.EXCLUDED_MODULES.size} modules)\n")
        for ((name, why) in StrictScripts.probeFailures) md.append("  - `$name`: ${why.replace("|", "\\|")}\n")
        md.append("\n## Test-world script sets\n\n")
        rows.groupingBy { if (it.scope.startsWith("FALLBACK")) "FALLBACK" else it.scope }.eachCount()
            .forEach { (k, n) -> md.append("- $k: $n quest(s)\n") }
        rows.filter { it.scope.startsWith("FALLBACK") }.take(10)
            .forEach { md.append("  - ${it.quest}: ${it.scope.take(REASON_CHARS).replace("|", "\\|")}\n") }
        md.append("\n## Declared quest-only-area teleports (teleport-allowed)\n\n")
        val used = rows.flatMap { r -> r.teleports.map { "| ${r.quest} | ${it.replace("|", "\\|")} |" } }
        if (used.isEmpty()) md.append("none\n") else md.append("| quest | teleport (from -> to: reason) |\n|---|---|\n").append(used.joinToString("\n")).append('\n')
        File(dir, "strict-quest-report$suffix.md").writeText(md.toString())
    }

    private fun oneLine(text: String): String = text.replace('\n', ' ').replace('\r', ' ').take(MAX_CHARS)

    private companion object {
        const val REASON_CHARS = 300
        const val MAX_CHARS = 2000
        const val PACKAGE = "org.rsmod.content.quests.playthrough"

        /** Every `*PlaythroughTest` class in this package, by name. */
        fun playthroughTestClasses(): List<KClass<*>> {
            val path = PACKAGE.replace('.', '/')
            val loader = Thread.currentThread().contextClassLoader ?: StrictQuestReportTest::class.java.classLoader
            val names = sortedSetOf<String>()
            for (url in loader.getResources(path).toList()) {
                when (url.protocol) {
                    "file" ->
                        File(url.toURI()).listFiles()?.forEach { f ->
                            if (f.isFile && f.name.endsWith("PlaythroughTest.class")) names += f.name.removeSuffix(".class")
                        }
                    "jar" -> {
                        val jar = (url.openConnection() as java.net.JarURLConnection).jarFile
                        for (entry in jar.entries()) {
                            val n = entry.name.removePrefix("$path/")
                            if (entry.name.startsWith("$path/") && '/' !in n && n.endsWith("PlaythroughTest.class")) {
                                names += n.removeSuffix(".class")
                            }
                        }
                    }
                }
            }
            return names
                .filter { '$' !in it }
                .mapNotNull { runCatching { Class.forName("$PACKAGE.$it", false, loader).kotlin }.getOrNull() }
        }
    }
}

private val FAILURE_TAG = Regex("""\[([A-Z_]+)\]""")

/**
 * The strict report's failure class, from the failure's own text only: the TRACE trailer (12-09)
 * lists "options offered" and recent messages, and once put 22 relog-loss rows (and others) under
 * OPTIONS. Internal for the runner's own tests (StrictWarmUpRelogTest).
 */
internal fun strictFailureClass(raw: String, e: Throwable): String {
    val message = raw.substringBefore("\n  TRACE").substringBefore("; last closes: ")
    FAILURE_TAG.find(message)?.let { return it.groupValues[1] }
    return when {
        "AUTO-RELOG" in message || "lost on relog" in message -> "RELOG_LOSS"
        "MID-RELOG" in message -> "MID_RELOG"
        e !is PlaythroughFailure -> "CRASH"
        "not world-spawned" in message -> "NPC_SPAWN"
        "can't reach that" in message -> "REACH_REFUSED"
        "state unchanged" in message || "expected state" in message || "expected the complete" in message -> "STATE"
        "dialogue never opened" in message -> "NO_DIALOGUE"
        "option" in message -> "OPTIONS"
        else -> "OTHER"
    }
}
