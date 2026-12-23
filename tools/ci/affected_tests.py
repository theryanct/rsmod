#!/usr/bin/env python3
"""Which in-game tests does this change need? Used for item/ runs, worker branches and releases (integ/**).

A release runs only the tests it touches (Ryan 2026-12-19); the daily run on main runs everything. From
`git diff --name-only <base>...HEAD`, every changed file must be covered by one of these rules:
  core      tools/ci/core_paths.tsv (one list, one reason per line): everything runs.
  module    content/<...>/<module>: that module's own tests, plus every quest test that imports its packages
            (content/quests: the changed quest's package).
  uses      any Kotlin file in api/, content/ or server/: the tests that use it, directly or through one other file (uses.py).
  names     data files (toml, tsv, json, .sym) and api/config lists: the tests that use a name in the changed rows.
  rows      a table of table_rows.tsv (drop and clue tables, npcs.toml, .data/symbols): read row by row (table_rows.py).
            Only new rows are narrowed: a purely new row picks the users of its key only. A changed or removed row, or
            anything the parser doesn't vouch for, falls back to "names", exactly as main does. Either way the table's
            whole-table tests come on top, without counting as the file's tests. So this never picks less than
            "names" except for new rows (table_rows_test.py holds that).
  bosslist  BossSpec.kt when it only appends keys to BossSpecFiles.all: as the "specs" rule for those keys.
  gradle    a module's build.gradle.kts that only adds integrationImplementation lines (test-only dependencies,
            never seen by another module): that module's own tests. Any other change: the module and its users.
  specs     content/bosses/specs/<key>.toml: the boss tests and the tests of every quest that names "<key>".
  tests     a changed test file runs itself; a changed helper runs the tests that use it.
  file      a file a test names, such as a baseline it reads: that test.
  journal   a quest's journal: that quest's tests (the test of all journals always runs).
  sweeps    sweeps.tsv: the tests that read whole folders or every script, by the kind of file that changed. They come on
            top: a file that leads to nothing else still runs everything.
  must      must_pick.tsv: a test the daily run found red after the search had missed it, with the path that broke it.
  static    documents, tools, other workflows, unit tests: the static checks and unit tests cover them.
  (none)    no rule knows the file, or its rule leads to no test at all: everything runs.
Everything also runs when the picks are more than two thirds of all test time (test_times.tsv): a large bundle.
Every picked set gets the registry tests and the spawn sweeps on top. Test helpers the search stopped at are named.

Prints `mode=<full|affected|none>` and why; for affected, one Gradle invocation per line in
.data/ci/affected-tests.txt (`:path:integration --tests <Class> ...`) and .data/ci/selection.tsv (module, class, rule).
Usage: python3 -I tools/ci/affected_tests.py [base, default origin/main]
"""
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import table_rows  # noqa: E402
import uses  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
# Ref/config modules every test imports: their changed lines count by name ("names"), not as a module.
NO_PROPAGATE = {"api/config", "api/cache-enricher"}
QUESTS_RES = "content/quests/src/main/resources/org/rsmod/content/quests/"
# Covered by the static checks and unit tests, which always run. The core list comes first.
STATIC_RX = re.compile(r"(docs/|tools/|\.github/|\.claude/)|.*\.md$|.*/src/(test|jmh|konsistTest|docTest)/|\.git(ignore|attributes)$|\.editorconfig$")
DOCS_RX = re.compile(r"docs/|.*\.md$")
NAME_RX = re.compile(r"[a-z][a-z0-9]*(?:_[a-z0-9]+)+|(?<=[\"'])[a-z][a-z0-9_]{2,}(?=[\"'])")
QUEST_TESTS = "content/quests/src/integration/kotlin"
QUESTS_MAIN = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
QUEST_SPEC_RX = re.compile(r"content/quests/specs/(\w+)\.toml")
BOSS_SPEC_RX = re.compile(r"content/bosses/specs/(\w+)\.toml")  # beside src/, see content/bosses/build.gradle.kts
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)
IMPORT_RX = re.compile(r"^import\s+([\w.]+)", re.M)
CLASS_RX = re.compile(r"^(?:internal\s+|private\s+)?class\s+(\w+)", re.M)
OUT = os.path.join(".data", "ci", "affected-tests.txt")
# The fixtures' switch: AFFECTED_NO_ROWS=1 reads no table row by row ("names" for all of them, as main), so
# table_rows_test.py can check that the rows rule never picks less than that except for new rows.
NO_ROWS = os.environ.get("AFFECTED_NO_ROWS") == "1"


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def module_of(path):
    """content/skills/fishing/src/main/... -> content/skills/fishing"""
    if BOSS_SPEC_RX.fullmatch(path):
        return "content/bosses"
    i = path.find("/src/")
    return path[:i] if i > 0 else None


def packages(module):
    pk = set()
    root = os.path.join(module, "src", "main")
    for dp, _, fns in os.walk(root):
        for f in fns:
            if f.endswith(".kt"):
                m = PKG_RX.search(open(os.path.join(dp, f), encoding="utf-8", errors="replace").read())
                if m:
                    pk.add(m.group(1))
    return pk


def quest_test_classes():
    out = []
    for dp, _, fns in os.walk(QUEST_TESTS):
        for f in fns:
            if f.endswith("Test.kt"):
                p = os.path.join(dp, f).replace(os.sep, "/")
                t = open(p, encoding="utf-8", errors="replace").read()
                pkg = PKG_RX.search(t)
                cls = CLASS_RX.findall(t)
                if pkg and cls:
                    out.append((p, pkg.group(1), cls, set(IMPORT_RX.findall(t)), t))
    return out


# Feature map (trust pyramid, 2026-12-10): two shared quest files select every quest test today
# (QuestList.kt changed in 19 and the root npcs.toml in 8 of the last 60 bundles). A registration
# line or a spawn row reaches only its own quest(s), plus the tests that sweep the whole registry.
QUEST_LIST = QUESTS_MAIN + "framework/QuestList.kt"
PT = "org.rsmod.content.quests.playthrough."
REGISTRY_TESTS = {PT + c for c in ("QuestJournalCoverageTest", "QuestCompletionVarsTest",
                                    "QuestRewardsCompletionTest", "RequirementsTest",
                                    "SharedNpcTalkTest", "DialogueTreeWalkTest", "SpecPlayAllTest")}
SPAWN_TESTS = {PT + "NpcReachSweepTest", PT + "NpcSpawnStackSweepTest"}
ENTRY_RX = re.compile(r"^\s*[A-Z][A-Z0-9_]*\s*,?\s*$")
QUEST_IMPORT_RX = re.compile(r"^import\s+(org\.rsmod\.content\.quests\.(?!framework\b)[a-z0-9_]+)\b")
KV_RX = re.compile(r"""^\s*(\w+)\s*=\s*['"]([^'"]*)['"]""")


def changed_lines(base, path):
    out = git("diff", "-U0", f"{base}...HEAD", "--", path)
    return [l[1:] for l in out.splitlines() if l[:1] in "+-" and not l.startswith(("+++", "---"))]


def spawn_blocks(text):
    """[[spawn]] blocks as frozensets of (key, value); None if the file has any other table."""
    blocks, cur = [], None
    for line in text.splitlines():
        t = line.strip()
        if not t or t.startswith("#"):
            continue
        if t.startswith("["):
            if t != "[[spawn]]":
                return None
            if cur is not None:
                blocks.append(frozenset(cur))
            cur = []
            continue
        m = KV_RX.match(t)
        if cur is None or not m:
            return None
        cur.append((m.group(1), m.group(2)))
    if cur is not None:
        blocks.append(frozenset(cur))
    return blocks


def show(ref, path):
    r = subprocess.run(["git", "show", f"{ref}:{path}"], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout if r.returncode == 0 else ""


def narrow_shared(base, path):
    """(packages, names, tests, reason) when a shared quest file's change can be pinned down,
    else None (the caller falls back to every quest test)."""
    if path == QUEST_LIST:
        pkgs = set()
        for l in changed_lines(base, path):
            if not l.strip():
                continue
            m = QUEST_IMPORT_RX.match(l)
            if m:
                pkgs.add(m.group(1))
            elif not ENTRY_RX.match(l):
                return None  # real code changed in the registry
        return pkgs, set(), set(REGISTRY_TESTS), f"QuestList: {len(pkgs)} registration(s)"
    rest = path[len(QUESTS_RES):] if path.startswith(QUESTS_RES) else None
    if rest is not None and "/" not in rest and rest.endswith(".toml"):
        mb = git("merge-base", base, "HEAD").strip()
        old, new = spawn_blocks(show(mb, path)), spawn_blocks(show("HEAD", path))
        if old is None or new is None:
            return None
        changed = set(old) ^ set(new)
        names = {v for b in changed for k, v in b if k in ("npc", "obj", "loc")}
        return set(), names, set(SPAWN_TESTS), f"{rest}: {len(changed)} spawn row(s) {sorted(names)[:6]}"
    return None


def name_hits(names):
    """Quest packages whose main code names one of these types, and test classes that do."""
    pkgs, tests = set(), set()
    if not names:
        return pkgs, tests
    pats = [re.compile(r"""["']""" + re.escape(n) + r"""["']""") for n in names]
    for dp, _, fns in os.walk(QUESTS_MAIN):
        for f in fns:
            if f.endswith(".kt"):
                p = os.path.join(dp, f)
                t = open(p, encoding="utf-8", errors="replace").read()
                if any(x.search(t) for x in pats):
                    m = PKG_RX.search(t)
                    if m and not m.group(1).endswith(".framework"):
                        pkgs.add(m.group(1))
    for p, pkg, cls, _imports, text in quest_test_classes():
        if any(x.search(text) for x in pats):
            tests.update(f"{pkg}.{c}" for c in cls)
    return pkgs, tests


def core_paths():
    """[(path, reason)] of core_paths.tsv; a row without a reason is an error."""
    rows = []
    for line in open(os.path.join(HERE, "core_paths.tsv"), encoding="utf-8"):
        if line.strip() and not line.startswith(("#", "=")):
            path, reason = line.rstrip("\n").split("\t")
            assert path.strip() and reason.strip(), line
            rows.append((path, reason))
    return rows


def core_reason(path, rows):
    return next((r for p, r in rows if path == p or p.endswith("/") and path.startswith(p)), None)


def limits():
    """{large, steps, hub} of core_paths.tsv."""
    lines = open(os.path.join(HERE, "core_paths.tsv"), encoding="utf-8").read().splitlines()
    out = {x.split("\t")[0][1:]: float(x.split("\t")[1]) for x in lines if x.startswith("=")}
    assert set(out) == {"large", "steps", "hub"}, out
    return out


def must_picks():
    """[(path, test class, why)] of must_pick.tsv."""
    p = os.path.join(HERE, "must_pick.tsv")
    lines = open(p, encoding="utf-8").read().splitlines() if os.path.exists(p) else []
    return [tuple(x.split("\t")) for x in lines if x.strip() and not x.startswith("#")]


def sweeps():
    """[(path pattern, "file" / "line" / "-", pattern, tests, reason)] of sweeps.tsv, and {test: why it needs no row}."""
    rows, quiet = [], {}
    for x in open(os.path.join(HERE, "sweeps.tsv"), encoding="utf-8").read().splitlines():
        if x.strip() and not x.startswith("#"):
            path, only, tests, why = x.split("\t")
            assert why.strip(), x
            if path == "-":
                quiet[tests] = why
            else:
                where, _, rx = only.partition(" ")
                assert where in ("file", "line", "-") and bool(rx) == (where != "-"), x
                rows.append((re.compile(path), where, re.compile(rx, re.M), tests.split(","), why))
    return rows, quiet


def swept(base, changed):
    """{test: why} of sweeps.tsv for these files."""
    out, mb = {}, git("merge-base", base, "HEAD").strip()
    for c in changed:
        for path, where, rx, tests, why in sweeps()[0]:
            if path.fullmatch(c) and (where == "-" or where == "file" and (rx.search(show(mb, c)) or rx.search(show("HEAD", c)))
                                      or where == "line" and any(rx.search(x) for x in changed_lines(base, c))):
                for t in tests:
                    out.setdefault(t, f"sweeps: {c}: {why}")
    return out


def test_times():
    """{(module, class): seconds} of the last measured full run."""
    out = {}
    for line in open(os.path.join(HERE, "test_times.tsv"), encoding="utf-8"):
        if line.strip() and not line.startswith("#"):
            m, c, s = line.rstrip("\n").split("\t")[:3]
            out[(m, c)] = float(s)
    return out


def blocks(text):
    """The file's blocks: each starts at a [header] or after an empty line."""
    out, cur = [], []
    for line in text.splitlines():
        if (line.startswith("[") or not line.strip()) and cur:
            out.append("\n".join(cur))
            cur = []
        if line.strip():
            cur.append(line)
    return out + ["\n".join(cur)] if cur else out


def row_names(base, path):
    """The game names in a data file's changed rows. In a toml file the name may stand in a line of the same block that
    did not change (a spawn that moved), so the whole block counts."""
    mb = git("merge-base", base, "HEAD").strip()
    if path.endswith(".toml"):
        rows = set(blocks(show(mb, path))) ^ set(blocks(show("HEAD", path)))
    else:
        rows = set(changed_lines(base, path))
    names = set()
    for row in rows:
        names |= set(NAME_RX.findall(row))
        if path.endswith((".tsv", ".sym")):
            names |= {c for c in row.split("\t") if re.fullmatch(r"[a-z][a-z0-9_]{2,}", c)}
    return names


INTEG_DEP_RX = re.compile(r"\s*integrationImplementation\((?:projects|libs)(?:\.[A-Za-z0-9]+)+\)\s*(//.*)?")


def only_adds_integ_deps(base, path):
    """A build file change that only adds test-only dependencies (and comments or blank lines)."""
    out = git("diff", "-U0", f"{base}...HEAD", "--", path)
    lines = [l for l in out.splitlines() if l[:1] in "+-" and not l.startswith(("+++", "---"))]
    added = [l[1:] for l in lines if l.startswith("+")]
    return bool(added) and len(added) == len(lines) and any(INTEG_DEP_RX.fullmatch(l) for l in added) and all(
        not l.strip() or l.strip().startswith("//") or INTEG_DEP_RX.fullmatch(l) for l in added)


BOSS_SPEC_KT = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt"
LIST_ENTRY_RX = re.compile(r'\s*"([a-z0-9_]+)",\s*')


def boss_list(text, name):
    """The keys of `public val <name>: List<String> = listOf(...)` in BossSpec.kt, or None."""
    m = re.search(r"public val " + name + r": List<String> =\s*listOf\(([^)]*)\)", text)
    return None if m is None else re.findall(r'"([a-z0-9_]+)"', m.group(1))


def boss_list_appends(base):
    """The keys a BossSpec.kt change appends to BossSpecFiles.all, when that is all it does (else None)."""
    out = git("diff", "-U0", f"{base}...HEAD", "--", BOSS_SPEC_KT)
    lines = [l for l in out.splitlines() if l[:1] in "+-" and not l.startswith(("+++", "---"))]
    if not lines or any(not l.startswith("+") or not LIST_ENTRY_RX.fullmatch(l[1:]) for l in lines):
        return None
    mb = git("merge-base", base, "HEAD").strip()
    old, new = show(mb, BOSS_SPEC_KT), show("HEAD", BOSS_SPEC_KT)
    old_all, new_all = boss_list(old, "all"), boss_list(new, "all")
    if old_all is None or new_all is None or new_all[: len(old_all)] != old_all or boss_list(old, "quest") != boss_list(new, "quest"):
        return None
    added = new_all[len(old_all):]
    if len(added) != len(lines) or len(set(new_all)) != len(new_all):
        return None
    if any(show(mb, f"content/bosses/specs/{k}.toml") or not show("HEAD", f"content/bosses/specs/{k}.toml") for k in added):
        return None  # only a spec file new in the same diff
    return added


def table_change(base, path):
    """(kind, whole-table tests, table_rows.Rows) for a table_rows.tsv table read row by row, else None."""
    t = table_rows.table_of(path)
    if t is None:
        return None
    mb = git("merge-base", base, "HEAD").strip()
    texts = []
    for ref in (mb, "HEAD"):
        r = subprocess.run(["git", "show", f"{ref}:{path}"], capture_output=True)
        raw = r.stdout if r.returncode == 0 else b""
        # Read as bytes: a line-ending change (CRLF) or bad UTF-8 would look like no change in text: fall back.
        if b"\r" in raw:
            return None
        try:
            texts.append(raw.decode("utf-8"))
        except UnicodeDecodeError:
            return None
    rows = table_rows.diff(t[0], *texts)
    return None if rows is None else (t[0], t[1], rows)


def select(base, changed, src):
    """-> (picks {module: {class: why}}, files that lead to no test, notes)."""
    picks, found, unknown, notes = {}, set(), [], []
    tests = {p: src.test_classes(p) for p, k in src.files.items() if k.is_test}
    quest_pkgs = {}  # package -> the changed files that reach it
    now = [None]  # the changed file being looked at

    def pick(path, why, causes=None, covers=True):
        for c in tests.get(path, ()):
            picks.setdefault(module_of(path), {}).setdefault(c, why)
            if covers:
                found.update(causes or now)

    def pick_module(m, why):
        for p in tests:
            if module_of(p) == m:
                pick(p, why)

    def spread(seeds, label, steps=None):
        seen = src.reach(seeds, steps)
        for p in seen:
            pick(p, f"{label}: {uses.why(seen, p)}")

    def quest(*packages_):
        for p in packages_:
            quest_pkgs.setdefault(p, set()).add(now[0])

    def named(names, label):
        """Who uses a file that names one of these; for a quest's own file, all tests of that quest."""
        files = sorted(src.naming(names))
        spread(files, label, 1)
        quest(*{src.files[p].pkg for p in files if p.startswith(QUESTS_MAIN) and not p.startswith(QUESTS_MAIN + "framework/")} - {"org.rsmod.content.quests"})

    for c in changed:
        now[0] = c
        for path, cls, why in must_picks():
            if c == path or path.endswith("/") and c.startswith(path):
                for p, cl in tests.items():
                    if cls in cl:
                        pick(p, f"must: {why}")
        m, name = module_of(c), os.path.basename(c)
        data = c.endswith((".toml", ".tsv", ".json", ".sym", ".dialogue", ".journal", ".txt")) and c.startswith(("api/", "content/", "server/", ".data/"))
        narrow = narrow_shared(base, c) if m == "content/quests" else None
        if STATIC_RX.match(c):
            found.add(c)  # but a tool's data file can also be a test's input: the `file` rule below
        elif narrow is not None:
            notes.append(narrow[3])
            found.add(c)  # these lists' own tests, REGISTRY_TESTS and SPAWN_TESTS, always run
            hit_pkgs, hit_tests = name_hits(narrow[1])
            quest(*narrow[0], *hit_pkgs)
            for p, cl in tests.items():
                if set(cl) & hit_tests:
                    pick(p, f"names: {c}")
            continue
        elif BOSS_SPEC_RX.fullmatch(c):
            pick_module("content/bosses", f"specs: {c}")
            quest(*name_hits({BOSS_SPEC_RX.fullmatch(c).group(1)})[0])
        elif QUEST_SPEC_RX.fullmatch(c):
            quest(*name_hits({QUEST_SPEC_RX.fullmatch(c).group(1)})[0])
        elif c.endswith(".journal"):
            found.add(c)  # QuestJournalCoverageTest, always run, reads every journal
            key = re.sub(r"^(mini)?quest_|\.journal$", "", name)
            quest(*(f"org.rsmod.content.quests.{x}" for x in os.listdir(QUESTS_MAIN) if x.replace("_", "") == key))
        elif c == BOSS_SPEC_KT and boss_list_appends(base) is not None:
            keys = boss_list_appends(base)
            notes.append(f"bosslist {c}: appends {keys}")
            pick_module("content/bosses", f"bosslist: {c}")
            quest(*name_hits(set(keys))[0])
        elif c.endswith((".kt", ".java")) and m:
            if "/src/integration/" in c:
                if c not in src.files:
                    found.add(c)  # a deleted test: whoever used it had to change too, or it doesn't compile
                spread([c] if c in src.files else [], "tests")  # itself, who drives it by name, who uses this helper
                continue
            lines = changed_lines(base, c)
            if m == "content/quests":
                rest = c[len(QUESTS_MAIN):] if c.startswith(QUESTS_MAIN) else ""
                quest("org.rsmod.content.quests" + ("." + rest.split("/")[0] if "/" in rest else ""))
            elif m in NO_PROPAGATE:
                pick_module(m, f"module: {c}")
                names = {n for l in lines for n in re.findall(r'"([a-z][a-z0-9_]+)"', l)}
                if any(l.strip() and not re.match(r"\s*(val \w+ =|import |//|\*|/\*)", l) for l in lines):
                    spread([c] if c in src.files else [], "uses")
                named(names, f"names in {name}")
                continue
            else:
                pick_module(m, f"module: {c}")
                if m.startswith("content/"):
                    quest(*packages(m))
            spread([c] if c in src.files else [], "uses")
        elif c.startswith(("api/", "content/", "server/")) and name == "build.gradle.kts":
            m = os.path.dirname(c)
            pick_module(m, f"module: {c}")
            if only_adds_integ_deps(base, c):
                notes.append(f"gradle {c}: only test-only dependencies added: its own tests")
                found.add(c)
                continue
            spread(sorted(p for p in src.files if p.startswith(m + "/src/main/")), "uses")
        elif data and "/src/integration/" not in c:
            if m == "content/quests" and c.startswith(QUESTS_RES) and "/" in c[len(QUESTS_RES):]:
                quest("org.rsmod.content.quests." + c[len(QUESTS_RES):].split("/")[0])
            elif m:
                pick_module(m, f"module: {c}")
            if not changed_lines(base, c):
                found.add(c)  # only its file mode changed
            listed = table_rows.table_of(c) if not NO_ROWS else None
            # The table's whole-table tests run on any change to it, also when it falls back below. They don't count
            # as the file's tests: with nothing else picked the file still leads to no test (everything, as on main).
            for p, cl in tests.items():
                if listed and any(x.split(".")[-1] in listed[1] for x in cl):
                    pick(p, f"rows: {name} whole table", covers=False)
            table = table_change(base, c) if listed else None
            if table is not None and (table[2].changed or table[2].removed):
                table = None  # only new rows are read by row; a changed or removed row gets main's rule, unchanged
            if table is not None and table[0] == "sym":
                # Every new name has to reach a test (two files away at most, as its pick below); else main's rule. Then
                # main runs everything for it, unless another name in the file's changed lines leads to a test.
                # A name no file spells out can still be built at run time (find("barrows_door_$it")).
                if any(not any(src.files[p].is_test for p in src.reach(sorted(src.naming({k})))) for k in table[2].added):
                    table = None
            if table is None:
                named(row_names(base, c), f"names in {name}")
            else:
                kind, whole, rows = table
                notes.append(f"rows {c}: {len(rows.added)} new, {len(rows.changed)} changed, {len(rows.removed)} removed")
                found.add(c)
                named(rows.names, f"names in {name}")
                for key, names in sorted(rows.added.items()):
                    if kind == "sym":
                        spread(sorted(src.naming(names)), f"rows in {name}: new {key}")
                    named(names, f"rows in {name}: new {key}")  # also all tests of a quest whose own file uses it
                for p in sorted(src.in_string.get(name, ())):  # a test that reads the file itself (not its loader's users)
                    if src.files[p].is_test:
                        pick(p, f"file: {name}")
                continue
        if not c.endswith((".kt", ".java")):
            readers = src.in_string.get(name, set())
            folder = os.path.basename(os.path.dirname(c))
            if "/src/integration/" in c and folder != "resources":  # a test may read every file of a folder of its own
                readers = readers | {p for p in src.in_string.get(folder, ()) if src.files[p].in_tests}
            spread(sorted(readers), "file", 1)
    for path, pkg, cls, imports, _t in quest_test_classes():
        for k, causes in sorted(quest_pkgs.items()):
            if any(i == k or i.startswith(k + ".") for i in imports):
                pick(path, f"module: {sorted(causes)[0]}", causes)
    unknown = [c for c in changed if c not in found]
    # A test that drives another test class by name (InterruptionTest replays playthroughs it never imports).
    quest_picks = picks.get("content/quests", {})
    if quest_picks:
        rx = re.compile(r"\b(" + "|".join(sorted({re.escape(c.split(".")[-1]) for c in quest_picks})) + r")\b")
        for path, _pkg, _cls, _imports, text in quest_test_classes():
            m = None if path not in tests or all(c in quest_picks for c in tests[path]) else rx.search(text)
            if m:
                pick(path, f"drives {m.group(1)}")
    return picks, unknown, notes


def main(argv):
    base = argv[0] if argv else "origin/main"
    changed = [x for x in git("diff", "--name-only", "--no-renames", f"{base}...HEAD").splitlines() if x]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    table = os.path.join(os.path.dirname(OUT), "selection.tsv")

    def done(first, lines=(), runs=(), rows=()):
        print(first)
        if any(c.startswith("content/quests/src/main/") for c in changed):  # a hint only: the ticket on the laptop is what asks
            print("  REQUIRED in a focused run on this commit before its release run: *InterruptionTest* (quest code changed)")
        for x in lines:
            print("  " + x)
        with open(OUT, "w", encoding="utf-8", newline="\n") as f:
            f.writelines(r + "\n" for r in runs)
        with open(table, "w", encoding="utf-8", newline="\n") as f:
            f.write("module\tclass\twhy\n")
            f.writelines("\t".join(r) + "\n" for r in rows)
        return 0

    rows = core_paths()
    core = [(c, core_reason(c, rows)) for c in changed if core_reason(c, rows)]
    if core:
        return done(f"mode=full ({len(core)} core file(s), e.g. {core[0][0]}: {core[0][1]})", [f"core {c}: {r}" for c, r in core])
    limit = limits()
    src = uses.Sources(steps=int(limit["steps"]), hub=int(limit["hub"]))
    picks, unknown, notes = select(base, changed, src)
    if unknown:
        return done(f"mode=full ({len(unknown)} changed file(s) lead to no test, e.g. {unknown[0]})", [f"no test found for: {c}" for c in unknown])
    n = sum(map(len, picks.values()))
    if not n and all(DOCS_RX.match(c) for c in changed):
        return done(f"mode=none ({len(changed)} changed file(s), documents only)", notes)
    real = {c: module_of(p) for p, k in src.files.items() if k.is_test for c in src.test_classes(p)}
    by_name = swept(base, changed)
    for c, m in real.items():
        if c.split(".")[-1] in by_name:
            picks.setdefault(m, {}).setdefault(c, by_name[c.split(".")[-1]])
    for c in REGISTRY_TESTS | SPAWN_TESTS:
        if c in real:
            picks.setdefault("content/quests", {}).setdefault(c, "always")
    times = test_times()
    total = sum(times.values())
    need = sum(times.get((m, c), 2.0) for m, cs in picks.items() for c in cs)
    n = sum(map(len, picks.values()))
    size = f"{n} classes, {need / 60:.1f} of {total / 60:.1f} min of tests"
    table_rows = [(m, c, w) for m in sorted(picks) for c, w in sorted(picks[m].items())]
    if need > limit["large"] * total:
        return done(f"mode=full (large: the picks are {size})", notes, rows=table_rows)
    runs = [":" + m.replace("/", ":") + ":integration" + "".join(f" --tests {c}" for c in sorted(cs)) for m, cs in sorted(picks.items())]
    lines = [f"narrowed {x}" for x in notes] + [f"{m}: {c.split('.')[-1]} ({w})" for m, c, w in table_rows]
    lines += [f"not followed: {os.path.basename(p)}, shared by {k} test files (it didn't change itself)" for p, k in sorted(src.stopped.items())]
    picked = {c for cs in picks.values() for c in cs}
    booted = [p for p in src.booted_tests() if not picked & set(src.test_classes(p))]
    lines.append(f"not picked, though they run on the fully started server ({len(booted)}): " + ", ".join(os.path.basename(p)[:-3] for p in booted))
    return done(f"mode=affected tasks={len(runs)} quest_classes={len(picks.get('content/quests', ()))} ({size})", lines, runs, table_rows)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
