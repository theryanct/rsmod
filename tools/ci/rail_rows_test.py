#!/usr/bin/env python3
"""Fixtures for tools/ci/rail_rows.py (must-fail and must-pass), run in Batch boot.
Prints RAIL-ROWS-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/rail_rows_test.py
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rail_rows as rr  # noqa: E402

NONE = {}
SHIP_RG = rr.parse_ship("ratchet-guard: new quest rows are real gaps, tracked in ESC-12")
SHIP_CI = rr.parse_ship("Verdict SHIP\nci-rail: adds the bundle fixture case")
SHIP_NT = rr.parse_ship("no-test: comment-only fix, nothing to assert")
KT = "content/quests/src/main/kotlin/Q.kt"
IT = "content/quests/src/integration/kotlin/QTest.kt"

# A small repo for the gate walk.
FILES = {
    ".github/workflows/ci.yml": "steps:\n  - run: python3 -I tools/ci/g.py\n  - run: bash tools/other/run.sh\n# see tools/docs/notes.txt\n",
    "tools/ci/g.py": "import os\nimport helper\nos.path.join(HERE, 'data_baseline.txt')\n",
    "tools/ci/helper.py": "x = 1\n",
    "tools/ci/data_baseline.txt": "row\n",
    "tools/other/run.sh": 'python3 "$(dirname "$0")/called.py"\n',
    "tools/other/called.py": "import lib2\n",
    "tools/other/lib2.py": "",
    "tools/other/gen_to_tsv.py": "print('generator, never invoked')\n",
    "tools/lint/lint.py": "",
    "tools/docs/notes.txt": "",
    # round-1 finding 1: a gate importing a lib from another tools/ dir through sys.path
    "tools/quest-check/skel.py": "sys.path.insert(0, os.path.join(HERE, '..', 'npc-anims'))\nfrom jagcache import Cache\n",
    "tools/npc-anims/jagcache.py": "class Cache: pass\n",
}
TREE = list(FILES)
GATES, UNHANDLED = rr.gate_set(TREE, FILES.get)


def gs(files):
    return rr.gate_set(list(files), files.get)


GMAP = {"tools/ci/g.py": ["tools/ci/g_test.py"]}
FIX = {"tools/ci/g_test.py": "G-FIXTURES cases="}
FOUND = {"G-FIXTURES cases=": True}


def rail(changed, ship=SHIP_CI, gates=None, gmap=GMAP, fixtures=FIX, found=FOUND, unhandled=(), dels=None):
    return rr.ci_rail(changed, ship, GATES if gates is None else gates, gmap, fixtures, found, unhandled, dels)[0]


# Deleting tools/ci/g.py (mapped to g_test.py) the allowed way, and each way it must fail.
DEL_SHIP_TEXT = "ci-rail: removes the retired g gate\nci-rail: delete tools/ci/g.py: replaced by lint.py"
DEL_SHIP = rr.parse_ship(DEL_SHIP_TEXT)
DEL_OK = {"deleted": {"tools/ci/g.py", "tools/ci/g_test.py"}, "renames": {}, "base_gmap": GMAP,
          "deletes": rr.ship_deletes(DEL_SHIP_TEXT), "invoked": {}}
DEL_CHANGED = [".github/workflows/ci.yml", "tools/ci/g.py", "tools/ci/g_test.py"]


def delete(**over):
    dels = dict(DEL_OK, **{k: v for k, v in over.items() if k in DEL_OK})
    return rail(over.get("changed", DEL_CHANGED), ship=over.get("ship", DEL_SHIP), gmap=over.get("gmap", {}),
                fixtures=over.get("fixtures", {}), found={}, dels=dels)


REN = {"deleted": {"tools/ci/g.py"}, "renames": {"tools/ci/g.py": "tools/ci/g2.py"}, "base_gmap": GMAP,
       "deletes": {}, "invoked": {}}
REN_GATES = GATES | {"tools/ci/g2.py"}
# tools/ci/g.py moved to tools/attic/g.py (not a gate at the head), retired with its fixture.
OUT = {"deleted": {"tools/ci/g.py", "tools/ci/g_test.py"}, "renames": {"tools/ci/g.py": "tools/attic/g.py"},
       "base_gmap": GMAP, "deletes": rr.ship_deletes(DEL_SHIP_TEXT), "invoked": {}, "invoked_path": {},
       "head_gates": GATES - {"tools/ci/g.py"}}


def out_rail(**over):
    dels = dict(OUT, **{k: v for k, v in over.items() if k in OUT})
    return rail(over.get("changed", ["tools/ci/g.py", "tools/attic/g.py", "tools/ci/g_test.py"]), ship=DEL_SHIP,
                gmap=over.get("gmap", {}), fixtures={}, found={}, dels=dels)


def touch_only(**over):
    """g.py moved to tools/attic/g.py, the new path mapped to g_test.py, the fixture edited (kept) and
    its signal found: everything the touch rule asks for. head_gates=None reads it as a touch."""
    base = dict(OUT, deleted={"tools/ci/g.py"})
    dels = dict(base, **{k: v for k, v in over.items() if k in base})
    return rail(["tools/ci/g.py", "tools/attic/g.py", "tools/ci/g_test.py"], ship=DEL_SHIP,
                gmap=over.get("gmap", {"tools/attic/g.py": ["tools/ci/g_test.py"]}), fixtures=FIX, found=FOUND,
                dels=dels)


RATCHET_BASE = ('EXEMPT = {"tools/ci/dod_done_baseline.txt", "tools/ci/dod_journal_baseline.txt"}\n'
                'DELEGATE = {"tools/ci/strict_gate_baseline.tsv": "tools/ci/strict_gate.py"}\n')


FEATURES_TEXT = "[feature.boot]\npaths = []\n\n[gates]\n\"a.py\" = [\"a_test.py\"]\n\n[fixtures]\n\"a_test.py\" = \"A \"\n"
GROWN = FEATURES_TEXT.replace('[gates]\n', '[gates]\n"b.py" = ["b_test.py"]\n')

FM = "content/skills/fishing"
FK = FM + "/src/main/kotlin/org/rsmod/content/skills/fishing/Harpoon.kt"
FT = FM + "/src/integration/kotlin/org/rsmod/content/skills/fishing/FishingScenarioTest.kt"
FR = FM + "/src/integration/resources/scenario.toml"
OT = "content/skills/mining/src/integration/kotlin/MiningTest.kt"
FREN = FM + "/src/main/kotlin/Moved.kt"
FM2 = "content/skills/fletching2"
FB = FM2 + "/build.gradle.kts"
FK2 = FM2 + "/src/main/kotlin/Fletch.kt"
FT2 = FM2 + "/src/integration/kotlin/NewScenarioTest.kt"
SHIP_NS = rr.parse_ship("no-scenario: data-only table move, behaviour covered by FishingTest")
def sc(added, changed, ship=NONE, packages=None):
    return rr.scenario_test(added, changed, ship, packages)


sj = rr.scenario_junit

# constituent_rows (verify.py's bundle row, bundle_check (ii)): each row decided on the item's own
# rail inputs + SHIP, its problems prefixed with the row, scenario classes passed through.
CLEAN = {"added": {}, "ship": NONE, "features_added": 0, "exempt_added": 0, "gates": GATES, "gmap": GMAP,
         "fixtures": FIX, "found": FOUND, "unhandled": (), "dels": None, "messages": ["fix: thing"],
         "kept": [], "added_paths": []}


def crow(paths=(), **over):
    return rr.constituent_rows(dict(CLEAN, **over), list(paths), {})


def heads(res):
    return [p.split(":")[0] for p in res[0]]


def merged_range_heads():
    """verify.constituent_rail on a real batch line, called as bundle_check calls it (base = the
    merge's first parent, head = the merge). Item b is stacked on the line after item a, which grew a
    shrink-only list; b must not be charged a's row, and item c's own growth must still fail. ->
    (b's row heads, c's row heads)."""
    import shutil
    import subprocess
    import tempfile
    import types

    # verify.py imports check_record from ~/.claude/hooks (not in the repo): constituent_rail never
    # calls it, so a stub keeps this case the same locally and in CI.
    sys.modules.setdefault("check_record", types.ModuleType("check_record"))
    import verify

    env = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t",
               GIT_COMMITTER_EMAIL="t@t", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
    repo = tempfile.mkdtemp(prefix="rrt-")
    baseline = "tools/ci/full_runner_gaps_baseline.txt"

    def g(*a):
        return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True, check=True,
                              env=env).stdout.strip()

    def put(path, text, msg):
        full = os.path.join(repo, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "a", encoding="utf-8", newline="\n") as f:
            f.write(text)
        g("add", path)
        g("commit", "-q", "-m", msg)

    def item(name, path, text):
        g("checkout", "-q", "-b", name, "integ")
        put(path, text, f"{name}: change")
        sha = g("rev-parse", "HEAD")
        g("checkout", "-q", "integ")
        g("merge", "-q", "--no-ff", "-m", f"merge {name}", name)
        return sha, g("rev-parse", "HEAD^1"), g("rev-parse", "HEAD")

    class Run:
        def signals(self, names, prefix):
            return {n: None for n in names}

    cwd = os.getcwd()
    try:
        g("init", "-q", "-b", "main")
        put(baseline, "row1\nrow2\n", "m0")
        g("branch", "integ")
        g("checkout", "-q", "integ")
        item("a", baseline, "row3\n")  # an earlier constituent grows the list
        b = item("b", "notes.txt", "b\n")  # stacked on the line after a: no growth of its own
        c = item("c", baseline, "row4\n")  # its own unexplained growth
        os.chdir(repo)
        got_b = heads(verify.constituent_rail(b[0], "", Run(), b[1], b[2]))
        problems_c = verify.constituent_rail(c[0], "", Run(), c[1], c[2])[0]
        # c's own row only: the old range (merge-base with main..item) charged a's row too (+2).
        charged_c = re.findall(r"full_runner_gaps_baseline\.txt \+(\d+)", problems_c[0]) if problems_c else []
        # verify reads the rows themselves: the SHIP must name the one row d adds (Ryan 2026-12-23), a reason alone is not enough.
        d = item("d", baseline, "row5\n")
        ci = "\nci-rail: the gap list is gate data, reviewed"
        named_d = verify.constituent_rail(d[0], f"ratchet-guard: {baseline}: row5: a real gap, tracked in ESC-12" + ci, Run(), d[1], d[2])[0]
        general_d = verify.constituent_rail(d[0], "ratchet-guard: a real gap, tracked in ESC-12" + ci, Run(), d[1], d[2])[0]
        return got_b, heads((problems_c,)), charged_c, named_d, general_d
    finally:
        os.chdir(cwd)
        shutil.rmtree(repo, ignore_errors=True)


MERGED_B, MERGED_C, CHARGED_C, NAMED_D, GENERAL_D = merged_range_heads()


def tools_list_through_verify():
    """B2 (12-24 review): S2 through the REAL verify path, on a real git repo: verify.rail_inputs reads the rows, then
    ratchet_guard judges them. Before the fix verify read rows only for shrink-only lists, so every added line of the
    tools-only list was refused, named or not. -> {case: ratchet_guard's ok}."""
    import subprocess
    import tempfile
    import shutil
    import types

    sys.modules.setdefault("check_record", types.ModuleType("check_record"))
    import verify

    env = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t",
               GIT_COMMITTER_EMAIL="t@t", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
    repo = tempfile.mkdtemp(prefix="rrt-to-")
    lst = rr.TOOLS_LIST

    def g(*a):
        return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True, check=True, env=env).stdout.strip()

    def commit(text, msg):
        full = os.path.join(repo, lst)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "a", encoding="utf-8", newline="\n") as f:
            f.write(text)
        g("add", lst)
        g("commit", "-q", "-m", msg)
        return g("rev-parse", "HEAD")

    class Run:
        def signals(self, names, prefix):
            return {n: None for n in names}

    named = f"ratchet-guard: {lst}: tools | tools/ci/new.py | reads only: {WHY}"
    cwd, out = os.getcwd(), {}
    try:
        g("init", "-q", "-b", "main")
        base = commit("full\ttools/ci/gate.py\tdecides\n", "m0")
        g("branch", "start")
        os.chdir(repo)
        for case, text, ship in (
                ("tools row, named", "tools\ttools/ci/new.py\treads only\n", named),
                ("tools row, a general reason only", "tools\ttools/ci/new.py\treads only\n", f"ratchet-guard: {WHY}"),
                ("tools row, no line", "tools\ttools/ci/new.py\treads only\n", ""),
                ("full row only, no line", "full\ttools/ci/other_gate.py\tdecides\n", ""),
                ("comments only, no line", "# a note\n\n", "")):
            g("checkout", "-q", "-B", "w", "start")
            sha = commit(text, case)
            i = verify.rail_inputs(base, sha, Run(), ship)
            out[case] = (rr.ratchet_guard(i["added"], i["ship"], i["features_added"], i["exempt_added"])[0],
                         i["added"].rows.get(lst))
    finally:
        os.chdir(cwd)
        shutil.rmtree(repo, ignore_errors=True)
    return out



# verify.main end to end on a short release, as content-a3 (495b4967e, run 50724387266) really was: its boot and scope
# lines, its changed paths and the classes affected_tests picked. GitHub, git and the ticket are made up; every row
# the short plan has besides these is answered by a stub, so only the plan and selected-tests are judged here.
SHORT_E2E = """
import json, os, shutil, sys, types
sys.path.insert(0, sys.argv[1])
case = sys.argv[2]
sys.modules["check_record"] = rec = types.ModuleType("check_record")
got = {}
rec.write_section = lambda repo, sha, part, row: got.update(row) or "record"
rec.load = lambda repo, sha: {}
import verify as v
SHA, BASE, RUN, FOCUSED = "4" * 40, "d" * 40, 50724387266, 50720822817
PATHS = [
    "api/combat/combat-scripts/src/integration/kotlin/org/rsmod/api/combat/ThrowerTrollMaxHitTest.kt",
    "content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_gated.tsv",
    "content/generic/generic-locs/src/main/resources/org/rsmod/content/generic/locs/transports/loc_transports_hand.tsv",
    "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/BlackKnightsFortressPlaythroughTest.kt",
    "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/EnterTheAbyssPlaythroughTest.kt",
    "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/GrimstoneAndHotVentsTest.kt",
    "content/quests/src/main/kotlin/org/rsmod/content/quests/blackknights/BlackKnightsFortress.kt",
    "tools/quest-check/op_coverage_baseline.tsv"]
LIST = open(os.path.join(sys.argv[1], "short_pick_a3_fixture.txt"), encoding="utf-8").read()  # affected_tests' own
PICKED = sorted({w.split(".")[-1] for line in LIST.splitlines() for k, w in enumerate(line.split()) if k and line.split()[k - 1] == "--tests"})
ran = {c: (2, 0) for c in PICKED + ["InterruptionTest"]}
if case == "a3":  # what a3's focused run 50720822817 really held: 8 chosen classes
    ran = {c: (2, 0) for c in ("BlackKnightsFortressPlaythroughTest", "EnterTheAbyssPlaythroughTest", "GrimstoneAndHotVentsTest",
                               "InterruptionTest", "ShortcutBindingsTest", "StrictWalkCorsairDeckTest", "StrictWalkTwinsTest",
                               "ThrowerTrollMaxHitTest")}
if case == "missing":
    del ran["StrictWalkTwinsTest"]
if case == "red":
    ran["GrimstoneAndHotVentsTest"] = (2, 1)
home = os.path.join(os.getcwd(), "home")
os.makedirs(os.path.join(home, ".claude", "checks", "full-run-gate", "tickets"))
os.environ["HOME"] = os.environ["USERPROFILE"] = home
if case != "noticket":
    json.dump({"sha": SHA, "ok": True, "focused": [FOCUSED], "strict": [50722112028]},
              open(os.path.join(home, ".claude", "checks", "full-run-gate", "tickets", SHA + ".json"), "w"))

def sh(*a, check=True):
    if a[:3] == ("git", "rev-parse", "--show-toplevel"):
        return os.getcwd()
    if a[:2] == ("git", "rev-parse"):
        return SHA
    if a[:2] == ("git", "merge-base"):
        return BASE
    if a[:3] == ("gh", "run", "view") and a[3] == str(FOCUSED):
        return json.dumps({"databaseId": FOCUSED, "status": "completed", "conclusion": "success", "headSha": SHA,
                           "attempt": 1})
    if a[:3] == ("gh", "run", "view") and a[-2:] == ("--json", "jobs"):  # 3.4 reader: job boot's steps (all ran here)
        return json.dumps({"jobs": [{"name": n, "conclusion": c, "status": "completed", "steps": []}
                                    for n, c in v.Run.own_jobs(None)]})
    if a[:3] == ("gh", "run", "download") and a[3] == str(FOCUSED) and a[a.index("-n") + 1] == f"focused-xml-{SHA}-1":
        d = a[a.index("-D") + 1]
        os.makedirs(d, exist_ok=True)
        for c, (t, r) in ran.items():
            open(os.path.join(d, f"TEST-x.{c}.xml"), "w").write(
                f'<testsuite name="x.{c}" tests="{t}" skipped="0" failures="{r}" errors="0"></testsuite>')
        return ""
    return ""
v.sh = sh
v.names = lambda *a: PATHS
v.push_runs = lambda sha: [{"databaseId": RUN, "status": "completed", "conclusion": "success", "event": "push",
                            "headBranch": "integ/content-a3"}]
BOOT = ["mode=short (decided in scope)", "BOOT-OK"]
SCOPE = ["SCOPE code=true (main/integ)", "mode=short (every merge clean, no harness, CI or gate file, every item and"
         " the release commit green in focused and strict runs, the daily run green)"]
v.Run.own_log = lambda self: [("scope", t) for t in SCOPE] + [("boot", t) for t in BOOT]
v.Run.own_jobs = lambda self: [(j, "success") for j in ("scope", "base / static", "base / unit", "boot", "rail-gate")] + [
    ("base / ingame", "skipped")]
def run(cmd, **k):
    os.makedirs(os.path.dirname(v.at.OUT), exist_ok=True)
    open(v.at.OUT, "w").write(LIST)
    return types.SimpleNamespace(stdout="mode=affected (picked)\\n", stderr="", returncode=0)
v.subprocess = types.SimpleNamespace(run=run)
v.short_release = types.SimpleNamespace(check=lambda sha, base: (True, ["stub"]))
v.bundle_row = lambda *a: (True, [], "stub")
real = v.vl.dispatch
v.vl.dispatch = lambda name, check, mode: real(name, check, mode) if name in ("selected-tests", "ticket", "short-release", "integration") else "stub"
v.main([SHA])
rows = {r["feature"]: (r["status"], r["detail"]) for r in got["results"]}
print("GOT " + json.dumps([got["test_mode"], sorted(rows), rows.get("selected-tests")]))
"""


def short_e2e(case):
    import subprocess
    import tempfile
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        r = subprocess.run([sys.executable, "-I", "-c", SHORT_E2E, os.path.dirname(os.path.abspath(__file__)), case],
                           cwd=d, capture_output=True, text=True)
    line = next((x[4:] for x in r.stdout.splitlines() if x.startswith("GOT ")), None)
    return json.loads(line) if line else ["crash", r.stderr[-400:], None]


def short_ok(case):
    mode, rows, sel = short_e2e(case)
    return mode == "short" and "integration" not in rows and {"selected-tests", "ticket", "short-release"} <= set(rows) and sel


def run_modes():
    """The release run's mode as verify.py reads it from the boot job's log (content-a2 50713143460: a short
    run was read as no mode, judged as a full run without its suite)."""
    import types
    sys.modules.setdefault("check_record", types.ModuleType("check_record"))
    import verify
    run, got = verify.Run({"databaseId": 1, "status": "completed"}), []
    for line in ("mode=short (decided in scope)", "mode=affected (decided in scope)", "mode=full (decided in scope)", "mode=shorter"):
        run._log = [("scope", "mode=none"), ("boot", line)]
        got.append(run.mode())
    return got


def run_reused():
    """A short release run that reused an early run (12-23): verify.py reads that run's boot and base, its own mode, and
    only from a push run of the same sha on early/**."""
    import types
    sys.modules.setdefault("check_record", types.ModuleType("check_record"))
    import verify
    real, got = verify.sh, []
    try:
        for early_sha, event, branch in (("a", "push", "early/r"), ("b", "push", "early/r"), ("a", "workflow_dispatch", "early/r"),
                                         ("a", "push", "item/r")):
            verify.sh = lambda *a, check=True, s=early_sha, e=event, b=branch: json.dumps(
                {"databaseId": int(a[3]), "status": "completed", "conclusion": "success", "headBranch": b if a[3] == "9" else "integ/r",
                 "event": e if a[3] == "9" else "push", "headSha": s if a[3] == "9" else "a"})
            run = verify.Run({"databaseId": 1, "status": "completed"})
            run._log = [("scope", "x"), ("reused", "mode=short (decided in scope)"), ("reused", "REUSED-BOOT run=9")]
            run._jobs = [("scope", "success"), ("boot", "skipped"), ("base", "skipped"), ("reused", "success")]
            try:
                e = run.early()
            except RuntimeError:
                got.append("raises")
                continue
            e._log, e._jobs = [("boot", "mode=early (decided in scope)"), ("boot", "BOOT-OK")], [("boot", "success"), ("base / unit", "success")]
            e._raw = [{"name": n, "conclusion": c, "steps": []} for n, c in e._jobs]  # 3.4: its job boot ran every step
            got.append((e.id, run.mode(), run.jobs(), [t for j, t in run.log() if j == "boot"]))
    finally:
        verify.sh = real
    return got


def bundle_reused(red=None):
    """verify's bundle row on a short release run that reused an early run (12-23 review H3): bundle_check's run rule must
    read the release run's own mode=short, not the early boot's mode=early. red: an early-run job that failed."""
    import types
    sys.modules.setdefault("check_record", types.ModuleType("check_record"))
    import verify
    import bundle_check
    real = verify.sh
    try:
        verify.sh = lambda *a, check=True: json.dumps(
            {"databaseId": int(a[3]), "status": "completed", "conclusion": "success", "headBranch": "early/r" if a[3] == "9" else "integ/r",
             "event": "push", "headSha": "a"})
        run = verify.Run({"databaseId": 1, "status": "completed"})
        run._log = [("scope", "x"), ("reused", "mode=short (decided in scope)"), ("reused", "REUSED-BOOT run=9")]
        run._jobs = [("scope", "success"), ("boot", "skipped"), ("base", "skipped"), ("reused", "success"), ("rail-gate", "success")]
        e = run.early()
        e._log = [("boot", "mode=early (decided in scope)"), ("boot", "op_coverage: ok 3 quests")]
        e._jobs = [("boot", "success")] + [(n, "failure" if n == red else "success")
                                           for n in ("base / static", "base / unit", "base / verdict")] + [("base / ingame", "skipped")]
        e._raw = [{"name": n, "conclusion": c, "steps": []} for n, c in e._jobs]  # 3.4: its job boot ran every step
        info = {"databaseId": 1, "status": "completed", "conclusion": "success", "event": "push", "headBranch": "integ/r"}
        return verify.bundle_boot(run)[-1], bundle_check.run_problems(info, run.jobs(), verify.bundle_boot(run))
    finally:
        verify.sh = real


CASES = [
    ("verify bundle row (12-23 review H3): a reused early run is judged by the release run's own mode=short, base green from"
     " the early run: no problem",
     bundle_reused(), ("mode=short (decided in scope)", [])),
    ("verify bundle row: the reused early run's base / unit red is a problem of the bundle run",
     bundle_reused("base / unit"), ("mode=short (decided in scope)",
                                    ["mode=short, but base (static checks and unit tests, no in-game tests) is not green"])),
    ("verify (12-23): a reused early run's boot and base stand in; the mode is the release run's own; only the same sha, pushed to early/**",
     run_reused(), [(9, "short", [("scope", "success"), ("reused", "success"), ("boot", "success"), ("base / unit", "success")],
                     ["mode=early (decided in scope)", "BOOT-OK"]), "raises", "raises", "raises"]),
    ("short e2e (content-a3): the short plan, and selected-tests read from the ticket's focused run, all 61 picked classes there",
     (lambda r: r and (r[0], "61 class(es)" in r[1]))(short_ok("all")), ("pass", True)),
    ("short e2e: a3 as it really was, its focused run held 8 chosen classes of the 61 picked: selected-tests fails",
     (lambda r: r and (r[0], "DialogueTreeWalkTest" in r[1]))(short_ok("a3")), ("fail", True)),
    ("short e2e: a picked class missing from the focused run fails selected-tests",
     (lambda r: r and (r[0], "StrictWalkTwinsTest" in r[1]))(short_ok("missing")), ("fail", True)),
    ("short e2e: a picked class red in the focused run fails selected-tests",
     (lambda r: r and (r[0], "GrimstoneAndHotVentsTest" in r[1]))(short_ok("red")), ("fail", True)),
    ("short e2e: no ticket, no focused run to read: selected-tests fails",
     (lambda r: r and (r[0], "no ticket" in r[1]))(short_ok("noticket")), ("fail", True)),
    ("verify: the release run's mode from its boot job, short as well; only the boot job counts, and only a whole word",
     run_modes(), ["short", "affected", "full", None]),
    ("constituent: clean item has no problems and no classes", crow(), ([], {})),
    ("constituent: baseline grew without a reason -> ratchet-guard",
     heads(crow(added={"tools/ci/full_runner_gaps_baseline.txt": 3})), ["ratchet-guard"]),
    ("constituent: gate changed without its fixture -> ci-rail",
     heads(crow(["tools/ci/g.py"], ship=SHIP_CI, kept=["tools/ci/g.py"])), ["ci-rail"]),
    ("constituent: ESC cited, code only -> diff-requires",
     heads(crow(messages=["fix(quests): ESC-41 stuck"], kept=[KT])), ["diff-requires"]),
    ("constituent: new handler without a test -> scenario-test",
     heads(crow([FK], added_paths=[FK], kept=[FK])), ["scenario-test"]),
    ("constituent: scenario classes come back for the bundle XML",
     crow([FK, FT], added_paths=[FK], kept=[FK, FT]), ([], {FM: ["FishingScenarioTest"]})),
    ("constituent: rows read the item's own SHIP (ratchet-guard reason excuses the growth)",
     crow(added=rr.AddedLines({"tools/ci/full_runner_gaps_baseline.txt": 1}, {"tools/ci/full_runner_gaps_baseline.txt": ["q\tgap"]}),
          ship=rr.parse_ship("ratchet-guard: tools/ci/full_runner_gaps_baseline.txt: q | gap: a real gap, tracked in ESC-12"))[0], []),
    ("constituent: ci-rail reads the item's SHIP (gate + fixture, ci-rail reason)",
     crow(["tools/ci/g.py", "tools/ci/g_test.py"], ship=SHIP_CI, kept=["tools/ci/g.py", "tools/ci/g_test.py"]),
     ([], {})),
    ("constituent: diff-requires reads the item's SHIP (no-test reason)",
     crow(messages=["fix(quests): ESC-41 stuck"], kept=[KT], ship=SHIP_NT), ([], {})),
    ("constituent: scenario-test reads the item's SHIP (no-scenario reason)",
     crow([FK], added_paths=[FK], kept=[FK], ship=SHIP_NS), ([], {})),
    ("constituent range: an item stacked on the batch line is not charged an earlier item's rows",
     MERGED_B, []),
    ("constituent range: the item's own unexplained growth (first parent..merge) -> ratchet-guard + ci-rail",
     MERGED_C, ["ratchet-guard", "ci-rail"]),
    ("constituent range: the item is charged its own row only (+1, not the line's +2)", CHARGED_C, ["1"]),
    # parse_ship
    ("ship: keys at line start with a reason", rr.parse_ship("ci-rail: x\nno-test: y"), {"ci-rail": "x", "no-test": "y"}),
    ("ship: empty reason does not count", rr.parse_ship("ratchet-guard:   \nci-rail:"), {}),
    ("ship: unknown key ignored", rr.parse_ship("ratchet: x\nCI-RAIL: y"), {}),
    ("ship: mention mid-line does not count", rr.parse_ship("we skipped ci-rail: later"), {}),
    # tests vs code
    ("test: *_test.py", rr.is_test("tools/ci/g_test.py"), True),
    ("test: test_*.py", rr.is_test("tools/skills/test_tanners.py"), True),
    ("code: .sh gate", rr.is_code("tools/ci/prescan.sh"), True),
    ("code: a test is not a gate script", rr.is_code("tools/ci/g_test.py"), False),
    # gate set
    ("gates: invoked from .github", "tools/ci/g.py" in GATES, True),
    ("gates: invoked outside gate dirs (any extension)", "tools/other/run.sh" in GATES, True),
    ("gates: shell-called file next to the script", "tools/other/called.py" in GATES, True),
    ("gates: import of a shell-called script", "tools/other/lib2.py" in GATES, True),
    ("gates: local python import", "tools/ci/helper.py" in GATES, True),
    ("gates: whole gate dirs", "tools/lint/lint.py" in GATES, True),
    ("gates: path named in a workflow comment counts (fails closed)", "tools/docs/notes.txt" in GATES, True),
    ("gates: generator nobody invokes stays out", "tools/other/gen_to_tsv.py" in GATES, False),
    ("gates: no unhandled forms", UNHANDLED, []),
    ("unhandled: python -m tools",
     len(gs({".github/w.yml": "run: python3 -m tools.ci.g"})[1]), 1),
    ("unhandled: working-directory into tools",
     len(gs({".github/w.yml": "working-directory: tools/ci"})[1]), 1),
    ("gates (finding 1): lib imported from another tools/ dir", "tools/npc-anims/jagcache.py" in GATES, True),
    ("unhandled: cd into tools",
     len(gs({".github/w.yml": "run: cd tools/ci && python3 g.py"})[1]), 1),
    ("unhandled: working-directory elsewhere is fine",
     gs({".github/w.yml": "working-directory: server"})[1], []),
    ("base|head: a gate dropped from the head workflow is still a gate",
     "tools/other/run.sh" in (GATES | gs({k: v for k, v in FILES.items() if k != ".github/workflows/ci.yml"})[0]), True),
    # is_guarded / ratchet-guard
    ("guard: tsv baseline", rr.is_guarded("tools/quest-check/transcript_baseline.tsv"), True),
    ("guard: allow list", rr.is_guarded("tools/quest-check/oplabel_allow.tsv"), True),
    ("guard: allowlist spelling", rr.is_guarded("tools/quest-check/handin-use-on-allowlist.tsv"), True),
    ("guard: script with allow in its name is code", rr.is_guarded("tools/quest-check/qh_allow_evidence.py"), False),
    ("guard: shell script is code", rr.is_guarded("tools/ci/allow_x.sh"), False),
    ("guard: outside tools/", rr.is_guarded("content/x_baseline.txt"), False),
    ("fail: baseline grew, no SHIP line", rr.ratchet_guard({"tools/ci/full_runner_gaps_baseline.txt": 3}, NONE)[0], False),
    ("pass: EXEMPT list grew (progress)", rr.ratchet_guard({"tools/ci/dod_done_baseline.txt": 3}, NONE)[0], True),
    ("fail: allow list grew, SHIP names another row", rr.ratchet_guard({"tools/quest-check/oplabel_allow.tsv": 1}, SHIP_CI)[0], False),
    ("pass: baseline grew, SHIP names ratchet-guard", rr.ratchet_guard({"tools/ci/dod_done_baseline.txt": 3}, SHIP_RG)[0], True),
    ("pass: baseline only shrank", rr.ratchet_guard({"tools/ci/dod_done_baseline.txt": 0}, NONE)[0], True),
    ("pass: code lines added elsewhere", rr.ratchet_guard({KT: 40, "tools/ci/verify.py": 9}, NONE)[0], True),
    ("fail: gate map grew, no SHIP line", rr.ratchet_guard({}, NONE, features_added=1)[0], False),
    ("pass: gate map grew, SHIP names ratchet-guard", rr.ratchet_guard({}, SHIP_RG, features_added=1)[0], True),
    ("guard: suppress list (baseline_ratchet PATTERNS)", rr.is_guarded("tools/quest-check/quest_check_suppress.tsv"), True),
    ("guard: *_max.txt", rr.is_guarded("tools/quest-check/oplabel_max.txt"), True),
    ("guard: EXEMPT growth-is-progress list", rr.is_guarded("tools/ci/dod_done_baseline.txt"), False),
    ("table: unchanged map -> 0", rr.table_growth(FEATURES_TEXT, FEATURES_TEXT), 0),
    ("table: new [gates] entry -> 1", rr.table_growth(FEATURES_TEXT, GROWN), 1),
    ("table: removed entry -> 0 (shrink)", rr.table_growth(GROWN, FEATURES_TEXT), 0),
    ("table: changed fixture signal -> 1",
     rr.table_growth(FEATURES_TEXT, FEATURES_TEXT.replace('"A "', '"B "')), 1),
    ("table (finding 2): header with a comment still counts",
     rr.table_growth(FEATURES_TEXT, GROWN.replace("[gates]\n", "[gates] # map\n")), 1),
    ("table (finding 2): single-quoted header still counts",
     rr.table_growth(FEATURES_TEXT, GROWN.replace("[gates]\n", "['gates']\n")), 1),
    ("table: [feature.*] edits are not map growth",
     rr.table_growth(FEATURES_TEXT, FEATURES_TEXT.replace("paths = []", 'paths = ["x"]')), 0),
    ("table: unparsable head counts as growth", rr.table_growth(FEATURES_TEXT, "[gates\n"), 1),
    # ci-rail
    ("pass: no rail path", rail([KT, "docs/a.md"], ship=NONE), True),
    ("fail: workflow change, no SHIP line", rail([".github/workflows/ci.yml"], ship=NONE), False),
    ("pass: workflow change named in SHIP", rail([".github/workflows/ci.yml"]), True),
    ("fail: data gate changed, not named", rail(["tools/ci/data_baseline.txt"], ship=NONE), False),
    ("pass: data gate changed, named (no fixture needed)", rail(["tools/ci/data_baseline.txt"]), True),
    ("fail: gate script changed without its fixture", rail(["tools/ci/g.py"]), False),
    ("pass: gate + fixture, named, signal in boot", rail(["tools/ci/g.py", "tools/ci/g_test.py"]), True),
    ("fail: gate + fixture but the signal is not in the boot log",
     rail(["tools/ci/g.py", "tools/ci/g_test.py"], found={"G-FIXTURES cases=": False}), False),
    ("fail: fixture with no [fixtures] signal",
     rail(["tools/ci/g.py", "tools/ci/g_test.py"], fixtures={}), False),
    ("fail: unmapped gate script", rail(["tools/ci/helper.py"]), False),
    ("fail: unmapped shell gate", rail(["tools/other/run.sh"]), False),
    ("fail: deleting a gate script is a change", rail(["tools/ci/helper.py"], ship=NONE), False),
    ("fail: fixture weakened alone, not named", rail(["tools/ci/g_test.py"], ship=NONE), False),
    ("fail: unhandled form fails even with no rail path", rail([KT], ship=NONE, unhandled=["x: python -m"]), False),
    ("pass: generator change needs nothing", rail(["tools/other/gen_to_tsv.py"], ship=NONE), True),
    # deletion rule (manager 12-12): SHIP `delete` line, nothing calls it, fixture + entries gone
    ("ship: delete lines parsed", rr.ship_deletes(DEL_SHIP_TEXT), {"tools/ci/g.py": "replaced by lint.py"}),
    ("pass: gate deleted the allowed way", delete(), True),
    ("fail: deleted without a `delete` SHIP line", delete(deletes={}), False),
    ("fail: deleted but still invoked", delete(invoked={"tools/ci/g.py": [".github/workflows/ci.yml"]}), False),
    ("fail: deleted but its fixture kept", delete(deleted={"tools/ci/g.py"}, changed=[".github/workflows/ci.yml", "tools/ci/g.py"]), False),
    ("fail: deleted but still in [gates]", delete(gmap=GMAP), False),
    ("fail: deleted but fixture still in [fixtures]", delete(fixtures=FIX), False),
    ("pass: a shared fixture another gate maps stays",
     delete(deleted={"tools/ci/g.py"}, changed=[".github/workflows/ci.yml", "tools/ci/g.py"],
            gmap={"tools/ci/h.py": ["tools/ci/g_test.py"]}, fixtures=FIX), True),
    ("fail: fixture deleted while its gate stays",
     rail(["tools/ci/g_test.py"], dels=dict(DEL_OK, deleted={"tools/ci/g_test.py"})), False),
    ("still_invoked: names by path or file name",
     rr.still_invoked("tools/ci/g.py", {".github/w.yml": "python3 tools/ci/g.py", "tools/ci/x.sh": "./g.py", "tools/ci/y.py": ""}),
     [".github/w.yml", "tools/ci/x.sh"]),
    # rename = touch: the new path needs its mapping, fixture in the diff and signal
    ("fail: gate renamed without mapping the new path",
     rail(["tools/ci/g.py", "tools/ci/g2.py", "tools/ci/g_test.py"], gates=REN_GATES, dels=REN), False),
    ("pass: gate renamed, new path mapped + fixture in diff",
     rail(["tools/ci/g.py", "tools/ci/g2.py", "tools/ci/g_test.py"], gates=REN_GATES,
          gmap={"tools/ci/g2.py": ["tools/ci/g_test.py"]}, dels=REN), True),
    ("fail: renamed gate is not a deletion (no fixture in diff)",
     rail(["tools/ci/g.py", "tools/ci/g2.py"], gates=REN_GATES, gmap={"tools/ci/g2.py": ["tools/ci/g_test.py"]}, dels=REN), False),
    ("fail: fixture renamed to an unmapped path",
     rail(["tools/ci/g_test.py", "tools/ci/g3_test.py"],
          dels=dict(REN, deleted={"tools/ci/g_test.py"}, renames={"tools/ci/g_test.py": "tools/ci/g3_test.py"})), False),
    # review #295 items 2-5
    ("fail (r295 #2): rename while a workflow still calls the old path",
     rail(["tools/ci/g.py", "tools/ci/g2.py", "tools/ci/g_test.py"], gates=REN_GATES,
          gmap={"tools/ci/g2.py": ["tools/ci/g_test.py"]},
          dels=dict(REN, invoked_path={"tools/ci/g.py": [".github/workflows/ci.yml"]})), False),
    ("still_invoked: rename checks the full path only (basename survives a move)",
     rr.still_invoked("tools/ci/g.py", {"tools/x.sh": "python3 tools/attic/g.py"}, by_name=False), []),
    ("still_invoked (r295 #3): `import g` in a surviving gate",
     rr.still_invoked("tools/ci/g.py", {"tools/ci/h.py": "import os, g\n"}), ["tools/ci/h.py"]),
    ("still_invoked (r295 #3): `from g import x`",
     rr.still_invoked("tools/ci/g.py", {"tools/ci/h.py": "from g import run\n"}), ["tools/ci/h.py"]),
    ("still_invoked: `import gx` is another module",
     rr.still_invoked("tools/ci/g.py", {"tools/ci/h.py": "import gx\n"}), []),
    ("fail (r295 #4): deleted gate's fixture renamed instead of removed",
     delete(deleted={"tools/ci/g.py", "tools/ci/g_test.py"}, renames={"tools/ci/g_test.py": "tools/ci/k_test.py"},
            changed=[".github/workflows/ci.yml", "tools/ci/g.py", "tools/ci/g_test.py", "tools/ci/k_test.py"]), False),
    ("exempt (r295 #5): a new DELEGATE entry is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE.replace('DELEGATE = {', 'DELEGATE = {"tools/quest-check/oplabel_allow.tsv": "x.py", ')), 1),
    ("exempt: a new EXEMPT entry is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE.replace('EXEMPT = {', 'EXEMPT = {"tools/ci/x_baseline.txt", ')), 1),
    ("exempt: unchanged lists -> 0", rr.exemption_growth(RATCHET_BASE, RATCHET_BASE), 0),
    ("exempt: a removed entry is not growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE.replace('"tools/ci/dod_journal_baseline.txt"', '')), 0),
    ("exempt: unparsable head counts as growth", rr.exemption_growth(RATCHET_BASE, "EXEMPT = {"), 1),
    ("fail: DELEGATE grew, no SHIP line", rr.ratchet_guard({}, NONE, 0, 1)[0], False),
    ("pass: DELEGATE grew, SHIP names ratchet-guard", rr.ratchet_guard({}, SHIP_RG, 0, 1)[0], True),
    # review #295 r2: -z parsers (raw paths) and every other way to write EXEMPT/DELEGATE
    ("numstat_z: tab, space and é kept; binary '-' is growth; trailing NUL ignored",
     rr.numstat_z("3\t1\ttools/ci/a b.tsv\x002\t0\ttools/ci/t\tab.txt\x00-\t-\ttools/ci/vérif_allow.tsv\x00"),
     {"tools/ci/a b.tsv": 3, "tools/ci/t\tab.txt": 2, "tools/ci/vérif_allow.tsv": 1}),
    ("numstat_z: empty output", rr.numstat_z(""), {}),
    ("renames_z: score + raw paths",
     rr.renames_z("R097\x00tools/ci/g.py\x00tools/ci/vérif g.py\x00R100\x00a.sh\x00b.sh\x00"),
     {"tools/ci/g.py": "tools/ci/vérif g.py", "a.sh": "b.sh"}),
    ("renames_z: empty output", rr.renames_z(""), {}),
    ("exempt (r2 #3): `|=` is growth", rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'EXEMPT |= {"x"}\n'), 1),
    ("exempt (r2 #3): `.add()` is growth", rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'EXEMPT.add("x")\n'), 1),
    ("exempt (r2 #3): annotated reassignment is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'EXEMPT: set = {"x"}\n'), 1),
    ("exempt (r2 #3): nested reassignment is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'if True:\n    DELEGATE = {"x": "y"}\n'), 1),
    ("exempt (r2 #3): subscript store is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'DELEGATE["x"] = "y"\n') > 0, True),
    ("exempt (r2 #4): a non-literal value fails closed", rr.exemption_growth(RATCHET_BASE, "EXEMPT = 3\n"), 1),
    ("exempt (mgr): walrus is growth", rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + '(EXEMPT := {"x"})\n') > 0, True),
    ("exempt (mgr): for-target is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'for EXEMPT in [{"x"}]:\n    pass\n') > 0, True),
    ("exempt (mgr): import-as is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'from extra import more as EXEMPT\n') > 0, True),
    ("exempt (mgr): aliasing then mutating is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'X = EXEMPT\nX.add("y")\n') > 0, True),
    ("exempt (mgr): with-as is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'with open("f") as DELEGATE:\n    pass\n') > 0, True),
    ("exempt (mgr): a parameter named EXEMPT is growth",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'def f(EXEMPT=None):\n    return EXEMPT\n') > 0, True),
    ("exempt: reads (in, iteration) are not writes",
     rr.exemption_growth(RATCHET_BASE, RATCHET_BASE + 'x = [f for f in EXEMPT if f in DELEGATE]\n'), 0),
    # rename out of the gate set = deletion (manager 12-12); rename within it = touch
    ("pass: gate moved out of the gate set, retired the deletion way", out_rail(), True),
    # Each fail below satisfies the TOUCH rule for the new path (mapped, fixture in the diff, signal
    # found), so the pre-rule code (rename = touch) passed it; only the deletion reading fails it.
    ("touch-only setup passes when moved out is read as a touch", touch_only(head_gates=None), True),
    ("fail: gate moved out without a `delete` SHIP line", touch_only(deletes={}), False),
    ("fail: gate moved out but its fixture kept", touch_only(), False),
    ("fail: gate moved out but still in [gates]",
     touch_only(gmap={"tools/attic/g.py": ["tools/ci/g_test.py"], "tools/ci/g.py": ["tools/ci/g_test.py"]}), False),
    ("fail: gate moved out but still invoked", touch_only(invoked={"tools/ci/g.py": [".github/workflows/ci.yml"]}), False),
    ("pass: rename within the gate set is a touch (mapped + fixture in diff)",
     rail(["tools/ci/g.py", "tools/ci/g2.py", "tools/ci/g_test.py"], gates=REN_GATES,
          gmap={"tools/ci/g2.py": ["tools/ci/g_test.py"]}, dels=dict(REN, head_gates=REN_GATES - {"tools/ci/g.py"})), True),
    ("fail: rename within the gate set without its mapping is still a touch failure",
     rail(["tools/ci/g.py", "tools/ci/g2.py", "tools/ci/g_test.py"], gates=REN_GATES,
          dels=dict(REN, head_gates=REN_GATES - {"tools/ci/g.py"})), False),
    # delegated lists have their own checker
    ("guard: strict_gate_baseline is delegated (strict_gate.py --check-diff)",
     rr.is_guarded("tools/ci/strict_gate_baseline.tsv"), False),
    # diff-requires
    ("pass: no ledger id", rr.diff_requires(["fix: thing"], [KT], NONE)[0], True),
    ("fail: ESC cited, code only", rr.diff_requires(["fix(quests): ESC-41 stuck"], [KT], NONE)[0], False),
    ("pass: ESC cited, integration test in diff", rr.diff_requires(["ESC-41"], [KT, IT], NONE)[0], True),
    ("pass: ESC cited, tool fixture in diff", rr.diff_requires(["ESC-7"], ["tools/ci/g_test.py"], NONE)[0], True),
    ("pass: ESC cited, test_*.py tool fixture", rr.diff_requires(["ESC-7"], ["tools/skills/test_x.py"], NONE)[0], True),
    ("pass: ESC cited, SHIP no-test", rr.diff_requires(["ESC-41"], [KT], SHIP_NT)[0], True),
    ("fail: unit test is not an integration test", rr.diff_requires(["ESC-41"], ["api/x/src/test/kotlin/T.kt"], NONE)[0], False),
    ("fail: SHIP names another key", rr.diff_requires(["see ESC-3, ESC-12"], [KT], SHIP_CI)[0], False),
    ("fail: lower-case esc-41 still counts", rr.diff_requires(["fix esc-41"], [KT], NONE)[0], False),
    ("pass: not a ledger id (ESCAPE-1)", rr.diff_requires(["ESCAPE-1 key"], [KT], NONE)[0], True),
    # scenario-test (v8 V3): a new non-quest content file or module brings an integration test that ran
    ("scenario fail: new handler, no test", sc([FK], [FK])[0], False),
    ("scenario fail: new module (root build.gradle.kts), no test", sc([FB], [FB])[0], False),
    ("scenario: root build.gradle.kts maps to its dirname", rr.scenario_module(FB), "content/skills/fletching2"),
    ("scenario fail: test added in ANOTHER module", sc([FK], [FK, OT])[0], False),
    ("scenario fail: only an integration resource changed", sc([FK], [FK, FR])[0], False),
    ("scenario fail: a file renamed into src/main (--no-renames lists it as added)", sc([FREN], [FREN])[0], False),
    ("scenario pass: test class added", sc([FK], [FK, FT]), (True, sc([FK], [FK, FT])[1], {FM: ["FishingScenarioTest"]})),
    ("scenario pass: existing test class changed", sc([FK], [FK, FT])[0], True),
    ("scenario pass: new module with its test", sc([FB, FK2], [FB, FK2, FT2])[0], True),
    ("scenario pass: quest-only diff", sc([KT], [KT])[0], True),
    ("scenario pass: an existing file changed (known gap: 'adds' only)", sc([], [FK])[0], True),
    ("scenario pass: no-scenario reason", sc([FK], [FK], SHIP_NS)[0], True),
    ("scenario fail: empty no-scenario reason", sc([FK], [FK], rr.parse_ship("no-scenario:   "))[0], False),
    ("scenario fail: SHIP names another key", sc([FK], [FK], SHIP_NT)[0], False),
    ("scenario pass: content/build.gradle.kts is not a module", rr.scenario_module("content/build.gradle.kts"), None),
    ("scenario junit pass: class ran green", sj({FM: ["FishingScenarioTest"]}, {"FishingScenarioTest": (4, 0)})[0], True),
    ("scenario junit fail: empty class (0 testcases)", sj({FM: ["FishingScenarioTest"]}, {"FishingScenarioTest": (0, 0)})[0], False),
    ("scenario junit fail: new module with no integration task (class absent)", sj({FM2: ["NewScenarioTest"]}, {})[0], False),
    ("scenario junit fail: red class", sj({FM: ["FishingScenarioTest"]}, {"FishingScenarioTest": (4, 1)})[0], False),
    ("scenario junit fail: module whose only class is a helper that never ran", sj({FM: ["Helpers"]}, {})[0], False),
    ("scenario: class is package + file stem", rr.scenario_class(FT, {FT: "org.rsmod.content.skills.fishing"}),
     "org.rsmod.content.skills.fishing.FishingScenarioTest"),
    ("scenario junit fail: a same-named class in ANOTHER package ran (no stand-in)",
     sj(sc([FK], [FK, FT], NONE, {FT: "org.rsmod.content.skills.fishing"})[2],
        {"org.rsmod.content.skills.mining.FishingScenarioTest": (3, 0)})[0], False),
    ("scenario junit pass: the qualified class ran",
     sj(sc([FK], [FK, FT], NONE, {FT: "org.rsmod.content.skills.fishing"})[2],
        {"org.rsmod.content.skills.fishing.FishingScenarioTest": (3, 0)})[0], True),
    ("scenario junit fail: ATest ran but BTest (same module) did not", sj({FM: ["ATest", "BTest"]}, {"ATest": (2, 0)})[0], False),
    ("scenario pass + classes kept: no-scenario covers one module, the other's test must still run",
     sc([FK, FK2], [FK, FK2, FT], SHIP_NS), (True, sc([FK, FK2], [FK, FK2, FT], SHIP_NS)[1], {FM: ["FishingScenarioTest"]})),
    ("scenario pass: a non-.kt file added under src/main does not trigger", sc([FM + "/src/main/resources/x.toml"], [])[0], True),
    ("scenario junit pass: helper beside a test that ran", sj({FM: ["Helpers", "FishingScenarioTest"]}, {"FishingScenarioTest": (2, 0)})[0], True),
]

# ratchet-guard names rows (Ryan 2026-12-23, manager: a reviewer approves rows, not a count): `ratchet-guard: <list>: <key>: <why>`.
GAPS = "tools/ci/full_runner_gaps_baseline.txt"
ANIM = "tools/quest-check/npc_anim_skeletons_allow.tsv"
STAGE = "tools/quest-check/stage_invisible_baseline.tsv"
GAP_ROWS = ["questa\trow one", "questb\trow two"]
WHY = "real gap, tracked in ESC-12 with its own test"


def rg(added_rows, ship_lines, counts=None):
    """ratchet_guard's verdict on lists that gained these rows, with a SHIP of these lines."""
    counts = counts or {p: len(r) for p, r in added_rows.items()}
    return rr.ratchet_guard(rr.AddedLines(counts, added_rows), rr.parse_ship("\n".join(ship_lines)))[0]


CASES += [
    ("verify on git: the SHIP that names the row d adds passes ratchet-guard", NAMED_D, []),
    ("verify on git: a reason that names no row fails ratchet-guard", [p.split(":")[0] for p in GENERAL_D], ["ratchet-guard"]),
    ("ratchet-guard pass: each added row named by list and row id (an unknown list: all its columns)",
     rg({GAPS: GAP_ROWS}, [f"ratchet-guard: {GAPS}: questa | row one: {WHY}", f"ratchet-guard: {GAPS}: questb | row two: {WHY}"]), True),
    ("ratchet-guard fail: one added row not named (a count of two, one name)",
     rg({GAPS: GAP_ROWS}, [f"ratchet-guard: {GAPS}: questa | row one: {WHY}"]), False),
    ("ratchet-guard fail: only a general reason, no row named", rg({GAPS: GAP_ROWS}, [f"ratchet-guard: {WHY}"]), False),
    ("ratchet-guard fail: the row named in another list", rg({GAPS: GAP_ROWS[:1]}, [f"ratchet-guard: {ANIM}: questa | row one: {WHY}"]), False),
    ("ratchet-guard fail: an unknown list's row named by its first column only (the key, not the row)",
     rg({GAPS: GAP_ROWS[:1]}, [f"ratchet-guard: {GAPS}: questa: {WHY}"]), False),
    ("ratchet-guard fail: a row named with a reason under 10 characters", rg({GAPS: GAP_ROWS[:1]}, [f"ratchet-guard: {GAPS}: questa | row one: ok"]), False),
    ("ratchet-guard fail: growth whose rows nobody read (a plain count)",
     rr.ratchet_guard({GAPS: 2}, rr.parse_ship(f"ratchet-guard: {GAPS}: questa | row one: {WHY}"))[0], False),
    ("ratchet-guard pass: a known list names its row by its exact columns (npc | field)",
     rg({ANIM: ["duke_sucellus_awake\tdeath_anim\tno frame data"]}, [f"ratchet-guard: {ANIM}: duke_sucellus_awake | death_anim: {WHY}"]), True),
    ("ratchet-guard fail (R1): a known list's row named by its key alone",
     rg({ANIM: ["duke_sucellus_awake\tdeath_anim\tno frame data"]}, [f"ratchet-guard: {ANIM}: duke_sucellus_awake: {WHY}"]), False),
    ("ratchet-guard fail: the known list's row named by another column",
     rg({ANIM: ["duke_sucellus_awake\tdeath_anim\tno frame data"]}, [f"ratchet-guard: {ANIM}: death_anim: {WHY}"]), False),
    ("ratchet-guard fail (R1): four rows of one quest, one naming line",
     rg({STAGE: [f"Cold War\t{v}\t1,1,0\tx" for v in (10, 20, 30, 40)]}, [f"ratchet-guard: {STAGE}: Cold War | 10 | 1,1,0: {WHY}"]), False),
    ("ratchet-guard pass: four rows of one quest, a line for each",
     rg({STAGE: [f"Cold War\t{v}\t1,1,0\tx" for v in (10, 20, 30, 40)]},
        [f"ratchet-guard: {STAGE}: Cold War | {v} | 1,1,0: {WHY}" for v in (10, 20, 30, 40)]), True),
    ("ratchet-guard fail: two rows with the same id, one line (a line names one row)",
     rg({STAGE: ["Cold War\t10\t1,1,0\tx", "Cold War\t10\t1,1,0\ty"]}, [f"ratchet-guard: {STAGE}: Cold War | 10 | 1,1,0: {WHY}"]), False),
    ("ratchet-guard pass: comments only added, a general reason", rg({GAPS: []}, [f"ratchet-guard: {WHY}"], {GAPS: 2}), True),
    ("ratchet-guard fail: comments only added, no reason", rg({GAPS: []}, [], {GAPS: 2}), False),
    ("added_rows: + lines per file, a changed row too; comments, blank lines and the header left out",
     rr.list_keys.added_rows("\n".join([
         f"diff --git a/{GAPS} b/{GAPS}", f"--- a/{GAPS}", f"+++ b/{GAPS}", "@@ -1 +1 @@", "-questa\told", "+questa\tnew", "+# a comment", "+",
         f"diff --git a/{ANIM} b/{ANIM}", "new file mode 100644", "--- /dev/null", f"+++ b/{ANIM}", "@@ -0,0 +1 @@", "+npc\tdeath_anim\twhy",
         "diff --git a/gone.tsv b/gone.tsv", "--- a/gone.tsv", "+++ /dev/null", "@@ -1 +0,0 @@", "-x"])),
     {GAPS: ["questa\tnew"], ANIM: ["npc\tdeath_anim\twhy"]}),
    ("ratchet-guard fail: a line for row `a | b:c` (a cell holding ': ') does not name row `a | b`",
     rg({GAPS: ["questa\tb"]}, [f"ratchet-guard: {GAPS}: questa | b:c: {WHY}"]), False),
    ("ratchet-guard pass: a cell holding ': ' is named with ':' (one line, one row)",
     rg({GAPS: ["questa\tb: c"]}, [f"ratchet-guard: {GAPS}: questa | b:c: {WHY}"]), True),
    ("ratchet-guard fail: a lone carriage return inside an added row can never be named",
     rg(rr.list_keys.added_rows("\n".join([f"diff --git a/{ANIM} b/{ANIM}", f"--- a/{ANIM}", f"+++ b/{ANIM}", "@@ -1,0 +2 @@",
                                           "+duke\tzz_anim\tnote\rvardorvis\t*\tsneaked"])),
        [f"ratchet-guard: {ANIM}: duke | zz_anim: {WHY}"]), False),
    ("added_rows: a lone carriage return keeps the line whole, a comment too; a CRLF end is dropped",
     rr.list_keys.added_rows("\n".join([f"diff --git a/{GAPS} b/{GAPS}", f"--- a/{GAPS}", f"+++ b/{GAPS}", "@@ -1,0 +1,3 @@",
                                        "+# note\rquestz\trow", "+questb\tcrlf\r", "+a\rb\r"])),
     {GAPS: ["# note\rquestz\trow", "questb\tcrlf", "a\rb"]}),
    ("added_rows (R5): an added row that starts with '++ ' stays a row, and the rows after it too",
     rr.list_keys.added_rows("\n".join([
         f"diff --git a/{GAPS} b/{GAPS}", f"--- a/{GAPS}", f"+++ b/{GAPS}", "@@ -1,0 +1,2 @@", "+++ b/odd\trow", "+questb\tafter"])),
     {GAPS: ["++ b/odd\trow", "questb\tafter"]}),
]


# B1 (12-24): the tools-only list and the standard set need their fixture in the same diff, like a gate script.
TO_LIST, TO_SET, TO_TEST = "tools/ci/tools_only_paths.tsv", "tools/ci/standard_set.txt", "tools/ci/tools_only_test.py"
TO_GMAP = {TO_LIST: [TO_TEST], TO_SET: [TO_TEST]}
TO_FIX = {TO_TEST: "TOOLS-ONLY-FIXTURES cases="}
TO_FOUND = {"TOOLS-ONLY-FIXTURES cases=": True}
NP_GMAP = {"tools/ci/notice_places_allow.tsv": ["tools/ci/op_new_test.py"]}
NP_FIX = {"tools/ci/op_new_test.py": "OP-NEW-FIXTURES cases="}
NP_FOUND = {"OP-NEW-FIXTURES cases=": True}
CASES += [
    ("gate data: the tools-only list changed alone (the reviewer's flip) is red",
     rail([TO_LIST], gmap=TO_GMAP, fixtures=TO_FIX, found=TO_FOUND), False),
    ("gate data: the standard set changed alone is red", rail([TO_SET], gmap=TO_GMAP, fixtures=TO_FIX, found=TO_FOUND), False),
    ("gate data: the list with its pinned test in the diff passes",
     rail([TO_LIST, TO_TEST], gmap=TO_GMAP, fixtures=TO_FIX, found=TO_FOUND), True),
    ("gate data: an unmapped list is red (no fixture to ask)", rail([TO_LIST, TO_TEST], gmap={}, fixtures=TO_FIX, found=TO_FOUND), False),
    ("gate data: its fixture's signal missing from boot is red",
     rail([TO_LIST, TO_TEST], gmap=TO_GMAP, fixtures=TO_FIX, found={}), False),
    ("gate data: the list needs the ci-rail line too",
     rail([TO_LIST, TO_TEST], ship=rr.parse_ship(""), gmap=TO_GMAP, fixtures=TO_FIX, found=TO_FOUND), False),
    ("gate data (3.5): the boss-notice places list changed alone is red; with op_new_test.py in the diff it passes",
     (rail(["tools/ci/notice_places_allow.tsv"], gmap=NP_GMAP, fixtures=NP_FIX, found=NP_FOUND),
      rail(["tools/ci/notice_places_allow.tsv", "tools/ci/op_new_test.py"], gmap=NP_GMAP, fixtures=NP_FIX, found=NP_FOUND)),
     (False, True)),
    ("gate data: the real features.toml maps every file of GATE_DATA (the places list too)",
     all(rr.tomllib.loads(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "features.toml"), encoding="utf-8")
         .read())["gates"].get(p) for p in rr.GATE_DATA), True),
    # S2 (12-24): a new tools row (or a full row turned tools) is an allow-list row: named, like a grown baseline row
    ("ratchet-guard S2 fail: a new tools row, with no ratchet-guard line at all",
     rg({TO_LIST: ["tools\ttools/ci/new.py\treads only"]}, []), False),
    ("ratchet-guard S2 fail: a new tools row, a general reason only",
     rg({TO_LIST: ["tools\ttools/ci/new.py\treads only"]}, [f"ratchet-guard: {WHY}"]), False),
    ("ratchet-guard S2 pass: a new tools row named by its columns",
     rg({TO_LIST: ["tools\ttools/ci/new.py\treads only"]}, [f"ratchet-guard: {TO_LIST}: tools | tools/ci/new.py | reads only: {WHY}"]), True),
    ("ratchet-guard S2 fail: a full row turned tools (the reviewer's flip): its new tools row needs its own line",
     rg({TO_LIST: ["tools\t.github/workflows/core-ci.yml\tr"]}, [f"ratchet-guard: {WHY}"]), False),
    ("ratchet-guard S2 fail: a row of another class (`tool`) is not a full row, so it is named too (fail closed)",
     rg({TO_LIST: ["tool\ttools/ci/new.py\tr"]}, [f"ratchet-guard: {WHY}"]), False),
    ("ratchet-guard S2 pass: only a full row added (stricter): no ratchet-guard line needed",
     rg({TO_LIST: ["full\ttools/ci/new_gate.py\tdecides"]}, []), True),
    ("ratchet-guard S2 pass: comments only added to the list, no line needed", rg({TO_LIST: []}, [], {TO_LIST: 2}), True),
]
TO_VERIFY = tools_list_through_verify()
CASES += [
    ("B2 verify on git: a new tools row named in the SHIP passes (verify reads the list's rows)",
     TO_VERIFY["tools row, named"], (True, ["tools\ttools/ci/new.py\treads only"])),
    ("B2 verify on git: a new tools row with a general reason only fails",
     TO_VERIFY["tools row, a general reason only"][0], False),
    ("B2 verify on git: a new tools row with no ratchet-guard line fails", TO_VERIFY["tools row, no line"][0], False),
    ("B2 verify on git: only a full row added passes with no line", TO_VERIFY["full row only, no line"][0], True),
    ("B2 verify on git: comments only added pass with no line (read, no rows)", TO_VERIFY["comments only, no line"], (True, [])),
    ("ratchet-guard S2 fail: the list grew, its rows unread (fail closed)",
     rr.ratchet_guard(rr.AddedLines({TO_LIST: 1}, {}), rr.parse_ship(f"ratchet-guard: {WHY}"))[0], False),
    ("ratchet-guard S2 fail: a tools row and a full row added, only the full row named",
     rg({TO_LIST: ["full\ttools/ci/g.py\tr", "tools\ttools/ci/n.py\tr"]}, [f"ratchet-guard: {TO_LIST}: full | tools/ci/g.py | r: {WHY}"]), False),
    ("ratchet-guard S2 pass: a tools row and a full row added, the tools row named (the full row needs no line)",
     rg({TO_LIST: ["full\ttools/ci/g.py\tr", "tools\ttools/ci/n.py\tr"]}, [f"ratchet-guard: {TO_LIST}: tools | tools/ci/n.py | r: {WHY}"]), True),
    # S1 (12-24): ci-rail takes any one mapped fixture, so a second name (release_plan_test.py) let "list flipped + a
    # comment in release_plan_test.py" pass. The list and the set map to the file that pins them, alone.
    ("gate data S1: the real features.toml maps the list and the set to tools_only_test.py alone",
     [rr.tomllib.loads(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "features.toml"), encoding="utf-8")
      .read())["gates"].get(p) for p in (TO_LIST, TO_SET)], [[TO_TEST], [TO_TEST]]),
    ("gate data S1: the list with only release_plan_test.py beside it is red under the real map",
     rail([TO_LIST, "tools/ci/release_plan_test.py"], gmap={p: v for p, v in rr.tomllib.loads(open(os.path.join(
         os.path.dirname(os.path.abspath(__file__)), "features.toml"), encoding="utf-8").read())["gates"].items()},
          fixtures=dict(TO_FIX, **{"tools/ci/release_plan_test.py": "RELEASE-PLAN-FIXTURES cases="}),
          found=dict(TO_FOUND, **{"RELEASE-PLAN-FIXTURES cases=": True})), False),
]


def main():
    good_n = 0
    for name, got, want in CASES:
        good = got == want
        good_n += good
        print(f"{'ok  ' if good else 'BAD '} {name}" + ("" if good else f": got {got!r}, want {want!r}"))
    print(f"RAIL-ROWS-FIXTURES cases={len(CASES)} ok={good_n}")
    return 0 if good_n == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
