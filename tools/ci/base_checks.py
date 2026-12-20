#!/usr/bin/env python3
"""The wide base of the trust pyramid (2026-12-18): what must be green before any full run starts.
Called by .github/workflows/base.yml. It only calls checks that exist already; the full run keeps all of
its own. Written after a full suite went red on something a six-second static check already knew.

  static          tools/rail/questlints.sh, then the Quest Helper check on the sources alone (no tests).
  tasks [base]    the in-game test tasks to run: the quest module, plus every other changed module's own.
  exclude [base]  INTEG_EXCLUDE for that run: the slow sweeps, which only the full run does. A sweep whose own
                  file, or a data file it names, changed is not excluded.
  xml <dir>       the full run's report-job checks on that run's results (JUnit XML also at module paths).
  focused <tasks> <tests>   may this focused run go without base? Prints game=true|false (false = unit tests only).
  ran <tasks> <tests>       after a focused run: did every pattern find a test that ran, and every module run one?
  strict <filter>           the same as focused for a filtered strict run. Names that reach over a third of the quest classes
                            would be a full run without base: refused.
Exit 1 on any red check, on no tests, and on no quests compared.
"""
import fnmatch
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import affected_tests  # noqa: E402
import local_check  # noqa: E402

# 2026-12-18 timings: these were about 400 of the quest module's 528 s of test time.
SLOW = ("DialogueTreeWalkTest", "InterruptionTest", "SharedNpcTalkTest", "SpecPlayerTest",
        "StrictPinIsolationTest", "StrictWalkCorsairDeckTest", "StrictWalkTwinsTest", "StrictWarmUpRelogTest")
QUESTS = "content/quests"
PLAYTHROUGHS = QUESTS + "/src/integration/kotlin/org/rsmod/content/quests/playthrough/"
# The same numbers and categories as nightly-ci.yml's "QH semantic sync" step.
QH_ZERO = ("coord", "endstate", "meaning")
QH_MIN_QUESTS, QH_MIN_TRACES = 125, 2000


def py(*args):
    r = subprocess.run([sys.executable, "-I", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.returncode, r.stdout + r.stderr


def qh_problems(out, traces=None):
    """What is wrong in qh_semantic.py's output; [] = fine. traces=None: a static run, no trace minimum."""
    lines = [x for x in out.splitlines() if x.startswith("QH-SEMANTIC ")]
    if not lines:
        return ["the Quest Helper check printed no result"]
    n = {k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", lines[-1])}
    bad = [f"{c}={n.get(c, 'missing')} (must be 0)" for c in QH_ZERO if n.get(c) != 0]
    if n.get("quests", 0) < QH_MIN_QUESTS:
        bad.append(f"only {n.get('quests', 0)} quests compared (need {QH_MIN_QUESTS})")
    if traces is not None and traces <= QH_MIN_TRACES:
        bad.append(f"only {traces} QH-TRACE lines (need more than {QH_MIN_TRACES})")
    return bad


def qh_findings(out):
    return [x.strip()[:300] for x in out.splitlines() if re.match(r"\s*(COORD-MISMATCH|MEANING-MISMATCH|END-STATE) ", x)]


def tasks(changed, has_tests):
    """Gradle tasks: the quest module always, so a run can never hold nothing, then each changed module's own."""
    mods = {affected_tests.module_of(c) or (os.path.dirname(c) if c.endswith("build.gradle.kts") else "") for c in changed}
    mods = sorted(m for m in mods if m and m != QUESTS and has_tests(m))
    return [":" + m.replace("/", ":") + ":integration" for m in [QUESTS, *mods]]


def reach(text, classes, strict=False):
    """How many of `classes` (qualified names) a comma-separated filter selects: strict = part of the class name in
    any case (as StrictQuestReportTest), else Gradle's --tests (on the qualified name, or the class name alone). A method
    may follow: `*PlaythroughTest.*a*` counts as every class before the dot."""
    pieces = [p.strip() for p in text.split(",") if p.strip()]
    if not pieces:
        return len(classes)  # both runners drop empty pieces, and no filter = everything
    if strict:
        return sum(any(p.lower() in c.split(".")[-1].lower() for p in pieces) for c in classes)
    for p in list(pieces):
        head, _, last = p.rpartition(".")
        if not re.search("[A-Z]", head if re.search(r"\s", p) else p):
            return len(classes)  # it names no class, so it matches method names: `*the*` is in most classes
        # `*.FooTest` ends in a class. With a class before the dot, or no capital after it, it ends in a method.
        if head and (re.search("[A-Z]", head) or not re.match(r"\W*[A-Z]", last)):
            pieces.append(head)
    # Gradle's * also runs on from the class into the method name: `*Test*a*` is most tests, so each * may end the class.
    pieces += [p[:i + 1] for p in list(pieces) for i, ch in enumerate(p) if ch == "*" and re.search("[A-Z]", p[:i])]
    return sum(any(fnmatch.fnmatchcase(n, p) for p in pieces for n in (c, c + ".m", c.split(".")[-1], c.split(".")[-1] + ".m"))
               for c in classes)


def scope_problems(tasks_text, tests, classes, strict=False):
    bad = [f"{t!r} is not <:module:path>:integration or :test" for t in tasks_text.split()
           if not re.fullmatch(r"(:[\w-]+)+:(integration|test)", t)]
    n = reach(tests, classes, strict) if tests else 0
    if n * 3 > len(classes):
        bad.append(f"the filter reaches {n} of {len(classes)} quest classes. Name fewer, or leave it empty: then base runs first")
    return bad


def unknown_modules(tasks_text, exists=os.path.isdir):
    """Gradle takes shortened project names: `:content:quest:integration` would be the whole quest module, unseen by base."""
    return [f"{t!r}: no such module; spell its name out" for t in tasks_text.split() if not exists(t.rpartition(":")[0].strip(":").replace(":", "/"))]


def results(task, root="."):
    """(class, test) of every test that ran in this Gradle task; a switched-off one did not."""
    module, _, kind = task.rpartition(":")
    folder = os.path.join(root, *module.strip(":").split(":"), "build", "test-results", kind)
    out = []
    for fn in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
        if fn.startswith("TEST-") and fn.endswith(".xml"):
            out += [(t.get("classname") or "", re.sub(r"\(.*\)$", "", t.get("name") or ""))
                    for t in ET.parse(os.path.join(folder, fn)).getroot().iter("testcase") if t.find("skipped") is None]
    return out


def found(pattern, cls, test):
    """Does Gradle's --tests pattern select this test? On the qualified name or the class name alone; only * is special."""
    rx = [re.compile(".*".join(map(re.escape, p.split("*")))) for p in (pattern, pattern.rpartition(".")[0])]
    names = {cls, cls.split("$")[0], cls.split(".")[-1], cls.split(".")[-1].split("$")[0]}
    if any(rx[0].fullmatch(x) for n in names for x in (n, f"{n}.{test}")):
        return True
    return test.startswith("[") and any(rx[1].fullmatch(n) for n in names)  # `[1] ...`: the report lost the test's own name


def ran_problems(tasks_text, tests, root="."):
    by_task = {t: results(t, root) for t in tasks_text.split()}
    every = [x for r in by_task.values() for x in r]
    print(f"FOCUSED-EVIDENCE testcases={len(every)} " + " ".join(f"{t}={len(r)}" for t, r in by_task.items()) + f" filter={tests!r}")
    bad = [f"{p!r} matched no test that ran: is it spelled right?" for p in (x.strip() for x in tests.split(","))
           if p and not any(found(p, *x) for x in every)]
    return bad + [f"no test ran in {t}: leave it out if nothing in it was meant" for t, r in by_task.items() if not r]


def quest_classes():
    return [f"{pkg}.{c}" for _, pkg, cls, _, _ in affected_tests.quest_test_classes() for c in cls if c.endswith("Test")]


def changed_files(base="origin/main"):
    return affected_tests.git("diff", "--name-only", f"{base}...HEAD").splitlines()


def left_out(changed, read=lambda c: open(PLAYTHROUGHS + c + ".kt", encoding="utf-8").read()):
    """The sweeps base leaves to the full run: all but those whose own file or named data file changed."""
    data = {os.path.basename(c) for c in changed if not c.endswith((".kt", ".kts"))}
    return [c for c in SLOW if PLAYTHROUGHS + c + ".kt" not in changed and not any(d in read(c) for d in data)]


def has_tests(module):
    return os.path.isdir(os.path.join(module, "src", "integration"))


def evidence_problems(rows, ran_modules, skipped=SLOW):
    """integ_evidence.py's rows (path, class, status, cases), judged only for modules that ran, sweeps aside."""
    return [f"{path}: {status}" for path, _, status, _ in rows
            if status in ("MISSING", "EMPTY") and path.split("/src/")[0] in ran_modules
            and os.path.basename(path)[:-3] not in skipped]


def count_xml(root):
    cases = traces = 0
    modules = set()
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                t = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read()
                cases += t.count("<testcase ")
                traces += t.count("QH-TRACE")
                rel = os.path.relpath(dp, root).replace(os.sep, "/")
                modules.add(rel.split("/build/")[0])
    return cases, traces, modules


def read_rows(path):
    return [x.rstrip("\n").split("\t") for x in open(path, encoding="utf-8")][1:]


def check_static():
    red = []
    r = subprocess.run([local_check.find_bash(), "tools/rail/questlints.sh"], capture_output=True, text=True, encoding="utf-8", errors="replace")
    print(r.stdout + r.stderr)
    ran = len(re.findall(r"^\[\d+\]", r.stdout, re.M))
    if r.returncode or ran < 8:
        red.append(f"questlints: exit {r.returncode}, {ran} checks ran")
    _, out = py("tools/quest-check/qh_semantic.py", "--out", ".data/integ/qh-static.tsv")
    bad = qh_problems(out)
    if bad:
        red.append("Quest Helper (static): " + ", ".join(bad) + "".join("\n    " + x for x in qh_findings(out)))
    return red


def check_xml(xml):
    red = []
    changed = changed_files()
    skipped, wanted = left_out(changed), tasks(changed, has_tests)
    cases, traces, modules = count_xml(xml)
    print(f"BASE-EVIDENCE testcases={cases} QH-TRACE={traces} modules={len(modules)}")
    missing = [t for t in wanted if t[1:].rsplit(":", 1)[0].replace(":", "/") not in modules]
    if cases < 1 or missing:
        return [f"{cases} test cases ran; no results from {missing}"]

    def tool(name, *args, gate=True):
        rc, out = py(*args)
        print(f"--- {name} [{rc}]")
        print("\n".join(out.splitlines()[-12:]))
        if gate and rc:
            red.append(f"{name}: exit {rc}")
        return out

    for line in open("tools/ci/report_inputs.tsv", encoding="utf-8"):
        f = line.rstrip("\n").split("\t")
        if line.strip() and not line.startswith("#") and f[1] not in skipped and not (os.path.exists(f[0]) and os.path.getsize(f[0])):
            red.append(f"missing report input {f[0]} ({f[1]})")
    tool("stage visibility", "tools/ci/stage_invisible.py", xml)
    tool("step visibility", "tools/ci/step_invisible.py", xml)
    tool("textshots", "tools/ci/textshots.py", xml, "--out", ".data/integ/textshots")
    out = tool("Quest Helper (walked)", "tools/quest-check/qh_semantic.py", "--trace", xml, "--out",
               ".data/integ/qh-semantic.tsv", gate=False)
    bad = qh_problems(out, traces)
    if bad:
        red.append("Quest Helper (walked): " + ", ".join(bad) + "".join("\n    " + x for x in qh_findings(out)))
    # quest_dod.py reads what these write; like in the full run, only its own ratchet is the gate.
    tool("integration report", "tools/ci/integ_summary.py")
    tool("quest check", "tools/quest-check/quest_check.py", gate=False)
    tool("transcripts", "tools/quest-check/transcript_diff.py", "--out", ".data/integ/transcript.tsv", gate=False)
    tool("full runner", "tools/ci/full_runner.py", "--trace", xml, "--out", ".data/integ/full-runner.tsv")
    tool("quest definition of done", "tools/ci/quest_dod.py")
    tool("test evidence (whole suite's list, judged below)", "tools/ci/integ_evidence.py", xml, "--out",
         ".data/integ/evidence.tsv", gate=False)
    red += ["no result from " + x for x in evidence_problems(read_rows(".data/integ/evidence.tsv"), modules, skipped)]
    return red


def main(argv):
    cmd = argv[0] if argv else ""
    if cmd == "exclude":
        print(",".join("*." + c for c in left_out(changed_files(*argv[1:2]))))
        return 0
    if cmd in ("focused", "strict") and len(argv) == (3 if cmd == "focused" else 2):
        classes = [c for c in quest_classes() if cmd == "focused" or c.endswith("PlaythroughTest")]
        bad = scope_problems(argv[1] if cmd == "focused" else "", argv[-1], classes, cmd == "strict")
        if cmd == "focused":
            bad += unknown_modules(argv[1])
        for x in bad:
            print("::error::" + x, file=sys.stderr)
        if cmd == "focused" and not bad:
            print("game=" + ("false" if argv[1].split() and all(t.endswith(":test") for t in argv[1].split()) else "true"))
        return 1 if bad else 0
    if cmd == "ran" and len(argv) == 3:
        bad = ran_problems(argv[1], argv[2])
        for x in bad:
            print("::error::" + x)
        return 1 if bad else 0
    if cmd == "tasks":
        changed = changed_files(*argv[1:2])
        print(" ".join(tasks(changed, has_tests)))
        return 0
    if cmd == "static":
        red = check_static()
    elif cmd == "xml" and len(argv) == 2:
        red = check_xml(argv[1])
    else:
        print(__doc__)
        return 2
    for x in red:
        print("::error::" + x.split("\n")[0])
        print("RED " + x)
    print(f"BASE {cmd}: {'RED' if red else 'green'}")
    return 1 if red else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
