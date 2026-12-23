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
     sha or on a commit with the same tree. The newest finished run of each kind decides: a red one newer than the green
     one wins. Cancelled runs say nothing;
  4. the newest finished daily full run on main is green, and less than 48 hours old. Stricter than daily.py, which
     passes over a daily run that broke without test results: here that one is not green, so the release run runs.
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
import list_keys  # noqa: E402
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


def blocked(changes, core, row_problems=None, sweeps_problems=None):
    """changes: [(path, added lines, deleted lines)] (None for a binary file); core: [(prefix, why)];
    row_problems(path) -> [why]: rule 2b for a quest gate's exception list that grew ([] = every new row is fine);
    sweeps_problems() -> [why]: rule 2c for tools/ci/sweeps.tsv ([] = its new rows are fine).
    -> [(path, why)] of the files that need the release run."""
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
    for row in rows:
        problem = sweeps_row_problem(row)
        if problem:
            out.append(f"{SWEEPS}: row {row[:60]!r}: {problem}")
            continue
        tests = row.split("\t")[2].split(",")
        for x in tests:
            if x not in new_tests:
                out.append(f"{SWEEPS}: {x} is no test class this release adds")
            elif ran is None:
                out.append(f"{SWEEPS}: {x}: the release's focused run could not be read")
            elif ran.get(x, (0, 0))[0] < 1 or ran.get(x, (0, 0))[1]:
                out.append(f"{SWEEPS}: {x} did not run green in the release's focused run")
    return out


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


def focused_ran(runs, tree, trees=None, download=gh_download):
    """The JUnit counts of the newest finished focused run on a commit with this tree, if it is green; else None.
    trees(sha) -> tree (tree_of); download(run id, artifact name, dir) puts the run's XML there."""
    import tempfile
    trees = trees or tree_of
    for r in runs:
        if r["status"] != "completed" or r["conclusion"] not in ("success",) + RED or trees(r["headSha"]) != tree:
            continue
        name = verify_logic.focused_artifact(r["headSha"], r.get("attempt"))
        if r["conclusion"] != "success" or not name:
            return None
        d = tempfile.mkdtemp(prefix="short-focused-")
        download(r["databaseId"], name, d)
        return junit_ran(d) or None
    return None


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
        diff = git_raw("diff", "-U0", "--no-renames", "--no-color", base, head, "--", SWEEPS)
        added = git("-c", "core.quotePath=false", "diff", "--name-only", "--no-renames", "--diff-filter=A", base, head).splitlines()
        new_tests = new_test_classes(added, git("-c", "core.quotePath=false", "ls-tree", "-r", "--name-only", base).splitlines(),
                                     lambda n: subprocess.run(["git", "grep", "-q", "-E", rf"class[[:space:]]+{n}([^[:alnum:]_]|$)", base, "--", "*.kt"]).returncode != 1)
        return sweeps_verdict(diff, new_tests, focused_ran(focused_runs, tree_of(head)))
    return problems


def run_verdict(runs, tree_of, tree):
    """runs: one workflow's runs, newest first, {databaseId, headSha, status, conclusion}; tree_of(sha) -> tree or None.
    -> (ok, text). The newest finished run on a commit with this tree decides."""
    for r in runs:
        if r["status"] != "completed" or r["conclusion"] not in ("success",) + RED:
            continue
        if tree_of(r["headSha"]) != tree:
            continue
        if r["conclusion"] == "success":
            return True, f"run {r['databaseId']} green on {r['headSha'][:9]}"
        return False, f"run {r['databaseId']} on {r['headSha'][:9]} is {r['conclusion']}, newer than any green one"
    return False, "no finished run on this commit or one with the same files"


def daily_green(runs, now, max_age_h=48):
    """runs: the daily full runs on main, newest first. -> (ok, text): the newest finished one decides."""
    import datetime
    for r in runs:
        if r["status"] != "completed":
            continue
        age = (now - datetime.datetime.fromisoformat(r["updatedAt"].replace("Z", "+00:00"))).total_seconds() / 3600
        name = f"daily run {r['databaseId']}, {age:.0f} h ago"
        if age > max_age_h:
            return False, f"{name}: older than {max_age_h} hours"
        if r["conclusion"] != "success":
            return False, f"{name}: {r['conclusion']}"
        return True, f"{name}: green"
    return False, "no finished daily run on main"


def decide(merge_issues, line_issues, blocked_files, verdicts, daily_rule):
    """-> (short, [reasons]). verdicts: [(what, workflow, ok, text)]; daily_rule: (kind, text, _), kind "ok" when
    daily_green() says the newest daily run is green."""
    why = list(line_issues) + list(merge_issues)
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


def runs_of(workflow):
    r = subprocess.run(["gh", "run", "list", "-R", REPO, "--workflow", workflow, "-L", "400",
                        "--json", "databaseId,headSha,status,conclusion,createdAt,attempt"], capture_output=True, text=True,
                       encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"the {workflow} runs could not be read from GitHub: {r.stderr.strip()[:150]}")
    return sorted(json.loads(r.stdout), key=lambda x: x["createdAt"], reverse=True)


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
        for what, sha in [("release commit " + head[:9], head)] + [("item " + i[:9], i) for i in items]:
            for wf in WORKFLOWS:
                ok, text = run_verdict(runs[wf], tree_of, tree_of(sha))
                verdicts.append((what, wf, ok, text))
        ok, text = daily_green(daily_runs(), datetime.datetime.now(datetime.timezone.utc))
        changed = changes(mb, head)
        rules = row_rules(mb, head, [p for p, _, _ in changed])
        sweeps = sweeps_rule(mb, head, runs["focused-integ.yml"])
        return decide(merge_issues, line_issues, blocked(changed, at.core_paths(), rules, sweeps), verdicts,
                      ("ok" if ok else "red", text, []))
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
