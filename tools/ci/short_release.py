#!/usr/bin/env python3
"""May this release skip its release run? (Ryan 2026-12-20, 18:27: "skip the release run when the short runs passed".)

A release (integ/**) is `short` only when every one of these holds; otherwise it runs today's affected or full plan:
  1. the release line is origin/main plus merges only, and every merge is clean: `git show --remerge-diff` of each is
     empty, so no conflict was resolved by hand and nothing came in that no item brought;
  2. no changed file is the test harness or runner, CI, a gate, or core code (affected_tests' core list): see BLOCKED.
     An exception list (a name ending _allow, _baseline or allowlist, .tsv or .txt) under tools/quest-check/ or in
     the in-game tests' resources that only loses rows is allowed; a truth or reference list never is;
  2b. (Ryan 2026-12-23) such a list under tools/quest-check/ that grew is allowed too when every row it gains (a changed
     row counts as gained) is for this release's own boss or quest: the list is one tools/ci/list_keys.py knows, the row
     names exactly one thing (no wildcard), its key is an npc of a boss spec this release changes or a quest (name or
     package) whose files it changes (what a file says: a comment owns nothing; a package that declares two quests owns
     neither), and the trailer block (last paragraph) of a commit of the release, an item's or a release merge's, has a
     line for that row: `Baseline-Grow: <list>: <row id>: <why>`, the row id its exact columns joined by " | "
     (list_keys.row_id), one line per row. The review names the same rows in its SHIP (rail_rows' ratchet-guard).
     Another boss or quest, an unknown list, a script or a missing trailer line: the release run. CI judges this with
     main's copy of tools/ci (batch-boot rail-gate), so a release cannot widen the rule for itself;
  2c. (Ryan 2026-12-23) tools/ci/sweeps.tsv, though on the core list, is allowed when the release only adds rows to it
     (no row deleted or changed, no comment or header line) and every test class an added row names (a trigger row's
     tests column, or a `- - <Test> <reason>` row) has its *Test.kt added by this release (absent at the base) and ran
     green in the release's own focused run (the newest finished one on its files decides; its JUnit XML is read).
     Anything else, or anything that cannot be read: the release run;
  3. every item (a merge parent that is not on origin/main, read from the commits, never from a list) and the release
     commit itself have a green focused run (focused-integ.yml) and a green strict run (strict-quests.yml) on their own
     sha or on a commit with the same tree (12-23, release-10min): every run on those files counts, from any branch, of
     the last RUN_DAYS days (GitHub's REST list, one search per day, each read in full or "not short"). A red one stands
     until green runs that STARTED after it finished cover what it ran (its key job's WHAT line: the same modules and
     patterns, or the whole module; for strict the same quests, warm-up and seeds, or all quests); a red whose WHAT line
     can't be read stands. A run on those files still queued or running: not short yet. Cancelled runs say nothing; a
     rerun counts as red when an earlier attempt was red and the latest isn't green;
  4. the newest finished daily full run on main is green, and less than 48 hours old. Stricter than daily.py, which
     passes over a daily run that broke without test results: here that one is not green, so the release run runs.
     (12-25) A red one (not older than 48 hours) is stood in for by a green full release run on main's current tree,
     created after it (daily.full_proof: full_count.judge's reading plus FAILURES 0); the reason names the proof.
  5. (12-23) the release commit's focused results, all its counting green focused runs together, hold every class
     affected_tests.py picks for base..release with at least one test run and none red (verify_logic.selection_problems,
     the same judgment verify.py makes at the merge); a class switched off in CI (verify_logic.SWITCHED_OFF:
     StrictQuestReportTest, the strict run's own report) may be missing. affected_tests saying mode=full: not short.
The ticket and the reviews (SHIPs) live on the laptop, where CI can't see them: verify.py checks those before a merge.
Anything that can't be checked means "not short", never the smaller plan.

Usage: python3 -I tools/ci/short_release.py <rev> [base, default origin/main]   exit 0 short, 1 not short
"""
import json
import re
import os
import subprocess
import sys
import tomllib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gh_logs  # noqa: E402
import list_keys  # noqa: E402
import tools_only  # noqa: E402
import verify_logic  # noqa: E402  (pure: the focused run's artifact name)

REPO = "theryanct/rsmod"
WORKFLOWS = ("focused-integ.yml", "strict-quests.yml")
RED = ("failure", "timed_out", "startup_failure", "action_required")
# Rule 2, besides affected_tests' core list (engine, api/testing, the build, the test choice and the parts).
BLOCKED = (
    (".github/", "CI"),
    ("tools/ci/", "CI and its gates"),
    ("tools/rail/", "the gates"),
    ("tools/quest-check/", "the quest gates"),
    ("tools/quests/", "the quest tools the gates use"),
)
SHRINK_ONLY_OK = ("tools/quest-check/",)
# Only exception lists may lose rows without counting: an allow list or a baseline. A truth or reference list
# (qh_steps.tsv, client_shared_vars.txt, quest_end_states.tsv, ...) that loses rows makes a gate weaker.
EXCEPTION_LIST = re.compile(r"[_-](allow|baseline|allowlist)\.(tsv|txt)$")


SWEEPS = "tools/ci/sweeps.tsv"
TEST_CLASS = re.compile(r"^[A-Z]\w*Test$")


def blocked(changes, core, row_problems=None, sweeps_problems=None, tools_only_mode=None):
    """changes: [(path, added lines, deleted lines)] (None for a binary file); core: [(prefix, why)];
    row_problems(path) -> [why]: rule 2b for a quest gate's exception list that grew ([] = every new row is fine);
    sweeps_problems() -> [why]: rule 2c for tools/ci/sweeps.tsv ([] = its new rows are fine).
    tools_only_mode(paths) -> (mode, reasons): tools_only.classify. When it says "tools" for the whole diff, no file
    is blocked: a tools-only release (#1531, 12-24) is short with the standard test set, which affected_tests picks.
    It never shortens a diff with one path it does not call tools; without it, every rule stands as before.
    -> [(path, why)] of the files that need the release run."""
    if tools_only_mode is not None and changes and tools_only_mode([p for p, _, _ in changes])[0] == "tools":
        return []
    out = []
    for path, added, deleted in changes:
        why = next((w for p, w in core if path == p or (p.endswith("/") and path.startswith(p))), None)
        if path == SWEEPS and sweeps_problems is not None:
            problems = sweeps_problems()
            if problems:
                out.append((path, "; ".join(problems)))
            continue  # rule 2c decides this file alone (core list and BLOCKED both)
        if why is None:
            why = next((w for p, w in BLOCKED if path.startswith(p)), None)
            if why and path.startswith(SHRINK_ONLY_OK) and EXCEPTION_LIST.search(path) and added == 0 and deleted:
                why = None  # a shrink-only list that only shrank: stricter, not looser
            elif why and path.startswith(SHRINK_ONLY_OK) and EXCEPTION_LIST.search(path) and added and row_problems:
                problems = row_problems(path)
                why = "; ".join(problems) if problems else None  # rule 2b: rows for this release's own bosses and quests
        if why is None and "/src/integration/" in path and not path.endswith("Test.kt"):
            shrank = "/src/integration/resources/" in path and EXCEPTION_LIST.search(path) and added == 0 and deleted
            why = None if shrank else "the test harness (in-game test code or data that is not a test class)"
        if why:
            out.append((path, why))
    return out


def trailer_block(message):
    """The lines of a commit message's trailer block: its last paragraph, never the subject's."""
    parts = [x for x in re.split(r"\n[ \t]*\n", message.strip().replace("\r", "")) if x.strip()]
    return parts[-1].splitlines() if len(parts) > 1 else []


def rows_verdict(path, rows, subjects, messages):
    """Rule 2b (Ryan 2026-12-23), with no git. rows: what the release adds to [path], a changed row too
    (list_keys.added_rows); subjects: {"npc" | "quest" | "quest_dir": set} of what this release changes (subjects());
    messages: the commit messages of the release's commits, merges too. -> [why]; [] = these rows need no
    release run. Each row must be a list_keys.KEYED one, name exactly one thing (no wildcard), be about an npc of a
    boss spec or a quest this release changes (its key, list_keys.row_key), and be named by its own trailer line
    `Baseline-Grow: <path>: <row id>: <why>` (list_keys.row_id: the row's exact columns, one line per row)."""
    if path not in list_keys.KEYED:
        return [f"{path}: not a list whose rows name their boss or quest (tools/ci/list_keys.py)"]
    if not rows:
        return [f"{path}: grew, but the diff shows no row"]
    kind = list_keys.KEYED[path][2]
    lines = [x for m in messages for x in trailer_block(m)]
    out, ok = [], []
    for row in rows:
        problem, key = list_keys.row_problem(path, row), list_keys.row_key(path, row)
        if problem:
            out.append(problem)
        elif key not in subjects.get(kind, ()):
            out.append(f"{path}: {key!r} is no {list_keys.KINDS[kind]} this release changes")
        else:
            ok.append(row)
    for rid in list_keys.unnamed(lines, "Baseline-Grow:", path, ok):
        out.append(f"{path}: no `Baseline-Grow: {path}: {rid}: <why>` trailer line in a commit of the release")
    return out


QUEST_PKG = re.compile(r"^content/quests/src/main/(?:kotlin|resources)/org/rsmod/content/quests/([^/]+)/")
QUEST_KT = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
NOT_QUESTS = {"framework", "npcs"}  # shared code and townsfolk, no quest of their own
BOSS_SPEC = re.compile(r"^content/bosses/specs/(?!schema\.toml$)[^/]+\.toml$")
QUEST_SPEC = re.compile(r"^content/quests/specs/([^/]+)\.toml$")
DECL = re.compile(r'^\s*name\s*=\s*"([^"]+)"\s*,?\s*$', re.M)  # stage_invisible.quest_files' declaration
SPEC_REF = re.compile(r'\bSPEC\s*=\s*"([^"]+)"')


def meaning(path, text):
    """What a file says, for subjects(): parsed TOML, else its lines without blank ones and comments (Kotlin // and
    KDoc/block lines, # in data files). A missing file says nothing (so a new comment-only file changes nothing);
    TOML that does not parse is None, which differs from any parsed value."""
    if text is None:
        return {} if path.endswith(".toml") else []
    if path.endswith(".toml"):
        try:
            return tomllib.loads(text)
        except tomllib.TOMLDecodeError:
            return None
    marks = ("//", "/*", "*") if path.endswith((".kt", ".kts", ".java")) else ("#",)
    return [x.strip() for x in text.splitlines() if x.strip() and not x.strip().startswith(marks)]


def subjects(paths, show, files_under, show_base):
    """What a release with these changed [paths] is about: {"npc": the npcs of the boss specs it changes (main, variants,
    spawns_as), "quest": the names of the quests it changes, "quest_dir": their packages}. show(path) / show_base(path)
    -> the text at the release / at its base, None if absent; files_under(dir) -> paths at the release.
    A file counts only when what it says changes (meaning(): a comment or a blank line owns nothing). A quest changes
    when a file of its package or its spec does; a package that declares more than one quest name (or an npc's
    `name = "..."` that reads like one) owns none of them, so its rows need the release run."""
    def changed(p):
        return meaning(p, show(p)) != meaning(p, show_base(p))

    npcs, dirs, specs = set(), set(), set()
    for p in paths:
        if not changed(p):
            continue
        if BOSS_SPEC.match(p):
            npc = (meaning(p, show(p)) or {}).get("npc", {})
            for k in ("main", "variants", "spawns_as"):
                v = npc.get(k)
                npcs.update(x for x in (v if isinstance(v, list) else [v]) if isinstance(x, str) and x)
        m = QUEST_PKG.match(p)
        if m and m.group(1) not in NOT_QUESTS:
            dirs.add(m.group(1))
        m = QUEST_SPEC.match(p)
        if m:
            specs.add(m.group(1))
    lone = set(specs)  # specs no package loads: a spec-only quest
    for s in sorted(specs):
        for f in files_under(QUEST_KT):  # the package that loads this spec counts as changed too
            if f.endswith(".kt") and f'SPEC = "{s}"' in (show(f) or ""):
                d = f[len(QUEST_KT):].split("/")[0]
                lone.discard(s)
                if d not in NOT_QUESTS:
                    dirs.add(d)
    names, owned = set(), set()
    for d in sorted(dirs):
        declared, refs = set(), set()
        for f in files_under(QUEST_KT + d + "/"):
            if f.endswith(".kt"):
                text = show(f) or ""
                declared.update(DECL.findall(text))
                refs.update(SPEC_REF.findall(text))
        for s in sorted(refs):
            declared.update(DECL.findall(show(f"content/quests/specs/{s}.toml") or ""))
        if len(declared) == 1:
            names |= declared
            owned.add(d)
    for s in sorted(lone):
        declared = set(DECL.findall(show(f"content/quests/specs/{s}.toml") or ""))
        if len(declared) == 1:
            names |= declared
    return {"npc": npcs, "quest": names, "quest_dir": owned}


def row_rules(base, head, paths):
    """row_problems(path) for blocked(): rule 2b on the real diff and commits of base..head."""
    blobs = {}

    def show(p):
        if p not in blobs:
            r = subprocess.run(["git", "show", f"{head}:{p}"], capture_output=True, text=True, encoding="utf-8", errors="replace")
            blobs[p] = r.stdout if r.returncode == 0 else None
        return blobs[p]

    listed = {}

    def files_under(d):
        if d not in listed:
            listed[d] = git("-c", "core.quotePath=false", "ls-tree", "-r", "--name-only", head, "--", d).splitlines()
        return listed[d]

    def show_base(p):
        r = subprocess.run(["git", "show", f"{base}:{p}"], capture_output=True, text=True, encoding="utf-8", errors="replace")
        return r.stdout if r.returncode == 0 else None

    found = subjects(paths, show, files_under, show_base)
    # Every commit of the release, merges too: a release merge may carry the trailer for an item that has none.
    messages = git("log", "--format=%B%x00", f"{base}..{head}").split("\0")

    def problems(path):
        rows = list_keys.added_rows(git_raw("-c", "core.quotePath=false", "diff", "-U0", "--text", "--no-renames", "--no-color",
                                        "--src-prefix=a/", "--dst-prefix=b/", base, head, "--", path)).get(path, [])
        return rows_verdict(path, rows, found, messages)
    return problems


def sweeps_verdict(diff, new_tests, ran):
    """Rule 2c, with no git or gh. diff: `git diff -U0` of tools/ci/sweeps.tsv; new_tests: the class names of the
    *Test.kt files the release adds; ran: {class: (tests that ran, failures+errors)} of the release's focused run, or
    None when it could not be read. -> [why]; [] = the new rows need no release run."""
    tests, out = sweeps_form(diff, new_tests)
    for x in tests:
        if ran is None:
            out.append(f"{SWEEPS}: {x}: the release's focused run could not be read")
        elif ran.get(x, (0, 0))[0] < 1 or ran.get(x, (0, 0))[1]:
            out.append(f"{SWEEPS}: {x} did not run green in the release's focused run")
    return out


def sweeps_form(diff, new_tests):
    """Rule 2c's form, the one condition affected_tests.py also reads (#1530 item 9): every line of the diff is an added,
    well-formed row, and every test it names is a class this change adds. -> ([those test classes], [why]); [] = only
    such rows. A deleted, changed or commented line, or a row for a test that exists already, is a why."""
    out, rows, header = [], [], True
    lines = diff.split("\n")
    for i, line in enumerate(lines):
        if line.startswith("@@"):
            header = False
        elif header or line.startswith("\\") or (not line and i == len(lines) - 1):
            continue
        elif line.startswith("-"):
            out.append(f"{SWEEPS}: a row deleted or changed ({line[1:][:60]!r})")
        elif line.startswith("+"):
            row = line[1:]
            row = row[:-1] if row.endswith("\r") else row
            if "\r" in row:
                out.append(f"{SWEEPS}: a carriage return inside an added line ({row[:60]!r})")
            elif not list_keys.is_row(row):
                out.append(f"{SWEEPS}: a comment or blank line changed ({row[:60]!r})")
            else:
                rows.append(row)
        else:
            out.append(f"{SWEEPS}: a line in the diff that is neither added nor removed ({line[:60]!r})")
    if header:
        out.append(f"{SWEEPS}: changed, but its diff could not be read")
    if not rows and not out:
        out.append(f"{SWEEPS}: changed, but no row was added")
    named = []
    for row in rows:
        problem = sweeps_row_problem(row)
        if problem:
            out.append(f"{SWEEPS}: row {row[:60]!r}: {problem}")
            continue
        for x in row.split("\t")[2].split(","):
            if x not in new_tests:
                out.append(f"{SWEEPS}: {x} is no test class this release adds")
            else:
                named.append(x)
    return named, out


def sweeps_form_at(base, head):
    """sweeps_form on the real diff base..head and the test classes it adds (git in the current directory)."""
    diff = git_raw("diff", "-U0", "--no-renames", "--no-color", base, head, "--", SWEEPS)
    added = git("-c", "core.quotePath=false", "diff", "--name-only", "--no-renames", "--diff-filter=A", base, head).splitlines()
    new_tests = new_test_classes(added, git("-c", "core.quotePath=false", "ls-tree", "-r", "--name-only", base).splitlines(),
                                 lambda n: subprocess.run(["git", "grep", "-q", "-E", rf"class[[:space:]]+{n}([^[:alnum:]_]|$)", base, "--", "*.kt"]).returncode != 1)
    return diff, new_tests, sweeps_form(diff, new_tests)


def sweeps_row_problem(row):
    """None when affected_tests.sweeps() reads this row as it is meant, else why not: four cells, a reason, a pattern
    and an `only if` that compile; a `- -` row names one class, a trigger row its classes once each, no spaces."""
    cells = row.split("\t")
    if len(cells) != 4:
        return "not `pattern<TAB>only if<TAB>Test,...<TAB>reason`"
    path, only, tests, why = cells
    if not why.strip():
        return "no reason"
    names = [tests] if path == "-" else tests.split(",")
    if not all(TEST_CLASS.match(x) for x in names) or len(set(names)) != len(names):
        return "the tests cell is not one class, or classes once each with no spaces"
    if path == "-":
        return None if only == "-" else "a `- -` row has `-` as its only-if"
    where, _, rx = only.partition(" ")
    if where not in ("file", "line", "-") or bool(rx) != (where != "-"):
        return "the only-if is not `-`, `file <pattern>` or `line <pattern>`"
    try:
        re.compile(path)
        re.compile(rx)
    except re.error as e:
        return f"a pattern that does not compile ({e})"
    return None


def junit_ran(d):
    """{class (last name part): (tests that ran, failures+errors)} of the TEST-*.xml files under [d]."""
    import glob
    import xml.etree.ElementTree as ET
    counts = {}
    for f in glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
        root = ET.parse(f).getroot()
        for s in [root] if root.tag == "testsuite" else root.iter("testsuite"):
            c = s.get("name", "").split(".")[-1]
            t0, r0 = counts.get(c, (0, 0))
            counts[c] = (t0 + int(s.get("tests", 0)) - int(s.get("skipped", 0)),
                         r0 + int(s.get("failures", 0)) + int(s.get("errors", 0)))
    return counts


def gh_download(run_id, name, d):
    subprocess.run(["gh", "run", "download", str(run_id), "-R", REPO, "-n", name, "-D", d], capture_output=True, text=True)


def focused_ran(runs, tree, trees=None, download=gh_download, units=None, attempt_of=None):
    """The JUnit counts of every counting green focused run on commits with this tree together (run_verdict's rule),
    or None when run_verdict says no, or a green run's own XML can't be read (fail closed).
    trees(sha) -> tree (tree_of); download(run id, artifact name, dir) puts the run's XML there; units(run) -> what it ran
    (default: its key job's WHAT line from GitHub)."""
    import tempfile
    units = units or (lambda r: run_units("focused-integ.yml", what_of(r["databaseId"])))
    ok, _, greens = run_verdict(runs, trees or tree_of, tree, units, attempt_of)
    if not ok:
        return None
    counts = {}
    for r in greens:
        name = verify_logic.focused_artifact(r["headSha"], r.get("attempt"))
        if not name:
            return None
        d = tempfile.mkdtemp(prefix="short-focused-")
        download(r["databaseId"], name, d)
        c = junit_ran(d)
        if not c:
            return None
        for k, (n, bad) in c.items():
            n0, b0 = counts.get(k, (0, 0))
            counts[k] = (n0 + n, b0 + bad)
    return counts or None


def new_test_classes(added, base_files, declared_at_base):
    """The test classes a release really adds: an added in-game *Test.kt (under /src/integration/) whose name no .kt
    at the base has as its file name, and no .kt at the base declares as a class. A moved test, or a same-named file
    elsewhere, is no new one. declared_at_base(name) -> True when some .kt at the base declares `class <name>`
    (or that could not be read)."""
    out = set()
    base_names = {os.path.basename(f) for f in base_files if f.endswith(".kt")}
    for f in added:
        name = os.path.basename(f)[:-3]
        if "/src/integration/" not in f or not f.endswith("Test.kt") or not TEST_CLASS.match(name):
            continue
        if f"{name}.kt" in base_names or declared_at_base(name):
            continue
        out.add(name)
    return out


def sweeps_rule(base, head, focused_runs):
    """sweeps_problems() for blocked(): rule 2c on the real diff, the added test files and the focused run."""
    def problems():
        diff, new_tests, _ = sweeps_form_at(base, head)
        return sweeps_verdict(diff, new_tests, focused_ran(focused_runs, tree_of(head)))
    return problems


def run_units(workflow, what):
    """What a run covered, from its WHAT line, as (scope, pattern) pairs; pattern "" = all of that scope. None: unknown.
    focused-integ.yml "modules|tests": (module, --tests pattern); strict-quests.yml "filter|warm_up|order_seed|ambient_seed":
    (warm_up|order_seed|ambient_seed, quest filter part)."""
    if what is None or "|" not in what:
        return None
    head, rest = what.split("|", 1)
    if workflow == "focused-integ.yml":
        pats = [p.strip() for p in rest.split(",") if p.strip()] or [""]
        return {(m, p) for m in head.split() for p in pats} or None
    if workflow == "strict-quests.yml":
        return {(rest, n.strip()) for n in head.split(",") if n.strip()} or {(rest, "")}
    return None


def covers(need, got):
    """Every (scope, pattern) of [need] is in [got], exactly or as all of its scope. Never by a guess at what a pattern matches."""
    return all((s, p) in got or (s, "") in got for s, p in need)


def run_verdict(runs, tree_of, tree, units=None, attempt_of=None):
    """runs: one workflow's runs {databaseId, headSha, status, conclusion, createdAt, updatedAt, attempt, tree (may be
    missing)}; tree_of(sha) -> tree or None; units(run) -> what it covered (run_units) or None; attempt_of(run id, n) ->
    that attempt's conclusion. -> (ok, text, the green runs that count, newest first).
    On commits with this tree: anything unfinished waits (not ok); a red run stands until green runs that started after
    it finished cover what it ran (units); a red whose units can't be read stands; cancelled runs say nothing. Without
    units every red stands."""
    on = [earlier_red(r, attempt_of) for r in runs if (r.get("tree") or tree_of(r["headSha"])) == tree]
    for r in on:
        if r["status"] != "completed":
            return False, f"run {r['databaseId']} on {r['headSha'][:9]} is {r['status']}: not finished", []
    greens = sorted((r for r in on if r["conclusion"] == "success"),
                    key=lambda r: (r.get("updatedAt") or "", r["databaseId"]), reverse=True)
    for red in (r for r in on if r["conclusion"] in RED):
        need, ended = (units(red) if units else None), red.get("updatedAt") or ""
        if need is None or not ended:
            return False, f"run {red['databaseId']} on {red['headSha'][:9]} is {red['conclusion']}, and what it ran can't be read", []
        got = set()
        for g in greens:
            if (g.get("createdAt") or "") >= ended:
                got |= (units(g) or set())
        if not covers(need, got):
            return False, (f"run {red['databaseId']} on {red['headSha'][:9]} is {red['conclusion']}, and no green run that "
                           f"started after it covers what it ran"), []
    if not greens:
        return False, "no finished run on this commit or one with the same files", []
    return True, "run(s) " + ", ".join(str(g["databaseId"]) for g in greens) + f" green on {greens[0]['headSha'][:9]}", greens


def earlier_red(r, attempt_of=None):
    """A rerun shows only its latest attempt: a red attempt under a later one that isn't green still stands (v28 review B4)."""
    if (r.get("attempt") or 1) <= 1 or r["conclusion"] == "success" or r["conclusion"] in RED or r["status"] != "completed":
        return r
    attempt_of = attempt_of or gh_attempt
    for n in range(1, int(r["attempt"])):
        c = attempt_of(r["databaseId"], n)
        if c in RED:
            return dict(r, conclusion=c)
    return r


def gh_attempt(run_id, n):
    return json.loads(gh_api(f"repos/{REPO}/actions/runs/{run_id}/attempts/{n}")).get("conclusion")


def gh_api(path):
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90)
    if r.returncode:
        raise RuntimeError(f"gh api {path.split('?')[0]}: {r.stderr.strip()[:150]}")
    return r.stdout


def what_of(run_id):
    """A run's WHAT line (its key job's log, both workflows write it), or None when it can't be read."""
    try:
        jobs = json.loads(gh_api(f"repos/{REPO}/actions/runs/{run_id}/jobs?per_page=100")).get("jobs") or []
        keys = [j["id"] for j in jobs if j.get("name") == "key"]
        if len(keys) != 1:
            return None
        lines = re.findall(r"^\S+ +WHAT: (.*?)\r?$", gh_logs.job_log(REPO, keys[0], timeout=90), re.M)
        return lines[0] if len(lines) == 1 else None
    except Exception as e:  # noqa: BLE001 - unreadable: the red stands, but never silently (12-24)
        # Never "SHORT-RELEASE ...": release_count's SHORT_RX reads the first such line, and "note" starts with "no".
        print(f"WHAT-UNREAD run {run_id}: its WHAT line could not be read: {str(e)[:160]}", file=sys.stderr)
        return None


def picked(base):
    """affected_tests.py's choice for base..HEAD, here: (mode, {class}). The same list verify.py reads."""
    import affected_tests as at
    if os.path.exists(at.OUT):
        os.remove(at.OUT)
    r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base], capture_output=True, text=True)
    m = re.match(r"^mode=(full|affected|none)\b", (r.stdout.splitlines() or [""])[0])
    mode = verify_logic.recomputed(r.returncode, m and m.group(1), os.path.exists(at.OUT))
    classes = set()
    if mode == "affected":
        for line in open(at.OUT, encoding="utf-8"):
            parts = line.split()
            classes.update(parts[k + 1].strip("*").split(".")[-1] for k, w in enumerate(parts[:-1]) if w == "--tests")
    return mode, classes


def coverage_problems(mode, classes, counts):
    """Rule 5. mode, classes: picked(); counts: focused_ran() of the release commit. -> [why]; [] = covered."""
    if mode == "none":
        return []
    if mode != "affected":
        return [f"affected_tests.py says mode={mode}: the focused runs can't stand in for the release run"]
    if counts is None:
        return ["the release commit's focused results could not be read, or its focused runs aren't all green"]
    bad = verify_logic.selection_problems(sorted(classes), counts)
    return [f"the release commit's focused runs lack or failed {len(bad)} class(es) affected_tests picks: "
            + ", ".join(bad[:12]) + (" .." if len(bad) > 12 else "")] if bad else []


def daily_green(runs, now, max_age_h=48, proof=None):
    """runs: the daily full runs on main, newest first. -> (ok, text): the newest finished one decides. When it is red
    (and not older than max_age_h), proof(run) -> daily.full_proof's (run id | None, text): a green full release run on
    main's tree newer than it stands for a green daily (12-25); the text says which proof stood."""
    import datetime
    for r in runs:
        if r["status"] != "completed":
            continue
        age = (now - datetime.datetime.fromisoformat(r["updatedAt"].replace("Z", "+00:00"))).total_seconds() / 3600
        name = f"daily run {r['databaseId']}, {age:.0f} h ago"
        if age > max_age_h:
            return False, f"{name}: older than {max_age_h} hours"
        if r["conclusion"] != "success":
            if proof is not None:
                pid, text = proof(r)
                if pid is not None:
                    return True, f"{name}: {r['conclusion']}; proof: {text}"
                return False, f"{name}: {r['conclusion']}; {text}"
            return False, f"{name}: {r['conclusion']}"
        return True, f"{name}: green (proof: daily)"
    return False, "no finished daily run on main"


def decide(merge_issues, line_issues, blocked_files, verdicts, daily_rule, coverage=()):
    """-> (short, [reasons]). verdicts: [(what, workflow, ok, text)]; daily_rule: (kind, text, _), kind "ok" when
    daily_green() says the newest daily run is green; coverage: rule 5's [why]."""
    why = list(line_issues) + list(merge_issues) + list(coverage)
    why += [f"{p}: {w}" for p, w in blocked_files]
    why += [f"{what}: {wf}: {text}" for what, wf, ok, text in verdicts if not ok]
    if not verdicts:
        why.append("no item and no release commit to judge")
    kind, text, _ = daily_rule
    if kind != "ok":
        why.append(f"the daily run on main: {text}")
    return not why, why


def git_raw(*args):
    """git's output as it wrote it: bytes decoded, no newline translation, so a lone carriage return stays one."""
    r = subprocess.run(["git", *args], capture_output=True)
    if r.returncode:
        raise RuntimeError(f"git {' '.join(args[:3])}: {r.stderr.decode('utf-8', 'replace').strip()[:200]}")
    return r.stdout.decode("utf-8", "replace")


def git(*args):
    r = subprocess.run(["git", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"git {' '.join(args[:3])}: {r.stderr.strip()[:200]}")
    return r.stdout


def tree_of(sha, cache={}):  # noqa: B006 - one run, one cache
    if sha not in cache:
        r = subprocess.run(["git", "rev-parse", "-q", "--verify", sha + "^{tree}"], capture_output=True, text=True)
        cache[sha] = r.stdout.strip() if r.returncode == 0 else None
    return cache[sha]


def changes(base, head):
    out = []
    for line in git("diff", "--numstat", "--no-renames", base, head).splitlines():
        a, d, path = line.split("\t", 2)
        out.append((path, None if a == "-" else int(a), None if d == "-" else int(d)))
    return out


def line_of(base, head):
    """-> (line issues, merge issues, items). The first-parent line base..head must be merges only."""
    line_issues, merge_issues, items = [], [], []
    for row in git("rev-list", "--first-parent", "--parents", f"{base}..{head}").splitlines():
        sha, *parents = row.split()
        if len(parents) < 2:
            line_issues.append(f"{sha[:9]} is a commit of its own on the release line, not a merge of a reviewed item")
            continue
        if git("show", "--remerge-diff", "--format=", sha).strip():
            merge_issues.append(f"merge {sha[:9]} is not clean: a conflict was resolved by hand, or something came in")
        for p in parents[1:]:
            if subprocess.run(["git", "merge-base", "--is-ancestor", p, base]).returncode != 0:
                items.append(p)
    return line_issues, merge_issues, items


def daily_runs():
    r = subprocess.run(["gh", "run", "list", "-R", REPO, "--workflow", "nightly-ci.yml", "--branch", "main", "-L", "20",
                        "--json", "databaseId,status,conclusion,updatedAt,createdAt"], capture_output=True, text=True,
                       encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"the daily runs could not be read from GitHub: {r.stderr.strip()[:150]}")
    return sorted(json.loads(r.stdout), key=lambda x: x["createdAt"], reverse=True)


RUN_DAYS = 21  # runs on the same files are looked for this far back (the ticket's green_runs, v29)
DAY_THREADS = 8
SEARCH_CAP = 1000  # GitHub gives at most 1000 runs of one search, without a word: a search that reaches it raises


def rest_runs(workflow, query, api=None):
    """Every run of one search of the workflow's REST run list (page 1, then the rest at once). Raises when what came
    back is not GitHub's total_count, a page tells another total_count, a run shows twice, or it reaches the cap."""
    from concurrent.futures import ThreadPoolExecutor
    api = api or gh_api

    def page(n):
        return json.loads(api(f"repos/{REPO}/actions/workflows/{workflow}/runs?{query}&per_page=100&page={n}"))
    first = page(1)
    total = first["total_count"]
    if total >= SEARCH_CAP:
        raise RuntimeError(f"{workflow} runs ({query}): {total}, GitHub shows at most {SEARCH_CAP} of one search")
    pages, more = [first], range(2, (total + 99) // 100 + 1)
    if more:
        with ThreadPoolExecutor(len(more)) as ex:
            pages += list(ex.map(page, more))
    out = []
    for d in pages:
        if d["total_count"] != total:
            raise RuntimeError(f"{workflow} runs ({query}): GitHub said {total}, then {d['total_count']}")
        out += d.get("workflow_runs") or []
    if len(out) != total or len({r["id"] for r in out}) != total:
        raise RuntimeError(f"{workflow} runs ({query}): GitHub said {total}, gave {len(out)}")
    return [{"databaseId": r["id"], "headSha": r["head_sha"], "status": r.get("status"), "conclusion": r.get("conclusion"),
             "createdAt": r.get("created_at") or "", "updatedAt": r.get("updated_at") or "", "attempt": r.get("run_attempt") or 1,
             "tree": (r.get("head_commit") or {}).get("tree_id") or ""} for r in out]


def runs_of(workflow, now=None, api=None):
    """Every run of the workflow created in the last RUN_DAYS days, any branch, newest first: one search per day,
    DAY_THREADS at a time, each read in full or the whole call raises (a day whose count moves is read once more)."""
    import datetime
    from concurrent.futures import ThreadPoolExecutor
    now = now or datetime.datetime.now(datetime.timezone.utc)
    first = (now - datetime.timedelta(days=RUN_DAYS)).date()
    days = [first + datetime.timedelta(days=i) for i in range((now.date() - first).days + 1)]

    def day(d):
        q = "created=" + d.isoformat()
        try:
            return rest_runs(workflow, q, api)
        except RuntimeError as e:
            if "GitHub said" not in str(e):
                raise
            return rest_runs(workflow, q, api)
    with ThreadPoolExecutor(DAY_THREADS) as ex:
        out = [r for rows in ex.map(day, days) for r in rows]
    return sorted(out, key=lambda x: (x["createdAt"], x["databaseId"]), reverse=True)


def check(rev, base="origin/main"):
    """-> (short, reasons). Any error: not short."""
    try:
        import affected_tests as at
        import datetime
        head = git("rev-parse", rev).strip()
        mb = git("merge-base", base, head).strip()
        if mb != git("rev-parse", base).strip():
            return False, [f"{head[:9]} is not built on {base}"]
        line_issues, merge_issues, items = line_of(mb, head)
        runs = {wf: runs_of(wf) for wf in WORKFLOWS}
        verdicts = []
        units = {wf: (lambda r, wf=wf: run_units(wf, what_of(r["databaseId"]))) for wf in WORKFLOWS}
        for what, sha in [("release commit " + head[:9], head)] + [("item " + i[:9], i) for i in items]:
            for wf in WORKFLOWS:
                ok, text, _ = run_verdict(runs[wf], tree_of, tree_of(sha), units[wf])
                verdicts.append((what, wf, ok, text))
        import daily
        ok, text = daily_green(daily_runs(), datetime.datetime.now(datetime.timezone.utc), proof=daily.live_proof)
        changed = changes(mb, head)
        rules = row_rules(mb, head, [p for p, _, _ in changed])
        sweeps = sweeps_rule(mb, head, runs["focused-integ.yml"])
        mode, classes = picked(mb)
        cover = coverage_problems(mode, classes, focused_ran(runs["focused-integ.yml"], tree_of(head)) if mode == "affected" else None)
        return decide(merge_issues, line_issues, blocked(changed, at.core_paths(), rules, sweeps, tools_only.classify), verdicts,
                      ("ok" if ok else "red", text, []), cover)
    except Exception as e:  # noqa: BLE001 - anything unknown: the release run
        return False, [f"could not be checked: {e}"]


def main(argv):
    short, why = check(argv[0], argv[1] if len(argv) > 1 else "origin/main")
    print(f"SHORT-RELEASE {'yes' if short else 'no'}")
    for w in why:
        print("  " + w)
    return 0 if short else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
