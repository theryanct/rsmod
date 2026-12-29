#!/usr/bin/env python3
"""The wide base of the trust pyramid (2026-12-18): what must be green before any full run starts.
Called by .github/workflows/base.yml. It only calls checks that exist already; the full run keeps all of
its own. Written after a full suite went red on something a six-second static check already knew.

  static          tools/rail/questlints.sh, then the Quest Helper check on the sources alone (no tests).
  tasks [base]    the in-game test tasks to run: the quest module, plus every other changed module's own.
  exclude [base]  INTEG_EXCLUDE for that run: the slow sweeps, which only the full run does. A sweep whose own
                  file, or a data file it names, changed is not excluded.
  xml <dir>       the full run's report-job checks on that run's results (JUnit XML also at module paths).
  picked <dir>    after a run of the tests affected_tests.py picked: did exactly those run, and the same report checks.
  focused <tasks> <tests>   may this focused run go without base? Prints game=true|false (false = unit tests only).
  ran <tasks> <tests> [dir] after a focused run: did every pattern find a test that ran, and every module run one? With dir:
                            the results under dir (the parts of a split run, together).
  ran-part <tasks> <tests>  one part of a split run: did every pattern of this part find a test that ran (the modules are
                            judged with all parts together, by `ran ... dir`).
  split <tasks> <tests>     how focused-integ.yml runs this: one machine, or two when the in-game tests come to over
                            SPLIT_SECONDS by test_times.tsv (x SLOW_RUNNER, UNKNOWN_SECONDS for a class without a time).
                            Prints parts=<json [{"n", "tests"}]> and count=<n>; every pattern in exactly one part, and
                            patterns that can select one class in the same part.
  merge-parts <src> <dst> <count> <attempt>   a split run's merge: each part's artifact folder under src into dst, one
                            report per path; malformed XML is red, a report two parts wrote is counted once and red if
                            either copy is or the copies disagree on what ran; parts 1..count exactly, each from its
                            newest attempt up to this one. Exit 1 when red, 0 when green.
  boot-static               focused-integ.yml's boot-static job: every build-free step of Batch boot's boot job (local_check.py,
                            whole), then FOCUSED-BOOT-STATIC ran/planned; red if any step is red or did not run.
  strict <filter>           the same as focused for a filtered strict run. Names that reach over a third of the quest classes
                            would be a full run without base: refused.
Exit 1 on any red check, on no tests, and on no quests compared.
"""
import fnmatch
import math
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import affected_tests  # noqa: E402
import local_check  # noqa: E402
import verify_logic  # noqa: E402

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


def qh_problems(out, traces=None, minimum=QH_MIN_TRACES):
    """What is wrong in qh_semantic.py's output; [] = fine. traces=None: a static run, no trace minimum."""
    lines = [x for x in out.splitlines() if x.startswith("QH-SEMANTIC ")]
    if not lines:
        return ["the Quest Helper check printed no result"]
    n = {k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", lines[-1])}
    bad = [f"{c}={n.get(c, 'missing')} (must be 0)" for c in QH_ZERO if n.get(c) != 0]
    if n.get("quests", 0) < QH_MIN_QUESTS:
        bad.append(f"only {n.get('quests', 0)} quests compared (need {QH_MIN_QUESTS})")
    if traces is not None and traces <= minimum:
        bad.append(f"only {traces} QH-TRACE lines (need more than {minimum})")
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


STRICT_PACKAGE = "org.rsmod.content.quests.playthrough"


def scope_problems(tasks_text, tests, classes, strict=False):
    bad = [f"{t!r} is not <:module:path>:integration or :test" for t in tasks_text.split()
           if not re.fullmatch(r"(:[\w-]+)+:(integration|test)", t)]
    if strict:
        # StrictQuestReportTest.playthroughTestClasses scans this package only, not playthrough/spec/ (#1462):
        # a filter naming only a spec/ class runs every shard green and then the gate finds no rows.
        sub = [c for c in classes if c.rpartition(".")[0].startswith(STRICT_PACKAGE + ".")]
        classes = [c for c in classes if c not in sub]
        if tests and reach(tests, classes, strict) == 0 and reach(tests, sub, strict) > 0:
            bad.append(f"the filter {tests!r} names only playthrough classes the strict run never plays: {STRICT_PACKAGE}'s"
                       f" subpackages, such as spec/, are not scanned")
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


def switched_off_idle(task, root="."):
    """Classes of verify_logic.SWITCHED_OFF (the one list verify judges by) that this task's results hold with nothing
    run: each testcase skipped, as such a class is in CI. -> qualified class names."""
    module, _, kind = task.rpartition(":")
    folder = os.path.join(root, *module.strip(":").split(":"), "build", "test-results", kind)
    out = set()
    for fn in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
        if fn.startswith("TEST-") and fn.endswith(".xml"):
            cases = list(ET.parse(os.path.join(folder, fn)).getroot().iter("testcase"))
            for c in {t.get("classname") or "" for t in cases}:
                mine = [t for t in cases if (t.get("classname") or "") == c]
                if c.split(".")[-1] in verify_logic.SWITCHED_OFF and all(t.find("skipped") is not None for t in mine):
                    out.add(c)
    return out


def ran_problems(tasks_text, tests, root=".", modules=True):
    by_task = {t: results(t, root) for t in tasks_text.split()}
    every = [x for r in by_task.values() for x in r]
    idle = {c for t in tasks_text.split() for c in switched_off_idle(t, root)}
    print(f"FOCUSED-EVIDENCE testcases={len(every)} " + " ".join(f"{t}={len(r)}" for t, r in by_task.items()) + f" filter={tests!r}")
    # A pattern for a switched-off class (verify excuses it when it is in the XML with nothing run) is not "no test ran".
    bad = [f"{p!r} matched no test that ran: is it spelled right?" for p in (x.strip() for x in tests.split(","))
           if p and not any(found(p, *x) for x in every) and not any(found(p, c, "-") for c in idle)]
    if not modules:  # one part of a split run: the modules are judged with all parts together
        return bad
    return bad + [f"no test ran in {t}: leave it out if nothing in it was meant" for t, r in by_task.items() if not r]


SPLIT_SECONDS = 300  # 12-23 (release-10min): over 5 minutes of in-game tests, two machines
SLOW_RUNNER = 1.3  # a slow runner took x1.7-1.9 of a fast one on the same classes (Weiss 51320747694 vs 51321374123)
UNKNOWN_SECONDS = 12  # a class test_times.tsv has no time for yet


def test_times(path=None):
    """{class simple name: seconds} of tools/ci/test_times.tsv (the slowest, when two modules share a name)."""
    out = {}
    for line in open(path or os.path.join(os.path.dirname(os.path.abspath(__file__)), "test_times.tsv"), encoding="utf-8"):
        cells = line.rstrip("\n").split("\t")
        if line.startswith("#") or len(cells) < 3:
            continue
        try:
            s = float(cells[2])
        except ValueError:
            continue
        name = cells[1].rsplit(".", 1)[-1]
        out[name] = max(out.get(name, 0.0), s)
    return out


CLASS_PATTERN = re.compile(r"\*([A-Za-z_$][\w$]*)\*?|(?:[a-z_][\w]*\.)+([A-Z_$][\w$]*)")


def pattern_seconds(pattern, times):
    """One class's pattern: `*Name` (what the selection writes), `*Name*` or `pkg.Name`: that class's time x SLOW_RUNNER.
    Anything else (a method, a wildcard inside, a bare name), or a class without a time: UNKNOWN_SECONDS.
    12-23: the selection's `*Name` used to count 12 s each, so a focused run was dealt by count (part 4/4 took 11.2 min
    against 5.6-7.0: InterruptionTest and DialogueTreeWalkTest in one part)."""
    m = CLASS_PATTERN.fullmatch(pattern.strip())
    name = m and (m.group(1) or m.group(2))
    return times[name] * SLOW_RUNNER if name and name in times else UNKNOWN_SECONDS


MAX_PARTS = 4  # 12-23 (sub-10): each machine pays ~3-4 min fixed (setup, compile, configuration, install) before tests


def part_count(seconds, patterns):
    """Machines for a run of `seconds` of in-game tests: one per SPLIT_SECONDS started (600.4 s is three), at most
    MAX_PARTS, never more than patterns (a part with no pattern would run its whole module)."""
    return max(1, min(MAX_PARTS, patterns, math.ceil(seconds / SPLIT_SECONDS)))


def pattern_rx(pattern):
    """Gradle's --tests pattern as a regex over a class name (only * is special)."""
    return re.compile(".*".join(map(re.escape, pattern.strip().split("*"))))


def selects(pats, names=()):
    """{pattern: the candidate class names it selects, or None = can't tell}. The candidates: every name the run knows
    (test_times.tsv) and each pattern's own text with its stars taken out, whole and as its last dotted part."""
    cands = set(names)
    for x in pats:
        bare = x.strip().replace("*", "")
        cands |= {bare, bare.rsplit(".", 1)[-1]}
    out = {}
    for x in pats:
        m = CLASS_PATTERN.fullmatch(x.strip())
        # A lower-case name (`*shouldWalk`) is no class: Gradle matches it against method names of any class (12-24 review)
        if m and (m.group(1) or m.group(2))[0].isupper():
            rx = pattern_rx(x)
            out[x] = {c for c in cands if rx.fullmatch(c)}
        else:
            out[x] = None
    return out


def overlaps(p, q, names=(), sel=None):
    """Can one test class be selected by both patterns? `*GatedTransportsTest` and `*QuestGatedTransportsTest` both select
    QuestGatedTransportsTest (run 51518701506). Fail-closed: a pattern that is not a plain `*Name`, `*Name*` or
    `pkg.Name` (a method, a star inside) overlaps every other pattern."""
    sel = sel or selects([p, q], names)
    if sel[p] is None or sel[q] is None:
        return True
    return bool(sel[p] & sel[q])


def overlap_groups(pats, names=()):
    """The patterns in groups: two that can select one class are in one group (and so in one part)."""
    sel = selects(pats, names)
    group = {x: i for i, x in enumerate(pats)}
    for i, p in enumerate(pats):
        for q in pats[i + 1:]:
            if group[p] != group[q] and overlaps(p, q, names, sel):
                old, new = group[q], group[p]
                for x in pats:
                    if group[x] == old:
                        group[x] = new
    out = {}
    for x in pats:
        out.setdefault(group[x], []).append(x)
    return list(out.values())


def split_parts(tasks_text, tests, times):
    """The --tests patterns of each machine: one part (all of them), or part_count parts of about equal time (the longest
    first, each to the part with least so far, then the one with fewest patterns) when the run is in game, has two
    patterns or more and comes to over SPLIT_SECONDS. Every pattern is in exactly one part, in its given order. Patterns
    that can select one class stay in one part (overlap_groups): split, one class ran on two machines and the merge's
    one folder kept the shorter report over the longer one (run 51518701506, 12-24)."""
    # A pattern given twice counts once (12-23 review): else one part could get nothing and run its whole module.
    pats = list(dict.fromkeys(x.strip() for x in tests.split(",") if x.strip()))
    ingame = any(x.endswith(":integration") for x in tasks_text.split())
    secs = {x: pattern_seconds(x, times) for x in pats}
    if not ingame or len(pats) < 2 or sum(secs.values()) <= SPLIT_SECONDS:
        return [tests]
    groups = overlap_groups(pats, times)
    n = part_count(sum(secs.values()), len(groups))
    if n == 1:  # one group: the input as given, like any one-part run (spaces, a trailing comma and a repeat kept)
        return [tests]
    load, count, part = [0.0] * n, [0] * n, {}
    gsecs = [sum(secs[x] for x in g) for g in groups]
    for gi in sorted(range(len(groups)), key=lambda i: (-gsecs[i], pats.index(groups[i][0]))):
        # fewest patterns breaks a tie: zero-time classes would otherwise all land on one part and leave another empty
        k = min(range(n), key=lambda i: (load[i], count[i], i))
        load[k], count[k] = load[k] + gsecs[gi], count[k] + len(groups[gi])
        for x in groups[gi]:
            part[x] = k
    return [",".join(x for x in pats if part[x] == k) for k in range(n)]


def parts_problems(tests, parts, names=()):
    """Why a split is wrong (empty = right): more than MAX_PARTS, an empty part, a pattern in two parts or in none, one
    that no input named, or two patterns in different parts that can select one class (overlaps). A one-part run must be
    the patterns exactly as given."""
    cross = []
    if len(parts) > 1:
        where = {x.strip(): i for i, p in enumerate(parts, 1) for x in p.split(",") if x.strip()}
        pats = list(where)
        sel = selects(pats, names)
        for i, p in enumerate(pats):
            for q in pats[i + 1:]:
                if where[p] != where[q] and overlaps(p, q, names, sel):
                    cross.append(f"{p} (part {where[p]}) and {q} (part {where[q]}) can select one class: one class on two machines")
    return cross + _parts_shape(tests, parts)


PART_DIR_RX = re.compile(r"focused-part-xml-[0-9a-f]{40}-(\d+)-(\d+)")


def pick_parts(names, count, attempt):
    """([folder per part 1..count], problems): each part's artifact from the newest attempt up to this one. A rerun of
    the merge alone, or of failed parts only, finds the parts that did not run again under an earlier attempt's name
    (job 159221928003 found 0 of 3 when it asked only its own attempt)."""
    best = {}
    for d in names:
        m = PART_DIR_RX.fullmatch(d)
        if not m:
            return [], [f"{d}: not a focused-part-xml-<sha>-<attempt>-<part> folder"]
        a, n = int(m.group(1)), int(m.group(2))
        if a <= attempt and (n not in best or a > best[n][0]):
            best[n] = (a, d)
    want = list(range(1, count + 1))
    bad = [f"part {n}: no results in attempts 1-{attempt}" for n in want if n not in best]
    bad += [f"part {n}: results, but the run has {count} parts" for n in sorted(best) if n not in want]
    return [best[n][1] for n in want if n in best], bad


def merge_parts(src, dst, count, attempt):
    """focused-integ.yml's merge (12-24, run 51518701506): each part's artifact in its own folder under [src], merged into
    [dst] with one report per file path. Downloading every part into ONE folder let a shorter copy of a report land on a
    longer one and leave its tail. Here every copy is read on its own first: a copy that is not well-formed XML is red;
    the same report from two parts (one class on two machines) is counted once, and each copy must be green: a red copy
    is red, and it is the copy kept; copies that disagree on what ran are red. Exactly parts 1..count, each from its
    newest attempt up to [attempt] (pick_parts). -> (problems, lines)"""
    import shutil
    if os.path.exists(dst) and os.listdir(dst):
        return [f"{dst} is not empty: the merge writes a fresh folder"], []
    copies, lines = {}, []
    parts = sorted(d for d in os.listdir(src) if os.path.isdir(os.path.join(src, d))) if os.path.isdir(src) else []
    parts, bad = pick_parts(parts, count, attempt)
    if bad:
        return bad, []
    lines.append("FOCUSED-PARTS " + " ".join(f"{i}={d.rsplit('-', 2)[1]}" for i, d in enumerate(parts, 1)) + f" (attempt per part, this is {attempt})")
    for part in parts:
        base = os.path.join(src, part)
        for dirpath, _dirs, files in os.walk(base):
            for fn in sorted(files):
                if not (fn.startswith("TEST-") and fn.endswith(".xml")):
                    continue
                path = os.path.join(dirpath, fn)
                rel = os.path.relpath(path, base).replace(os.sep, "/")
                try:
                    root = ET.parse(path).getroot()
                except ET.ParseError as e:
                    bad.append(f"{part}/{rel}: not well-formed XML ({e})")
                    continue
                cases = list(root.iter("testcase"))
                red = any(t.find("failure") is not None or t.find("error") is not None for t in cases)
                # what the copy says ran: each test by class and name, and whether it was skipped
                said = sorted((t.get("classname") or "", t.get("name") or "", t.find("skipped") is not None) for t in cases)
                copies.setdefault(rel, []).append((part, path, red, said))
    for rel, cs in sorted(copies.items()):
        if len(cs) > 1:
            reds = [c[0] for c in cs if c[2]]
            lines.append(f"FOCUSED-DUP {rel} parts={','.join(c[0] for c in cs)} tests={','.join(str(len(c[3])) for c in cs)} "
                         f"red={','.join(reds) or 'none'} (counted once)")
            if reds:
                bad.append(f"{rel}: red in {', '.join(reds)} (the same class ran in {len(cs)} parts; a red copy is red)")
            if len({tuple(c[3]) for c in cs}) > 1:  # 12-24 review: which copy is kept must never decide what ran
                bad.append(f"{rel}: the copies disagree on what ran ("
                           + "; ".join(f"{c[0]}: {len(c[3])} tests, {sum(s for _c, _n, s in c[3])} skipped" for c in cs)
                           + "): the same class in two parts must report the same tests")
        keep = next((c for c in cs if c[2]), cs[0])
        out = os.path.join(dst, *rel.split("/"))
        os.makedirs(os.path.dirname(out), exist_ok=True)
        shutil.copyfile(keep[1], out)
    lines.append(f"FOCUSED-MERGE parts={len(parts)} reports={len(copies)} copies={sum(map(len, copies.values()))} "
                 f"dups={sum(len(c) > 1 for c in copies.values())} bad={len(bad)}")
    return bad, lines


def _parts_shape(tests, parts):
    pats = list(dict.fromkeys(x.strip() for x in tests.split(",") if x.strip()))
    if len(parts) == 1:
        return [] if parts[0] == tests else [f"one part, but not the patterns as given: {parts[0]!r}"]
    bad = [f"{len(parts)} parts, more than {MAX_PARTS}"] if len(parts) > MAX_PARTS else []
    seen = {}
    for i, p in enumerate(parts, 1):
        got = [x for x in p.split(",") if x.strip()]
        if not got:
            bad.append(f"part {i} is empty (it would run its whole module)")
        for x in got:
            seen.setdefault(x, []).append(i)
    bad += [f"{x} in parts {v}" for x, v in seen.items() if len(v) > 1]
    bad += [f"{x} in no part" for x in pats if x not in seen]
    bad += [f"{x} in part {seen[x]} but not asked for" for x in seen if x not in pats]
    return bad


def boot_static_problems(plan_text, run_text, rc):
    """focused-integ.yml's boot-static job: local_check.py --list planned N run steps; the real run must have run all N,
    none red, none scoped away, nothing unclassified, and exited 0. A step skipped without a word is red."""
    planned = len(re.findall(r"^LOCAL-CHECK-PLAN run ", plan_text, re.M))
    last = re.findall(r"^LOCAL-CHECK steps=(\d+) ran=(\d+) red=(\d+) skipped=(\d+) scoped=(\d+) unclassified=(\d+)", run_text, re.M)
    if not last:
        return planned, 0, ["boot static steps: local_check.py printed no summary line"]
    _, ran, red, _, scoped, uncl = map(int, last[-1])
    bad = []
    if planned < 1:
        bad.append("boot static steps: local_check.py --list planned no step")
    if ran != planned:
        bad.append(f"boot static steps: {ran} ran, {planned} planned")
    if red or scoped or uncl:
        bad.append(f"boot static steps: red={red} scoped={scoped} unclassified={uncl}")
    if rc and not bad:
        bad.append(f"boot static steps: local_check.py exit {rc}")
    return planned, ran, bad


def boot_static():
    """-> exit code. Runs the boot job's static steps whole (never --changed) and checks the count."""
    plan = subprocess.run([sys.executable, "-I", "tools/ci/local_check.py", "--list"], capture_output=True, text=True)
    # Streamed line by line, so a job stopped at its timeout still shows the step that hung.
    lines = []
    with subprocess.Popen([sys.executable, "-I", "-u", "tools/ci/local_check.py"], stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True) as p:
        for line in p.stdout:
            print(line, end="", flush=True)
            lines.append(line)
    planned, ran, bad = boot_static_problems(plan.stdout, "".join(lines), p.returncode)
    for x in bad:
        print("::error::" + x)
    print(f"FOCUSED-BOOT-STATIC {ran}/{planned} {'RED' if bad else 'green'}")
    return 1 if bad else 0


def quest_classes():
    return [f"{pkg}.{c}" for _, pkg, cls, _, _ in affected_tests.quest_test_classes() for c in cls if c.endswith("Test")]


def changed_files(base="origin/main"):
    return affected_tests.git("diff", "--name-only", f"{base}...HEAD").splitlines()


MUST_PICK = os.path.join(os.path.dirname(os.path.abspath(__file__)), "must_pick.tsv")
CLASS_RX = re.compile(r"(?:[a-z][a-z0-9_]*\.)+[A-Z][A-Za-z0-9_]*")
QUEST_TASK = ":content:quests:integration"


def must_changed(base="origin/main"):
    """The changed files for must_pick.tsv, renames as delete + add (a renamed file still meets its row by its old path).
    Raises when git can't tell (no repository, no base ref)."""
    return affected_tests.git("diff", "--no-renames", "--name-only", f"{base}...HEAD").splitlines()


def must_rows(text):
    """([(path, class, why)], problems) of must_pick.tsv's text: three tab cells, a path, a class with its package, a
    reason. A row it can't read is a problem, never skipped."""
    rows, bad = [], []
    for i, x in enumerate(text.splitlines(), 1):
        if not x.strip() or x.startswith("#"):
            continue
        c = x.split("\t")
        if len(c) != 3 or not c[0].strip() or c[0] != c[0].strip() or not CLASS_RX.fullmatch(c[1]) or not c[2].strip():
            bad.append(f"must_pick.tsv line {i}: not <path> TAB <package.Class> TAB <why>: {x[:120]!r}")
        else:
            rows.append(tuple(c))
    return rows, bad


def test_task(cls, root="."):
    """The Gradle task that runs [cls]: its one source file under <module>/src/integration or src/test, or None."""
    rel = cls.replace(".", "/") + ".kt"
    hits = []
    for top in PROJECT_ROOTS:
        for d, subs, files in os.walk(os.path.join(root, top)):
            subs[:] = [s for s in subs if s not in ("build", ".gradle", "node_modules")]
            for kind, task in (("integration", "integration"), ("test", "test")):
                tail = os.path.join("src", kind, "kotlin")
                if d.replace("\\", "/").endswith("/" + tail.replace("\\", "/")) and os.path.isfile(os.path.join(d, rel)):
                    module = os.path.relpath(d, root).replace("\\", "/")[: -len("/src/" + kind + "/kotlin")]
                    hits.append(":" + module.replace("/", ":") + ":" + task)
    return hits[0] if len(hits) == 1 else None


def must_add(tasks_text, tests, changed, rows, task_of):
    """(tasks, tests, notes, problems): what the focused run runs once must_pick.tsv's rows for the changed files are in.
    It only ADDS: a missing module's task joins the tasks; with --tests patterns, the class joins them (with none, the
    added module runs whole). Every module and pattern given stays. A class no task can be found for, or the whole quest
    module added to a run without patterns (that is a full run, which needs base), is a problem."""
    tasks = tasks_text.split()
    pats = [x.strip() for x in tests.split(",") if x.strip()]
    given = (list(tasks), list(pats))
    notes, bad = [], []
    for path, cls, why in rows:
        hit = [c for c in changed if c == path or (path.endswith("/") and c.startswith(path))]
        if not hit:
            continue
        task = task_of(cls)
        if task is None:
            bad.append(f"must_pick.tsv: {cls}: no one test source of that name under {', '.join(PROJECT_ROOTS)}")
            continue
        added = []
        if task not in tasks:
            if not pats and task == QUEST_TASK:
                bad.append(f"must_pick.tsv: {cls} would add the whole quest module to a run without patterns (a full run)")
                continue
            tasks.append(task)
            added.append(f"task {task}")
        if pats and cls not in pats:
            pats.append(cls)
            added.append(f"tests {cls}")
        if added:
            notes.append(f"MUST-PICK added {' and '.join(added)}: {hit[0]} changed ({why})")
    return (tasks_text if tasks == given[0] else " ".join(tasks),
            tests if pats == given[1] else ",".join(pats), notes, bad)


def left_out(changed, read=lambda c: open(PLAYTHROUGHS + c + ".kt", encoding="utf-8").read()):
    """The sweeps base leaves to the full run: all but those whose own file or named data file changed."""
    data = {os.path.basename(c) for c in changed if not c.endswith((".kt", ".kts"))}
    return [c for c in SLOW if PLAYTHROUGHS + c + ".kt" not in changed and not any(d in read(c) for d in data)]


PROJECT_ROOTS = ("api", "content", "engine", "server")
# A project reference and the call around it: api(projects.a.b), implementation(project(":a:b")), or project(":content") in a
# helper (server/shared takes every plugin), which counts as an ordinary (implementation) edge.
REF_RX = re.compile(r"""(?:\b(\w+)\(\s*)?(?:\bprojects((?:\.[A-Za-z0-9]+)+)|\bproject\(\s*"(:[^"]+)"\s*\))""")


def accessor(module):
    """api/combat/combat-scripts -> api.combat.combatScripts (Gradle's type-safe project accessor)."""
    return ".".join(re.sub(r"[-_]([a-z0-9])", lambda m: m.group(1).upper(), s) for s in module.split("/"))


def module_graph(builds, ingame=()):
    """builds: {module dir: its build.gradle.kts text}; ingame: the modules with in-game tests, which the convention
    (build-logic integration-test-suite) gives api/testing. -> {module: {(dependency, passed on)}}: passed on = an api(...)
    edge, which Gradle hands to whoever uses the module; or None when a reference names no known module (then nobody can
    say who depends on what, and every test set is compiled). A reference to a group (`project(":content")`) means every
    module under it."""
    by_acc = {accessor(m): m for m in builds}
    graph = {}
    for m, text in builds.items():
        deps = {("api/testing", False)} if m in ingame and "api/testing" in builds else set()
        for kind, acc, path in REF_RX.findall(text):
            if acc:
                if acc[1:] not in by_acc:
                    return None
                targets = {by_acc[acc[1:]]}
            else:
                d = path[1:].replace(":", "/")
                targets = ({d} if d in builds else set()) | {x for x in builds if x.startswith(d + "/")}
                if not targets:
                    return None
            deps |= {(x, kind == "api") for x in targets if x != m}
        graph[m] = deps
    return graph


def dependents(graph, modules):
    """The modules whose tests compile against one of these: the modules themselves, those that pass one on through a
    chain of api(...) edges, and every module that uses any of those directly. Gradle's compile classpath holds a
    module's own dependencies and what they pass on with api(...), not what they keep to themselves (implementation)."""
    passed, users = {}, {}
    for m, deps in graph.items():
        for d, is_api in deps:
            users.setdefault(d, set()).add(m)
            if is_api:
                passed.setdefault(d, set()).add(m)
    seen, todo = set(modules), list(modules)
    while todo:
        for u in passed.get(todo.pop(), ()):
            if u not in seen:
                seen.add(u)
                todo.append(u)
    return seen | {u for s in seen for u in users.get(s, ())}


def read_builds(root="."):
    builds = {}
    for top in PROJECT_ROOTS:
        for dp, dns, fns in os.walk(os.path.join(root, top)):
            dns[:] = [d for d in dns if d not in ("build", "src", ".gradle")]
            if "build.gradle.kts" in fns:
                m = os.path.relpath(dp, root).replace(os.sep, "/")
                with open(os.path.join(dp, "build.gradle.kts"), encoding="utf-8") as f:
                    builds[m] = f.read()
    return builds


def compile_tasks(changed, isdir=os.path.isdir, graph=None):
    """Gradle tasks that compile every test source set (unit and in-game) of each module the change touches and of every
    module that depends on one of them. The focused run, and so the ticket, runs them: a test that no longer compiles is
    red before the release run (boss release 50691325937 broke on src/test of content/quests, which the in-game tests
    alone never compile; an api change breaks the tests of the modules that use it). graph: module_graph(); None when it
    can't be read: then every test set of every module."""
    touched = {affected_tests.module_of(p) for p in changed} - {None}
    if not touched:
        return []
    if graph is None:
        return ["integrationClasses", "testClasses"]
    out = set()
    for m in dependents(graph, touched):
        gp = ":" + m.replace("/", ":")
        for src, task in (("test", "testClasses"), ("integration", "integrationClasses")):
            if isdir(os.path.join(m, "src", src)):
                out.add(f"{gp}:{task}")
    return sorted(out)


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


def red_lints(text):
    """questlints.sh's output -> one text per red lint: its name and everything it said, on the first line the first of it."""
    out = []
    for m in re.finditer(r"^\[[1-9]\d*\] ([^\n]*)\n((?:    [^\n]*(?:\n|\Z))*)", text + "\n", re.M):
        said = [x.strip() for x in m.group(2).splitlines()]
        name = m.group(1).split(":")[0]
        out.append(f"{name}: " + "\n    ".join(said) if said else m.group(1))
    return out


def check_static():
    red = []
    r = subprocess.run([local_check.find_bash(), "tools/rail/questlints.sh"], capture_output=True, text=True, encoding="utf-8", errors="replace")
    print(r.stdout + r.stderr)
    ran = len(re.findall(r"^\[\d+\]", r.stdout, re.M))
    red += red_lints(r.stdout)
    if ran < 8 or r.returncode and not red:
        red.append(f"questlints: exit {r.returncode}, {ran} checks ran")
    _, out = py("tools/quest-check/qh_semantic.py", "--out", ".data/integ/qh-static.tsv")
    bad = qh_problems(out)
    if bad:
        red.append("Quest Helper (static): " + ", ".join(bad) + "".join("\n    " + x for x in qh_findings(out)))
    return red


def picked_problems(picks, rows, traced):
    """picks: {(module, class)} chosen; rows: {(module, class): (cases, skipped, traces)} of the results; traced: the classes
    that left traces in the last measured full run. -> (problems, classes whose every case is switched off). Such a class did
    not run: red, unless verify_logic.py lists it with its reason, and then something else must have run."""
    bad = [f"{c} ({m}) was picked but left no result" for m, c in sorted(picks - set(rows))]
    bad += [f"{c} ({m}) ran but was not picked" for m, c in sorted(set(rows) - picks)]
    both = sorted(picks & set(rows))
    bad += [f"{c} ({m}) ran 0 tests" for m, c in both if not rows[m, c][0]]
    off = [(m, c) for m, c in both if rows[m, c][0] and rows[m, c][0] == rows[m, c][1]]
    bad += [f"{c} ({m}): all its tests are switched off, and it is not in verify_logic.py's SWITCHED_OFF" for m, c in off
            if c.split(".")[-1] not in verify_logic.SWITCHED_OFF]
    if off and len(off) == len(both):
        bad.append("no picked test ran: all of them are switched off")
    bad += [f"{c} ({m}) left no QH-TRACE line, and in a full run it does" for m, c in both
            if (m, c) in traced and not rows[m, c][2] and (m, c) not in off]
    return bad, [c for _, c in off]


def result_rows(root):
    """{(module, class): (cases, skipped, traces)}; nested classes count for their outer class."""
    out = {}
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                with open(os.path.join(dp, fn), encoding="utf-8", errors="replace") as f:
                    t = f.read()
                key = (os.path.relpath(dp, root).replace(os.sep, "/").split("/build/")[0], fn[5:-4].split("$")[0])
                n = (t.count("<testcase "), len(re.findall(r"<skipped\b", t)), t.count("QH-TRACE"))
                out[key] = tuple(a + b for a, b in zip(out.get(key, (0, 0, 0)), n))
    return out


def times_table():
    """{(module, class): (traces, {quests it plays in full})} of test_times.tsv."""
    out = {}
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "test_times.tsv"), encoding="utf-8") as f:
        for line in f:
            if line.strip() and not line.startswith("#"):
                m, c, _, traces, full = line.rstrip("\n").split("\t")
                out[m, c] = (int(traces), {q for q in full.split(",") if q})
    return out


def judged_quests(picks, table, changed):
    """The quests this set of tests must play from start to finish: those a picked class plays in a full run, and every
    changed quest that no class played when the table was measured (a new one)."""
    known = set().union(*(q for _, q in table.values()))
    src = affected_tests.QUESTS_MAIN
    touched = {c[len(src):].split("/")[0] for c in changed if c.startswith(src) and "/" in c[len(src):]} - {"framework"}
    return set().union(*(table[p][1] for p in picks if p in table)) | (touched - known)


def check_picked(xml):
    with open(".data/ci/selection.tsv", encoding="utf-8") as f:
        picks = {tuple(x.rstrip("\n").split("\t")[:2]) for x in list(f)[1:]}
    if not picks:
        return ["the list of picked tests is empty"]
    rows, table = result_rows(xml), times_table()
    traced = {k for k, (n, _) in table.items() if n}
    red, off = picked_problems(picks, rows, traced)
    print(f"PICKED picked={len(picks)} ran={len(rows)} testcases={sum(r[0] for r in rows.values())} QH-TRACE={sum(r[2] for r in rows.values())}")
    for m, c in sorted(picks):
        n = rows.get((m, c), (0, 0, 0))
        print(f"  {c.split('.')[-1]} ({m}): {n[0]} tests" + (f", {n[1]} switched off" if n[1] else ""))
    if off:
        print("  switched off, so nothing of them ran: " + ", ".join(
            f"{c.split('.')[-1]} ({verify_logic.SWITCHED_OFF.get(c.split('.')[-1], 'not listed')})" for c in off))
    names = {c.split(".")[-1] for _, c in picks}
    only = judged_quests(picks, table, changed_files())
    minimum = 0 if picks & traced else -1
    return red + report_checks(xml, lambda writer: writer in names, sum(r[2] for r in rows.values()), minimum, sorted(only))


def check_xml(xml):
    red = []
    changed = changed_files()
    skipped, wanted = left_out(changed), tasks(changed, has_tests)
    cases, traces, modules = count_xml(xml)
    print(f"BASE-EVIDENCE testcases={cases} QH-TRACE={traces} modules={len(modules)}")
    missing = [t for t in wanted if t[1:].rsplit(":", 1)[0].replace(":", "/") not in modules]
    if cases < 1 or missing:
        return [f"{cases} test cases ran; no results from {missing}"]
    red += report_checks(xml, lambda writer: writer not in skipped, traces)
    return red + ["no result from " + x for x in evidence_problems(read_rows(".data/integ/evidence.tsv"), modules, skipped)]


def report_checks(xml, expected, traces, minimum=QH_MIN_TRACES, only=None):
    """The full run's report-job checks on part of its results. expected(writer class): did that test have to run?
    only: the quests whose whole playthrough ran (None: all of them)."""
    red = []

    def tool(name, *args, gate=True):
        rc, out = py(*args)
        print(f"--- {name} [{rc}]")
        print("\n".join(out.splitlines()[-12:]))
        if gate and rc:
            red.append(f"{name}: exit {rc}")
        return out

    for line in open("tools/ci/report_inputs.tsv", encoding="utf-8"):
        f = line.rstrip("\n").split("\t")
        if line.strip() and not line.startswith("#") and expected(f[1]) and not (os.path.exists(f[0]) and os.path.getsize(f[0])):
            red.append(f"missing report input {f[0]} ({f[1]})")
    tool("stage visibility", "tools/ci/stage_invisible.py", xml)
    tool("step visibility", "tools/ci/step_invisible.py", xml)
    tool("textshots", "tools/ci/textshots.py", xml, "--out", ".data/integ/textshots")
    out = tool("Quest Helper (walked)", "tools/quest-check/qh_semantic.py", "--trace", xml, "--out",
               ".data/integ/qh-semantic.tsv", gate=False)
    bad = qh_problems(out, traces, minimum)
    if bad:
        red.append("Quest Helper (walked): " + ", ".join(bad) + "".join("\n    " + x for x in qh_findings(out)))
    # quest_dod.py reads what these write; like in the full run, only its own ratchet is the gate.
    tool("integration report", "tools/ci/integ_summary.py")
    tool("quest check", "tools/quest-check/quest_check.py", gate=False)
    tool("transcripts", "tools/quest-check/transcript_diff.py", "--out", ".data/integ/transcript.tsv", gate=False)
    tool("full runner", "tools/ci/full_runner.py", "--trace", xml, "--out", ".data/integ/full-runner.tsv",
         *([] if only is None else ["--only", ",".join(only)]))
    tool("quest definition of done", "tools/ci/quest_dod.py")
    tool("test evidence (whole suite's list, judged below)", "tools/ci/integ_evidence.py", xml, "--out",
         ".data/integ/evidence.tsv", gate=False)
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
    if cmd == "split" and len(argv) == 3:
        import json
        # must_pick.tsv (run 51823390774): a changed file with a row adds its test. A diff or a list that can't be read
        # stops the run (fail closed), it is never skipped.
        # The step writes what this prints into $GITHUB_OUTPUT: a line break in an input could add a parts= or count= line.
        broken = [n for n, v in (("modules", argv[1]), ("tests", argv[2])) if "\r" in v or "\n" in v]
        if broken:
            print(f"::error::split: the {' and '.join(broken)} input holds a line break", file=sys.stderr)
            return 1
        try:
            changed = must_changed()
            with open(MUST_PICK, encoding="utf-8") as f:
                rows, bad_rows = must_rows(f.read())
        except (OSError, subprocess.CalledProcessError) as e:
            why = (e.stderr or "").strip()[-200:] if isinstance(e, subprocess.CalledProcessError) else str(e)
            print(f"::error::split: must_pick: can't read the changed files (git diff origin/main...HEAD, needs a checkout"
                  f" with origin/main) or must_pick.tsv: {why}", file=sys.stderr)
            return 1
        tasks_text, tests, notes, bad_pick = must_add(argv[1], argv[2], changed, rows, test_task)
        for x in notes:
            print(x, file=sys.stderr)  # stderr: stdout is the job's $GITHUB_OUTPUT
        if bad_rows or bad_pick:
            for x in bad_rows + bad_pick:
                print("::error::split: " + x, file=sys.stderr)  # the log: stdout goes to a file the step reads on success
            return 1
        times = test_times()
        parts = split_parts(tasks_text, tests, times)
        bad = parts_problems(tests, parts, times)
        pats = list(dict.fromkeys(x.strip() for x in tests.split(",") if x.strip()))
        unread = [p for p, s in selects(pats, times).items() if s is None]
        if unread and len(pats) > 1:  # 12-24 review S3: say which pattern kept the run together, never silently
            print(f"SPLIT-UNREAD {', '.join(unread)[:300]}: which classes they select can't be told, so each shares a part "
                  "with every other pattern", file=sys.stderr)  # stderr: stdout is the job's $GITHUB_OUTPUT
        for x in bad:  # fail closed: a wrong split never reaches the machines
            print("::error::split: " + x)
        if bad:
            return 1
        print("parts=" + json.dumps([{"n": i + 1, "tests": x} for i, x in enumerate(parts)]))
        print(f"count={len(parts)}")
        print(f"modules={tasks_text}")
        print(f"tests={tests}")
        return 0
    if cmd == "merge-parts" and len(argv) != 5:
        print("::error::merge: merge-parts <src> <dst> <count> <attempt>")
        return 1
    if cmd == "merge-parts":
        try:
            count, attempt = int(argv[3]), int(argv[4])
        except ValueError:
            print("::error::merge: count and attempt must be numbers")
            return 1
        bad, lines = merge_parts(argv[1], argv[2], count, attempt)
        for x in lines:
            print(x)
        for x in bad:
            print("::error::merge: " + x)
        return 1 if bad else 0
    if cmd == "ran-part" and len(argv) == 3:
        bad = ran_problems(argv[1], argv[2], modules=False)
        for x in bad:
            print("::error::" + x)
        return 1 if bad else 0
    if cmd == "ran" and len(argv) in (3, 4):
        bad = ran_problems(argv[1], argv[2], *argv[3:4])
        for x in bad:
            print("::error::" + x)
        return 1 if bad else 0
    if cmd == "compile":
        builds = read_builds()
        graph = module_graph(builds, {m for m in builds if os.path.isdir(os.path.join(m, "src", "integration"))})
        if graph is None:
            print("COMPILE-TESTS a build file names an unknown module: every test set", file=sys.stderr)
        print(" ".join(compile_tasks(changed_files(*argv[1:2]), graph=graph)))
        return 0
    if cmd == "boot-static":
        return boot_static()
    if cmd == "tasks":
        changed = changed_files(*argv[1:2])
        print(" ".join(tasks(changed, has_tests)))
        return 0
    if cmd == "static":
        red = check_static()
    elif cmd == "xml" and len(argv) == 2:
        red = check_xml(argv[1])
    elif cmd == "picked" and len(argv) == 2:
        red = check_picked(argv[1])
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
