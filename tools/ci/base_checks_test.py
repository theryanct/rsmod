#!/usr/bin/env python3
"""Must-pass and must-fail cases for base_checks.py, and for the wiring that makes base come first."""
import contextlib
import io
import os
import re
import subprocess
import sys
import tempfile
import textwrap

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import base_checks as b  # noqa: E402
import stage_invisible  # noqa: E402

GOOD = "QH-SEMANTIC quests=150 coord=0 meaning=0 trace=9 endstate=0 multivar=45\n"
SKRACH = "QH-SEMANTIC quests=150 coord=2 meaning=11 trace=0 endstate=2 multivar=45\n"  # f4cf72ff3


def wf(name):
    return open(os.path.join(HERE, "..", "..", ".github", "workflows", name), encoding="utf-8").read().replace("\r\n", "\n")


def walked(line="", qh=None, silent="-", noted="", ran=True):
    """What `walked` finds, on a run whose only test printed `line`. qh: the Quest Helper check's output. silent: a tool
    that says nothing and exits 0. noted: a stage visibility row accepted earlier. ran=False: no test ran."""
    real, here = b.py, os.getcwd()
    b.py = lambda *a: (0, qh or GOOD) if "qh_semantic" in a[0] else (0, "") if silent in a[0] else real(os.path.join(HERE, "../..", a[0]), *a[1:])
    with tempfile.TemporaryDirectory() as d:
        with open(os.path.join(d, "TEST-x.xml"), "w", encoding="utf-8") as f:
            f.write(f"<testsuite>{'<testcase />' if ran else ''}<system-out>{line}</system-out></testsuite>")
        if noted:
            os.makedirs(os.path.join(d, os.path.dirname(stage_invisible.BASELINE)))
            with open(os.path.join(d, stage_invisible.BASELINE), "w", encoding="utf-8") as f:
                f.write(noted)
        try:
            os.chdir(d)  # an empty tree: no row is accepted
            with contextlib.redirect_stdout(io.StringIO()):
                return b.check_walked(d)
        finally:
            os.chdir(here)
            b.py = real


def job(text, name):
    m = re.search(rf"^  {name}:\n(.*?)(?=^  [\w-]+:\n|\Z)", text, re.M | re.S)
    return m.group(1) if m else ""


def needs(text, name):
    m = re.search(r"^    needs: (.*)$", job(text, name), re.M)
    return set(re.findall(r"[\w-]+", m.group(1))) if m else set()


def condition(text, name):
    m = re.search(r"^    if: (.*)$", job(text, name), re.M)
    return m.group(1).strip('"') if m else ""


def gate(ref, code, mode, base, full, integ, boot="success"):
    """Run rail-gate's own script on these results: does it pass?"""
    script = textwrap.dedent(job(bb, "rail-gate").split("        run: |\n")[1])
    env = dict(os.environ, SCOPE="success", CODE=code, BOOT=boot, MODE=mode, BASE=base, FULL=full, INTEG=integ, REF="refs/heads/" + ref)
    return subprocess.run([b.local_check.find_bash(), "-e", "-c", script], env=env, capture_output=True).returncode == 0


def questlints(code, lint="progress_tests", says=None, cache=False):
    """questlints.sh in an empty tree whose only lint prints `says` and exits with `code` -> (exit code, output)."""
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, "tools/quest-check"))
        if cache:
            os.makedirs(os.path.join(d, ".data/cache/vanilla"))
            open(os.path.join(d, ".data/cache/vanilla/main_file_cache.dat2"), "w").close()
        with open(os.path.join(d, f"tools/quest-check/{lint}.py"), "w", encoding="utf-8") as f:
            f.write(f"print({says or f'lint says {code}'!r})\nraise SystemExit({code})\n")
        script = os.path.abspath(os.path.join(HERE, "../rail/questlints.sh")).replace(os.sep, "/")
        r = subprocess.run([b.local_check.find_bash(), script], cwd=d, capture_output=True, text=True)
        return r.returncode, r.stdout


SETUP = "uses: ./.github/actions/rsmod-install"
SHARED_CACHE = ("GRADLE_BUILD_ACTION_CACHE_KEY_JOB: build", "GRADLE_BUILD_ACTION_CACHE_KEY_JOB_INSTANCE: b8a35c2f917259958c9abe8f2ff1b5ff",
                "cache-read-only: true")


def own_downloads(name, text):
    """Jobs that set up RS Mod without the shared Gradle cache: each downloads every library, and Maven Central then refuses some."""
    jobs = re.findall(r"^  ([\w-]+):\n(.*?)(?=^  [\w-]+:\n|\Z)", text.split("\njobs:\n")[-1], re.M | re.S)
    return [f"{name}: {j}" for j, body in jobs
            if SETUP in body and not set(SHARED_CACHE) <= {x.strip() for x in body.splitlines()}]


LINTS = "[0] x.py: ok\n" * 8 + "[0] base_checks.py: BASE qh: green\n"
S, K, F, C = "success", "skipped", "failure", "cancelled"
BASE_USES = "    uses: ./.github/workflows/base.yml"
Q = ["org.rsmod.content.quests.playthrough." + c + "PlaythroughTest" for c in ("Biohazard", "RfdSkrach", "DemonSlayer", "Dwarf", "Golem", "Haunted", "Priest")]
has = {"api/player", "content/skills/cooking"}.__contains__
row = ["content/quests/src/integration/kotlin/x/FooTest.kt", "x.FooTest", "MISSING", "0"]
slow = ["content/quests/src/integration/kotlin/x/InterruptionTest.kt", "x.InterruptionTest", "MISSING", "0"]
far = ["content/bosses/src/integration/kotlin/x/BarTest.kt", "x.BarTest", "MISSING", "0"]
bb, full, strict, focused, base = (wf(x) for x in ("batch-boot.yml", "nightly-ci.yml", "strict-quests.yml", "focused-integ.yml", "base.yml"))
WORKFLOWS = {n: wf(n) for n in sorted(os.listdir(os.path.join(HERE, "..", "..", ".github", "workflows"))) if n.endswith((".yml", ".yaml"))}
CASES = [
    ("pass: clean Quest Helper result", b.qh_problems(GOOD) == []),
    ("fail: Skrach's step numbers", len(b.qh_problems(SKRACH)) == 3),
    ("fail: no result line", b.qh_problems("boom") != []),
    ("fail: a category is missing", b.qh_problems(GOOD.replace("meaning=0 ", "")) != []),
    ("fail: nothing compared", b.qh_problems(GOOD.replace("150", "0")) != []),
    ("fail: too few traces", b.qh_problems(GOOD, 2000) != []),
    ("pass: enough traces", b.qh_problems(GOOD, 2001) == []),
    ("focused filter: names are fine", all(b.scope_problems(":a:integration", x, Q) == [] for x in ("*Rfd*", "BiohazardPlaythroughTest,Golem*", Q[0], "*RfdSkrach*.some test", ""))),
    ("focused filter: reaching most classes is refused",
     all(b.scope_problems(":a:integration", x, Q) for x in (",", " ", "*", "*Test", "*quests*", "org.rsmod*", "*s*Test", "*.*", "Rfd*,*", "*Test.*a*", "*.*Test.some test", "Golem*,*Test.A*", "* playthrough", "* *", "golem, * p*", "*the*", "Golem*,*in*", "*playthrough", "*Test*a*", "*Test*e*", "*T*the*", "*Playthrough*a*"))),
    ("focused filter: one class by its short form, or one of its methods, is fine",
     all(b.scope_problems(":a:integration", x, Q) == [] for x in ("*.BiohazardPlaythroughTest", "*.Golem*", "*BiohazardPlaythroughTest.*a*", "*RfdSkrach*a*"))),
    ("strict filter: names are fine", all(b.scope_problems("", x, Q, True) == [] for x in ("Rfd", "Rfd,Golem", "Rfd,"))),
    ("strict filter: reaching most classes is refused", all(b.scope_problems("", x, Q, True) for x in (",", "Test", "test", "playthrough", "PLAY", "a", "Play"))),
    ("focused tasks: only spelled-out module tests", all(b.scope_problems(x, "*Rfd*", Q) for x in ("integration", "content:quests:integration", ":a:build", ":a:test --rerun"))),
    ("focused tasks: a shortened module name is refused, real ones are not", len(b.unknown_modules(":content:quest:integration :c:q:integration", {"content/quests"}.__contains__)) == 2
     and b.unknown_modules(":content:quests:integration :content:quests:test", {"content/quests"}.__contains__) == []),
    ("wiring: the focused command asks for real module names", "bad += unknown_modules(argv[1])" in open(os.path.join(HERE, "base_checks.py"), encoding="utf-8").read()),
    ("tasks: docs or CI change still runs the quests", b.tasks([".github/workflows/x.yml", "README.md"], has) == [":content:quests:integration"]),
    ("tasks: changed modules with tests", b.tasks(["api/player/src/main/A.kt", "content/skills/cooking/build.gradle.kts", "api/none/src/main/B.kt", "content/quests/src/main/C.kt"], has)
     == [":content:quests:integration", ":api:player:integration", ":content:skills:cooking:integration"]),
    ("evidence: a class without a result fails", len(b.evidence_problems([row], {"content/quests"})) == 1),
    ("evidence: sweeps and modules that were not asked to run do not", b.evidence_problems([slow, far], {"content/quests"}) == []),
    ("sweeps: all left out when nothing of theirs changed", b.left_out(["README.md", b.PLAYTHROUGHS + "FooTest.kt"], lambda c: "") == list(b.SLOW)),
    ("sweeps: one whose own file changed runs", "InterruptionTest" not in b.left_out([b.PLAYTHROUGHS + "InterruptionTest.kt"], lambda c: "")),
    ("sweeps: one whose data file changed runs",
     set(b.SLOW) - set(b.left_out(["content/quests/src/integration/resources/menu.txt"], lambda c: '"/menu.txt"' if c == "SharedNpcTalkTest" else "")) == {"SharedNpcTalkTest"}),
    ("evidence: a sweep that had to run but did not fails", len(b.evidence_problems([slow], {"content/quests"}, [])) == 1),
    ("the sweeps exist (a renamed one would run in base unnoticed)",
     all(os.path.exists(os.path.join(HERE, "../../content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough", c + ".kt")) for c in b.SLOW)),
    ("wiring: batch boot's full and integ wait for base and boot", all({"base", "boot"} <= needs(bb, j) for j in ("full", "integ"))),
    ("wiring: rail-gate reads base", "base" in needs(bb, "rail-gate") and "needs.base.result" in job(bb, "rail-gate")),
    ("wiring: shards, strict and whole-module runs wait for base",
     all("base" in needs(t, j) for t, j in ((full, "shard"), (strict, "strict"), (focused, "focused")))),
    ("wiring: who may start without base", [condition(full, "shard"), condition(strict, "strict"), condition(focused, "focused")] == [
        "!cancelled() && (needs.base.result == 'success' || github.event_name == 'schedule' || inputs.base_done)",
        "!cancelled() && (needs.base.result == 'success' || github.event_name == 'schedule' || inputs.filter != '')",
        "!cancelled() && (needs.base.result == 'success' || inputs.tests != '' || !contains(inputs.module, ':content:quests:integration'))"]),
    ("wiring: when base runs", [condition(t, "base") for t in (bb, full, strict, focused)] == [
        "needs.scope.outputs.code == 'true' && needs.scope.outputs.full == 'true'",
        "github.event_name != 'schedule' && !inputs.base_done", "github.event_name != 'schedule' && inputs.filter == ''",
        "inputs.tests == '' && contains(inputs.module, ':content:quests:integration')"]
     and all(BASE_USES in job(t, "base") for t in (bb, full, strict, focused))),
    ("wiring: base_done is off unless the caller says so", "default: false" in full.split("base_done:")[1].split("concurrency:")[0]
     and all("      base_done: true" in job(bb, j) for j in ("full", "integ"))),
    ("wiring: scope asks for base on every integ push and every mode=full branch",
     "refs/heads/integ/*) full=true;;" in job(bb, "scope") and "'^mode=full' && full=true;;" in job(bb, "scope")),
    ("wiring: base really runs its checks", "base_checks.py static\n" in job(base, "static") and "./gradlew test " in job(base, "unit")
     and "base_checks.py xml ci-xml\n" in job(base, "ingame") and "--console=plain $tasks\n" in job(base, "ingame")
     and "static" in needs(base, "ingame") and "continue-on-error" not in base
     and '[ "$cases" -ge 1 ] || { echo "::error::no unit test ran"; exit 1; }' in job(base, "unit")),
    ("wiring: the static job has the history the progress-test lint compares with",
     "fetch-depth: 0" in job(base, "static").split("- name: Base fixtures")[0]),
    ("questlints: runs the progress-test lint, green", [questlints(0)[0], "[0] progress_tests.py: lint says 0" in questlints(0)[1]] == [0, True]),
    ("questlints: a red progress-test lint is red", [questlints(1)[0], "[1] progress_tests.py: lint says 1" in questlints(1)[1]] == [1, True]),
    # qh_semantic.py itself exits 0 on a finding; the counts decide.
    ("questlints: runs the Quest Helper check, green and red", all(
        (c, True) == (r, f"[{c}] base_checks.py: BASE qh: {word}" in o)
        for c, word, says in ((0, "green", GOOD), (1, "RED", SKRACH)) for r, o in [questlints(0, "qh_semantic", says)])),
    ("static: green only when questlints ran the Quest Helper check", b.lint_problems(0, LINTS) == []
     and b.lint_problems(0, LINTS.replace("base_checks", "other")) != [] and b.lint_problems(1, LINTS) != []
     and b.lint_problems(0, "[0] base_checks.py: BASE qh: green\n") != []),
    ("questlints: a check without its game cache is named and counted, and runs when the cache is there", all(
        (named, f"{n} checks skipped" in o) == (not cache, True) for cache, n in ((False, 2), (True, 1))
        for o in [questlints(0, "varbit_width", cache=cache)[1]]
        for named in ["[skip] varbit_width.py: no game cache" in o and "[0] varbit_width.py" not in o])),
    ("walked: green on a clean run", walked() == []),
    ("walked: red on a step that uses an npc nobody sees", "Talk-to" in "".join(walked("STEP-INVISIBLE\tFoo\tfoo_npc\tTalk-to\tno model\n"))),
    ("walked: red on a stage where nothing can be seen", "Foo at value 3" in "".join(walked("STAGE-INVISIBLE\tFoo\t3\t1,2,0\tnearest=x\n"))),
    ("walked: a noted row whose quest was edited stays quiet (Batch boot judges the notes)",
     walked("STAGE-INVISIBLE\tFoo\t3\t1,2,0\tnearest=x\n", noted="Foo\t3\t1,2,0\tnearest=x\ta note files=000000000000\n") == []),
    ("walked: red when a check says nothing", [len(walked(silent=s)) for s in ("step_invisible", "stage_invisible")] == [1, 1]),
    ("walked: red when no test ran", len(walked(ran=False)) == 1),
    ("walked: red on a Quest Helper finding", len(walked(qh=SKRACH)) == 1),
    ("wiring: the focused run fails on what `walked` finds", "run: python3 -I tools/ci/base_checks.py walked focused-xml\n" in job(focused, "focused")
     and "continue-on-error" not in focused and "::warning::" not in focused),
    # GitHub takes a skipped required check as passed, so rail-gate must always run.
    ("wiring: rail-gate always runs and reads every job, and the full runs start when due",
     [condition(bb, j) for j in ("rail-gate", "full", "integ")] == ["always()",
        "needs.boot.outputs.mode == 'full' && github.ref != 'refs/heads/main' && !startsWith(github.ref, 'refs/heads/integ/')",
        "startsWith(github.ref, 'refs/heads/integ/')"]
     and needs(bb, "rail-gate") == {"scope", "boot", "base", "full", "integ"}),
    ("wiring: focused and strict refuse a disguised full run", 'base_checks.py focused "$MODULES" "$TESTS"' in job(focused, "focused")
     and 'base_checks.py strict "$FILTER"' in job(strict, "strict")),
    ("wiring: every job that sets up RS Mod uses the shared Gradle cache", sum(SETUP in t for t in WORKFLOWS.values()) >= 5
     and [x for n, t in WORKFLOWS.items() for x in own_downloads(n, t)] == []),
    ("wiring: such a job without any one of the three lines is found", all(
        own_downloads("x", strict.replace(line, "# " + line)) == ["x: strict"] for line in SHARED_CACHE)),
    ("rail-gate passes: main, docs, ordinary branch, full branch, bundle", all((
        gate("main", "true", "none", K, K, K), gate("item/x", "false", "", K, K, K, K), gate("item/x", "true", "affected", K, K, K),
        gate("item/x", "true", "affected", S, K, K), gate("ci/x", "true", "full", S, S, K), gate("integ/b1", "true", "", S, K, S)))),
    ("rail-gate fails: base or the full run red, skipped or cancelled when one is due", not any(
        gate("ci/x", "true", "full", r, S, K) or gate("ci/x", "true", "full", S, r, K) or gate("integ/b1", "true", "", r, K, S)
        or gate("integ/b1", "true", "", S, K, r) for r in (K, F, C))),
    ("rail-gate fails: a red base on any branch", not any(gate("item/x", "true", "affected", r, K, K) for r in (F, C))),
    ("wiring: the same Quest Helper categories as the full run", re.search(r"QH_FAIL_ON: (.*)", full).group(1).split() == list(b.QH_ZERO)),
]


def main():
    bad = [n for n, ok in CASES if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"BASE-CHECKS-FIXTURES cases={len(CASES)} ok={len(CASES) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
