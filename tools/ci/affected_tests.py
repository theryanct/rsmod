#!/usr/bin/env python3
"""Which in-game tests does this change need? Used for item/ runs, worker branches and releases (integ/**).

A release runs only the tests it touches (2026-12-19); the daily run on main runs everything. From
`git diff --name-only <base>...HEAD`, every changed file must be covered by one of these rules:
  tools     (#1531) every changed file is one tools_only.classify() calls "tools" (tools/ci/tools_only_paths.tsv, fail
            closed: a file on no `tools` row, or on a `full` row, is not): the standard set (tools/ci/standard_set.txt,
            the entry round's tests), each of its names found as a test class of one of its modules. This comes first:
            a tool on the core list below that the list allows runs the standard set, not everything.
  core      tools/ci/core_paths.tsv (one list, one reason per line): everything runs. One exception (#1530 item 9):
            sweeps.tsv when its change only adds well-formed rows for tests the change adds (short_release.sweeps_form).
  gate      (12-24, #396/#397) a changed file under tools/ or .github/ that short_release.blocked() blocks (its BLOCKED
            rule and rule 2b, called here, never copied): everything runs. Such a release can't go short, and in any
            other mode its count needs the laptop record (release_count), so the long run is its count (full_count).
            Any error in that call: everything runs. sweeps.tsv keeps its own rule above.
  module    content/<...>/<module>: that module's own tests, plus every quest test that imports its packages
            (content/quests: the changed quest's package).
  uses      any Kotlin file in api/, content/ or server/: the tests that use it, directly or through one other file (uses.py).
  names     data files (toml, tsv, json, .sym) and api/config lists: the tests that use a name in the changed rows.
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
import tools_only  # noqa: E402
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
SWEEPS = "tools/ci/sweeps.tsv"


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def gate_files(base, changed, sr=None):
    """[(path, why)] of the changed files under tools/ or .github/ (sweeps.tsv aside: its own rule) that
    short_release.blocked() blocks, on the real diff merge-base(base, HEAD)..HEAD with rule 2b's rows. Fails closed: any
    error is one entry naming it, so everything runs."""
    tooling = [c for c in changed if c.startswith(tools_only.PREFIXES) and c != SWEEPS]
    if not tooling:
        return []
    try:
        if sr is None:
            import short_release as sr  # noqa: PLC0415 (its BLOCKED rule and rule 2b, never a copy)
        mb = git("merge-base", base, "HEAD").strip()
        mine = set(tooling)
        every = sr.changes(mb, "HEAD")
        rows = [x for x in every if x[0] in mine]
        missing = mine - {p for p, _, _ in rows}
        if missing:
            return [(sorted(missing)[0], "not in the diff's numstat (can't be judged)")]
        # rule 2b reads the release's own bosses and quests from EVERY changed path, as short_release.check() gives it
        out = sr.blocked(rows, [], sr.row_rules(mb, "HEAD", [p for p, _, _ in every]))
        if not isinstance(out, list):
            return [(tooling[0], f"the gate rule gave no list ({type(out).__name__})")]
        return out
    except Exception as e:  # noqa: BLE001 - fail closed
        return [(tooling[0], f"the gate rule could not be read ({type(e).__name__}: {str(e)[:80]})")]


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


DEATH_RES = "api/death/src/main/resources/org/rsmod/api/death/"
DROP_TABLES, CLUE_DROPS = DEATH_RES + "drop_tables.tsv", DEATH_RES + "clue_drops.tsv"
HEADS = ("table", "shared")  # drop_tables.tsv: a block starts at `table <npc id>` or `shared <name>`


NPC_SYMS = "content/other/gallery/src/main/resources/org/rsmod/content/other/gallery/npcs.tsv"  # id, symbol, name
# What a drop_tables.tsv block holds besides its head (NpcDropTables.kt); any other kind of row: the wide pick.
DROP_ROWS = ("main", "sharedref", "tertiary", "always", "alwaysref", "rolls")
# The test that loads the whole real table. It shares api/death with both files, so the module's own tests pick it on
# every change to them (no pick of its own here: release_plan_test's drop_rows_cases pin that it is picked).
DROP_LOAD_TEST = "AmoxliatlDropTableTest"
# clue_drops.tsv narrows only when the judged tree holds this test and it loads the real file through ClueDrops (review
# 3a D): the picker's reading is then not the only guard. Until a content item brings it, a clue change is judged wide.
CLUE_LOAD_TEST = "ClueDropsLoadTest"
CLUE_LOAD_MARKS = ("ClueDrops.load", "clue_drops.tsv")
# Tests that take every boss spec (they fight, place or load each boss, naming none): picked with every narrow drop pick,
# since a new npc's table reaches them without its symbol (review 3a B). release_plan_test fails when a test reads every
# spec and is not on this list.
EVERY_SPEC_MARK = re.compile(r"\bBossSpecLoader\s*\.\s*(?:loadAll|loadQuestBosses)\s*\(")
EVERY_SPEC_TESTS = frozenset({
    "BossEveryAttacksTest", "BossRegistryTest", "BossSafeLogoutTileTest", "BossSpecFightTest", "BossSpecLoadTest",
    "BossSpecQueuedHitsTest", "BossStandInsMapTest", "BossToolkitKeysTest", "CrashSiteFenceTest", "DemonicGorillaFightTest",
    "GiantMoleBurrowTest", "ScurriusFightTest", "SelfStartingBossesTest",
})


def clue_load_test(files):
    """The path of CLUE_LOAD_TEST in [files] ({path: source}) when it loads the real clue file through ClueDrops, else None."""
    for p, k in files.items():
        if k.is_test and os.path.basename(p) == CLUE_LOAD_TEST + ".kt" and all(m in k.text for m in CLUE_LOAD_MARKS):
            return p
    return None


def _cells(text):
    """The rows of a drop file as the loaders read them: comment cut, line trimmed, blank lines skipped, cells trimmed."""
    # Lines end only at LF, CR or CRLF, as readLines() ends them (review 3a A): str.splitlines() also cuts at form feeds,
    # U+0085, U+2028 and other characters the loader keeps inside a line.
    return [[c.strip() for c in l.split("#", 1)[0].strip().split("\t")] for l in re.split(r"\r\n|\r|\n", text)
            if l.split("#", 1)[0].strip()]


PLAIN_RX = re.compile(r"[\t\n\r\x20-\x7e]*")


def _int(cell):
    """The cell as Kotlin's String.toInt() reads a plain id or count here, else None (unsure: the wide pick)."""
    return int(cell) if re.fullmatch(r"\d{1,9}", cell) else None


def _drop_blocks(text):
    """drop_tables.tsv as NpcDropTables.kt reads it: [(head, rows)], a block running from its `table`/`shared` line to
    the next one (blank lines and comments end nothing). head: ("table", (ids...)) / ("shared", name); rows before the
    first head get head None. None when a head or a row can't be read the way the loader reads it."""
    out = [(None, [])]
    for r in _cells(text):
        if r[0] in HEADS:
            if len(r) < 2 or not r[1]:
                return None
            if r[0] == "table":
                ids = tuple(_int(i) for i in r[1].split(","))
                if None in ids:
                    return None
                out.append((("table", ids), []))
            else:
                out.append((("shared", r[1]), []))
        elif r[0] in DROP_ROWS:
            out[-1][1].append(tuple(r))
        else:
            return None
    return out


def _clue_rows(text):
    """clue_drops.tsv's `clue` rows as ClueDrops.kt reads them: (tier, npc ids, num, den). None when one would not load
    (fewer than five cells, an id, numerator or denominator that isn't a plain number, a denominator of 0)."""
    out = []
    for r in _cells(text):
        if r[0] != "clue":
            continue
        if len(r) < 5:
            return None
        ids = tuple(_int(i) for i in r[2].split(","))
        num, den = _int(r[3]), _int(r[4])
        if None in ids or num is None or not den:
            return None
        out.append((r[1], ids, num, den))
    return out


def _added(old, new):
    """The items of [new] that aren't [old]'s, when [new] is [old] in its order with items put in between; else None."""
    added, i = [], 0
    for x in new:
        if i < len(old) and x == old[i]:
            i += 1
        else:
            added.append(x)
    return added if i == len(old) else None


def npc_symbols(ids):
    """{npc id: symbol} for [ids] from the gallery's npc list (the cache's names); an id it lacks is left out."""
    want, out = {str(i) for i in ids}, {}
    for l in re.split(r"\r\n|\r|\n", show("HEAD", NPC_SYMS)):  # lines end only at LF / CR (finding 4)
        p = l.split("\t")
        if len(p) > 1 and p[0] in want and p[1].strip():  # an empty symbol cell is no symbol (review 3a E)
            out[int(p[0])] = p[1].strip()
    return out


def added_drop_keys(base, path, sources_text):
    """#1530 item 10. drop_tables.tsv or clue_drops.tsv where the change only ADDS whole new entries -> {"ids": the new npc
    ids, "names": their npc symbols, "shared": the new shared table names}. Both files are read the way their loaders
    read them (NpcDropTables.kt, ClueDrops.kt), old and new: every old block (or clue row) must still be there with the
    same rows in the same order, so nothing was edited, removed or put inside a block; every added head's ids (lists
    split and trimmed) and every added clue row's ids are new to the file, and no two added entries share one; every
    added row is of a kind the loader reads, clue rows with the numbers it reads. None otherwise, and None when an id
    has no npc symbol or a main script names a new shared table: then the file is judged as before, by every name in
    its changed rows. sources_text: [(path, text)] of the main (non-test) sources."""
    mb = git("merge-base", base, "HEAD").strip()
    old_text, new_text = show(mb, path), show("HEAD", path)
    # Only tab, LF, CR and printable ASCII (SHIP 3.3 finding 1): any other character may trim, split or compare one way
    # here and another in the Kotlin loader (U+0085: Python's strip() drops it, Kotlin's trim() keeps it). Such a file
    # is judged wide, by every name in its changed rows; no table of look-alike whitespace to keep up.
    if not all(PLAIN_RX.fullmatch(t) for t in (old_text, new_text)):
        return None
    ids, shared = [], []
    if path == DROP_TABLES:
        old, new = _drop_blocks(old_text), _drop_blocks(new_text)
        added = None if old is None or new is None else _added(old, new)
        if added is None:
            return None
        if any(head is None for head, _rows in added):
            return None  # rows before the first head
        had_ids = {i for head, _ in old if head and head[0] == "table" for i in head[1]}
        had_shared = {head[1] for head, _ in old if head and head[0] == "shared"}
        had_shared |= {r[1] for _h, rows in old for r in rows if r[0] in ("sharedref", "alwaysref") and len(r) > 1}
        for (kind, key), _rows in added:
            if kind == "table":
                if set(key) & had_ids or len(set(key)) != len(key) or set(key) & set(ids):
                    return None  # an npc that has a table already: the later block would replace it
                ids += key
            elif key in had_shared or key in shared:
                return None
            else:
                shared.append(key)
    elif path == CLUE_DROPS:
        old, new = _clue_rows(old_text), _clue_rows(new_text)
        added = None if old is None or new is None else _added(old, new)
        if not added:
            return None
        had = {i for row in old for i in row[1]}
        for _tier, row_ids, _n, _d in added:
            if set(row_ids) & had:
                return None  # an npc that has clue rows already
            ids += [i for i in row_ids if i not in ids]
    else:
        return None
    if not ids and not shared:
        return None
    names = npc_symbols(ids)
    if len(names) != len(set(ids)):
        return None  # an npc id without a symbol: its tests can't be found
    if shared:
        rx = re.compile(r"(?<![\w])(" + "|".join(sorted(map(re.escape, shared))) + r")(?![\w])")
        if any(rx.search(t) for _p, t in sources_text):
            return None  # a script reads a new shared table
    return {"ids": set(ids), "names": set(names.values()), "shared": set(shared)}


# Item A (owner 12-25, "fix those"): data rows keyed to their own npc reach that npc's tests, not every test of a file
# that also names it among others. Each reading below returns None when the file isn't the plain form it reads: the
# caller then judges the file as before, by every name in its changed rows (fail closed = wider).
CONFIG_KEYS = ("npc", "obj", "loc")  # the key of a [[config]] block (the cache enricher's npcs.toml, objs.toml, locs.toml)
TOML_KV_RX = re.compile(r"""^\s*([a-z][a-z0-9_]*)\s*=\s*(\S.*)$""")


def _toml_code(line):
    """The line without its comment: a # outside '...' or "..." starts it (no escapes are read: a backslash or an
    unclosed quote gives None, and the file is judged as before)."""
    q = None
    for i, ch in enumerate(line):
        if ch == "\\":
            return None
        if q:
            q = None if ch == q else q
        elif ch in "'\"":
            q = ch
        elif ch == "#":
            return line[:i]
    return None if q else line


def _config_blocks(text):
    """{(key kind, name): the block's lines without comments} of a file made only of [[config]] blocks, each with exactly
    one npc/obj/loc = '<name>' line and `field = value` lines; None for any other shape (another table, a line before
    the first block, two blocks of one name, a value written over two lines)."""
    out, cur = {}, None
    for line in re.split(r"\r\n|\r|\n", text):
        code = _toml_code(line)
        if code is None:
            return None
        t = code.strip()
        if not t:
            continue
        if t.startswith("["):
            if t != "[[config]]":
                return None
            cur = []
            out.setdefault(None, []).append(cur)
            continue
        m = TOML_KV_RX.match(t)
        if cur is None or not m:
            return None
        cur.append((m.group(1), m.group(2).strip()))
    keyed = {}
    for b in out.get(None, []):
        keys = [(k, v) for k, v in b if k in CONFIG_KEYS]
        if len(keys) != 1 or not re.fullmatch(r"""(['"])[a-z0-9_+]+\1""", keys[0][1]):  # + as in 'mmsnailround_red+black'
            return None
        name = (keys[0][0], keys[0][1][1:-1])
        if name in keyed:
            return None
        keyed[name] = tuple(b)
    return keyed


def config_row_keys(base, path):
    """The names (npc/obj/loc symbols) of the [[config]] blocks a change adds, removes or edits; None when either version
    isn't the plain form, or a changed block uses a field the old file never used (a format change: its reader may be
    new, so every name in the changed rows counts, as before)."""
    mb = git("merge-base", base, "HEAD").strip()
    old, new = _config_blocks(show(mb, path)), _config_blocks(show("HEAD", path))
    if old is None or new is None:
        return None
    fields = {k for b in old.values() for k, _v in b}
    changed = {n for n in set(old) | set(new) if old.get(n) != new.get(n)}
    if any(k not in fields for n in changed for k, _v in new.get(n, ())):
        return None
    return {name for _kind, name in changed}


def clue_row_keys(base):
    """The npc symbols of every clue_drops.tsv `clue` row a change adds, removes or edits (by the row's npc ids), when
    both versions read as ClueDrops.kt reads them, every changed line is a clue row, and every id has a symbol; None
    otherwise. The tier (easy .. elite) is a value of the row, not a name: before, it reached every test that says "easy"."""
    mb = git("merge-base", base, "HEAD").strip()
    old_text, new_text = show(mb, CLUE_DROPS), show("HEAD", CLUE_DROPS)
    if not all(PLAIN_RX.fullmatch(t) for t in (old_text, new_text)):
        return None
    old, new = _clue_rows(old_text), _clue_rows(new_text)
    if old is None or new is None:
        return None
    if any(c and c[0] != "clue" for c in _cells("\n".join(changed_lines(base, CLUE_DROPS)))):
        return None
    ids = {i for row in set(old) ^ set(new) for i in row[1]}
    names = npc_symbols(ids)
    return set(names.values()) if ids and len(names) == len(ids) else None


BOSS_SPEC_KT = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt"
SPEC_ALL_RX = re.compile(r"(public val all: List<String> =\s*listOf\(\n)((?:[ \t]+\"[a-z0-9_]+\",\n)+)([ \t]*\))")


def spec_list_added(base):
    """The spec names a change only appends to (or puts into) BossSpecFiles.all, with every other byte of BossSpec.kt
    the same; None otherwise. Such a change makes loadAll() read one more spec: what it can reach is a test over every
    spec and that spec's own tests, not every user of BossSpec.kt's code (QuestBossFight reads the quest list)."""
    mb = git("merge-base", base, "HEAD").strip()
    old_text, new_text = show(mb, BOSS_SPEC_KT), show("HEAD", BOSS_SPEC_KT)
    o, n = SPEC_ALL_RX.search(old_text), SPEC_ALL_RX.search(new_text)
    if not o or not n or len(SPEC_ALL_RX.findall(old_text)) != 1 or len(SPEC_ALL_RX.findall(new_text)) != 1:
        return None
    if old_text[:o.start(2)] + old_text[o.end(2):] != new_text[:n.start(2)] + new_text[n.end(2):]:
        return None
    added = _added(o.group(2).splitlines(), n.group(2).splitlines())
    names = [re.fullmatch(r'\s+"([a-z0-9_]+)",', x).group(1) for x in added or ()]
    return set(names) if names and len(set(names)) == len(names) else None


# A list in main code that names many npcs of one kind, with the mark of a test that takes the whole list. A row keyed
# to one npc reaches, through such a list, only the tests that name that npc and the tests over the whole list; any
# other file that names it is followed as before (its users).
NPC_LISTS = {
    "content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossToolkit.kt": re.compile(r"\bBosses\s*\.\s*all\b"),
}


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


def select(base, changed, src):
    """-> (picks {module: {class: why}}, files that lead to no test, notes)."""
    picks, found, unknown, notes = {}, set(), [], []
    tests = {p: src.test_classes(p) for p, k in src.files.items() if k.is_test}
    quest_pkgs = {}  # package -> the changed files that reach it
    now = [None]  # the changed file being looked at

    def pick(path, why, causes=None):
        for c in tests.get(path, ()):
            picks.setdefault(module_of(path), {}).setdefault(c, why)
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

    def named(names, label, own=False):
        """Who uses a file that names one of these; for a quest's own file, all tests of that quest. Item A: through an
        NPC_LISTS file (a list of many npcs whose code didn't change: a changed file never takes this path) only the
        tests that name one of the names and the tests over that whole list. own: rows keyed to their own npc, so also
        every test that names one of them, wherever it is."""
        if not names:
            return
        files = sorted(src.naming(names))
        lists = [p for p in files if p in NPC_LISTS and p not in changed]
        spread([p for p in files if p not in lists], label, 1)
        quest(*{src.files[p].pkg for p in files if p.startswith(QUESTS_MAIN) and not p.startswith(QUESTS_MAIN + "framework/")} - {"org.rsmod.content.quests"})
        if not lists and not own:
            return
        rx = re.compile(r"(?<![\w])(" + "|".join(sorted(map(re.escape, names))) + r")(?![\w])")
        for p, k in src.files.items():
            if not k.is_test:
                continue
            if rx.search(k.text):
                pick(p, f"{label}: names {rx.search(k.text).group(1)}")
            elif lists and (any(NPC_LISTS[x].search(k.text) for x in lists) or EVERY_SPEC_MARK.search(k.text)
                            or any(cl.split(".")[-1] in EVERY_SPEC_TESTS for cl in src.test_classes(p))):
                pick(p, f"{label}: a test over every one of {', '.join(os.path.basename(x) for x in lists)}")
        if lists:
            notes.append(f"{label}: through {', '.join(os.path.basename(x) for x in lists)} only the tests that name it and the tests over the whole list")

    def keyed(names, label):
        """Item A: rows keyed to their own npc (or obj, loc)."""
        named(names, label, own=True)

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
        elif c.endswith((".kt", ".java")) and m:
            if "/src/integration/" in c:
                if c not in src.files:
                    found.add(c)  # a deleted test: whoever used it had to change too, or it doesn't compile
                spread([c] if c in src.files else [], "tests")  # itself, who drives it by name, who uses this helper
                continue
            lines = changed_lines(base, c)
            added = spec_list_added(base) if c == BOSS_SPEC_KT else None
            if added is not None:  # item A (3): a spec put into BossSpecFiles.all, nothing else
                pick_module(m, f"module: {c}")
                notes.append(f"BossSpec.kt: only BossSpecFiles.all gains {', '.join(sorted(added))}: the tests over every spec and its own")
                rx = re.compile(r"(?<![\w])(" + "|".join(sorted(map(re.escape, added))) + r")(?![\w])")
                for p, k in src.files.items():
                    if k.is_test and (rx.search(k.text) or EVERY_SPEC_MARK.search(k.text)
                                      or any(cl.split(".")[-1] in EVERY_SPEC_TESTS for cl in src.test_classes(p))):
                        pick(p, f"BossSpecFiles.all gains {', '.join(sorted(added))[:40]}")
                continue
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
            spread(sorted(p for p in src.files if p.startswith(m + "/src/main/")), "uses")
        elif data and "/src/integration/" not in c:
            if m == "content/quests" and c.startswith(QUESTS_RES) and "/" in c[len(QUESTS_RES):]:
                quest("org.rsmod.content.quests." + c[len(QUESTS_RES):].split("/")[0])
            elif m:
                pick_module(m, f"module: {c}")
            if not changed_lines(base, c):
                found.add(c)  # only its file mode changed
            clue_test = clue_load_test(src.files)
            keys = added_drop_keys(base, c, [(p, k.text) for p, k in src.files.items()
                                             if "/src/main/" in p]) if c in (DROP_TABLES, CLUE_DROPS) else None
            if c == CLUE_DROPS and keys is not None and clue_test is None:
                keys = None  # no test loads the real clue file through ClueDrops: judged wide (review 3a D)
            if keys is not None:  # #1530 item 10: only new entries; their npcs' tests and the loader's, not every row name
                # The new ids, shared names and npc symbols anywhere in a test's text, also inside a longer string (an
                # inline spec's `main = \"duke_sucellus_awake\"`, review 3a B).
                words = sorted({str(i) for i in keys["ids"]} | keys["shared"] | keys["names"])
                rx = re.compile(r"(?<![\w])(" + "|".join(map(re.escape, words)) + r")(?![\w])")
                for p, k in src.files.items():
                    if k.is_test and rx.search(k.text):
                        pick(p, f"keys in {name}: {', '.join(words)[:60]}")
                    elif k.is_test and (EVERY_SPEC_MARK.search(k.text) or any(
                            cl.split(".")[-1] in EVERY_SPEC_TESTS for cl in src.test_classes(p))):
                        pick(p, f"{name}: a test over every boss spec")
                if c == CLUE_DROPS:
                    pick(clue_test, f"{name}: {CLUE_LOAD_TEST} loads it through ClueDrops")
                named(keys["names"], f"npcs of {name}'s new entries: {', '.join(sorted(keys['names']))[:60]}")
                notes.append(f"{name}: only new entries, for {len(keys['ids'])} new npc(s) and "
                             f"{len(keys['shared'])} new shared table(s): {', '.join(sorted(keys['names']) + sorted(keys['shared']))[:80]}")
            else:
                rk = clue_row_keys(base) if c == CLUE_DROPS else config_row_keys(base, c) if c.endswith(".toml") else None
                if rk is not None:
                    notes.append(f"keys of {name}'s changed rows: {', '.join(sorted(rk))[:80] or 'none (comments only)'}")
                    keyed(rk, f"keys of {name}")
                else:
                    named(row_names(base, c), f"names in {name}")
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


STANDARD = "tools-only: standard set"


def standard_picks(src):
    """({module: {class: STANDARD}}, [why not]) for tools_only.standard_set() = (modules as focused takes them,
    ":a:b:integration"; patterns, "*Name"). As in the focused run, each pattern goes to each module: it picks every
    declared test class of that simple name in any of them (a file may declare more than one). A pattern that picks
    nothing, or a module that gets nothing, means the set is not what the entry round runs: nothing is picked (the
    caller then runs everything)."""
    try:
        modules, patterns = tools_only.standard_set()
    except tools_only.ListError as e:
        return {}, [f"standard_set.txt: {e}"]
    wanted = {t: t.strip(":").replace(":", "/").removesuffix("/integration") for t in modules}
    found = {}
    for p, k in src.files.items():
        if k.is_test and module_of(p) in wanted.values():
            for c in src.test_classes(p):
                found.setdefault(c.split(".")[-1], set()).add((module_of(p), c))
    picks, bad = {}, []
    if not modules or not patterns:
        bad.append("the standard set is empty")
    for pat in patterns:
        hits = found.get(pat.lstrip("*"), set()) if re.fullmatch(r"\*?\w+", pat) else set()
        if not hits:
            bad.append(f"{pat}: no test class of that name in {', '.join(sorted(wanted.values()))}")
        for m, c in hits:
            picks.setdefault(m, {})[c] = STANDARD
    bad += [f"{t}: none of the standard names is a test class of it" for t, m in sorted(wanted.items()) if m not in picks]
    return ({}, bad) if bad else (picks, [])


# 12-28 (manager, r60's release run 52301713479: StrictWalkLegendsCaveExitTest red, picked here but never in the round): a
# change to a walking route or shortcut (agility rows and obstacles, loc transports and their gates, charters, the quests'
# transport gates) can shut a tile a strict walk starts or passes on, so every StrictWalk class belongs in the focused
# round. The one list: round_start.with_strict_walk reads it from here. The ticket does not demand it yet.
# 12-28, second commit (review of e473a8ae7, follow-ups 1-2): what the walker itself reads, its own code in test sources,
# the gates and boats in quest packages and the quest code the walk classes play, every travel module, diary doors, the
# npc spawn tables boats and carpets start from, and the engine's routefinder, collision and map/loc enrichers.
# Third commit (review of 66fe552d8): the loc enricher's locs.toml beside its code; magic utility only through its two
# teleport files (MagicUtilityScript's landing tiles, TeleportQuestGate), not alchemy or enchanting.
_Q = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
_PT = "content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough/"
# FIX of 2f004bdde (review: a path that was never in the repo made a third of the spawn-fight rule silent): each list is
# built from parts that name ONE file or ONE folder, so round_start_test can check every part against the repo's files.
_GL = "content/generic/generic-locs/src/main/(kotlin|resources)/org/rsmod/content/generic/locs/"
_MU = "content/skills/magic/utility/src/main/kotlin/org/rsmod/content/skills/magic/utility/"
_AD = "content/other/achievement-diaries/src/main/kotlin/org/rsmod/content/other/diaries/"
WALK_ROUTE_PARTS = (
    [r"content/skills/agility/src/main/"]
    + [_GL + d + "/" for d in ("transports", "doors", "gate", "ladders", "staircase", "manholes")]
    + [r"content/travel/[\w-]+/src/main/",
       r"content/other/teleport-jewellery/src/main/",
       r"content/skills/magic/teleports/src/main/",
       _MU + r"MagicUtilityScript\.kt$",
       _MU + r"TeleportQuestGate\.kt$",
       # not on main yet (the quest-teleport item brings it): the one part the existence check lets pass unmatched
       r"api/spells/src/main/kotlin/org/rsmod/api/spells/SpellQuestGates\.kt$",
       _PT + r"StrictWalk\.kt$",
       _PT + r"StrictTransports\.kt$",
       _Q + r"framework/TransportQuestGates\.kt$"]
    + [_Q + d + "/" for d in ("travel", "coldwar", "hazeelcult", "legends", "hauntedmine", "dragonslayer2")]
    + [_Q + f + r"\.kt$" for f in ("piratestreasure/PiratesTreasure", "lostcity/LostCity", "princeali/TollGate",
                                    "bearyoursoul/ArceuusStairs", "clientofkourend/VeosBoat",
                                    "templeofikov/IkovDungeon", "magearena/WildernessAccess",
                                    "enlightenedjourney/Balloons", "betweenarock/KeldagrimTravel",
                                    "swansong/SwanBoat")]
    + [_AD + f + r"\.kt$" for f in ("MagicGuildDoor", "WarriorsGuildDoor", "YanilleBasementDoor")]
    + [r"content/skills/farming/src/main/kotlin/org/rsmod/content/skills/farming/SpiritTrees\.kt$",
       r"content/other/windmill/src/main/kotlin/org/rsmod/content/other/windmill/WindmillLadderScript\.kt$",
       r"content/areas/misc/brimhaven-dungeon/src/main/",
       r"content/areas/misc/waterbirth/src/main/",
       r"content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/npcs\w*\.toml$",
       r"engine/routefinder/src/main/",
       r"engine/game/src/main/kotlin/org/rsmod/game/map/collision/",
       r"api/cache-enricher/src/main/kotlin/org/rsmod/api/cache/enricher/map/",
       r"api/cache-enricher/src/main/kotlin/org/rsmod/api/cache/enricher/loc/",
       r"api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/loc/locs\.toml$"])
PARTS_NOT_ON_MAIN = {r"api/spells/src/main/kotlin/org/rsmod/api/spells/SpellQuestGates\.kt$"}
WALK_ROUTE_RX = re.compile("^(" + "|".join(WALK_ROUTE_PARTS) + ")")
# The StrictWalk classes, written out (focused-integ's split can't read a star in the middle of a pattern, and a round
# it can't split runs on one machine): the *Test.kt files beside the walker, read from the checkout this tool runs in.
STRICT_WALK_DIR = _PT
STRICT_WALK_RX = re.compile(r"StrictWalk\w+Test\.kt$")


def walk_routes(files):
    """The changed files that can move or shut a tile a strict walk uses."""
    return [f for f in files if WALK_ROUTE_RX.match(f)]


def strict_walk_classes(root=None):
    """The StrictWalk test classes in the checkout at root (default: the repo this file is in), sorted; [] if none."""
    root = root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    try:
        names = os.listdir(os.path.join(root, STRICT_WALK_DIR))
    except OSError:
        return []
    return sorted(n[:-3] for n in names if STRICT_WALK_RX.fullmatch(n))


# 12-28 (manager, r62's release run 52336894435: ShutInLandingsTest red, In Aid of the Myreque's juvinate ambush ended at
# 315 before its fight at 310; the class was in no round): a change to how a script-spawned npc starts (the npc registry's
# spawn clock, the quests' TempSpawns), to the quest-boss toolkit, or to how an npc attacks a player can end or skip a
# quest fight. The round then names every quest test class that fights such an npc. The one list, as WALK_ROUTE_RX:
# round_start.with_spawn_fight reads it from here. The ticket does not demand it yet.
# FIX of 2f004bdde: the npc-attacks-player files are in api/combat/combat-scripts (the old path was never in the repo,
# so that part never fired); the review's additions: api/repo NpcRepository.kt (add(npc, duration) and isMidFight: the
# clock r62's ambush ran out on), bosses/spec BossSpec.kt and combat-commons CombatAttack.kt (both changed by r62).
_CS = "api/combat/combat-scripts/src/main/kotlin/org/rsmod/api/combat/"
# The spawn clock itself: a change here also brings the killSpawned classes (below).
SPAWN_CLOCK_PARTS = [
    r"api/registry/src/main/kotlin/org/rsmod/api/registry/npc/NpcRegistry\.kt$",
    r"api/repo/src/main/kotlin/org/rsmod/api/repo/npc/NpcRepository\.kt$",
    _Q + r"framework/blocks/TempSpawns\.kt$"]
SPAWN_FIGHT_PARTS = SPAWN_CLOCK_PARTS + [
    r"content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/",
    r"content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec\.kt$",
    _CS + r"NvPCombat\.kt$",
    _CS + r"NpcAttackChoosers\.kt$",
    _CS + r"scripts/NvPCombatScript\.kt$",
    r"api/combat/combat-commons/src/main/kotlin/org/rsmod/api/combat/commons/CombatAttack\.kt$"]
SPAWN_FIGHT_RX = re.compile("^(" + "|".join(SPAWN_FIGHT_PARTS) + ")")
SPAWN_CLOCK_RX = re.compile("^(" + "|".join(SPAWN_CLOCK_PARTS) + ")")
# The classes, read from the test text (not from imports: a test that only imports a quest package for a constant
# never fights there): a fight on a script-spawned npc (the DSL's `spawned = true`) or one through the quest-boss
# toolkit (it names QuestBossFight or questBoss). When the spawn clock itself changed (SPAWN_CLOCK_PARTS) also every class
# with `killSpawned(` (it looks up the live npc the quest spawned and fails if it is gone): only then, because of the
# 180-class limit (review of 2f004bdde). Counted on 66fe552d8's tree (540 quest classes): 51 picked, 86 with the clock
# classes; the worst round (standard set 83 + StrictWalk 15 + clock) reaches 168 of 180.
# `RealFight(` is left out: it would bring 17 more (68, 103 with the clock) and that worst round to 185 of 180.
# Not caught by the marks: a fight written in a helper file (e.g. Ds2Chapters.kt for DragonSlayerIIPlaythroughTest: only
# *Test.kt text is read), a RealFight with neither mark, a test that plays such a quest without any of the marks, and
# npcKilled(..., scripted = true). The ones known by name are in SPAWN_FIGHT_NAMED below (12-28).
# Against silent drop-outs: round_start_test holds today's names (spawn_fight_picked.txt) and is red when one goes.
SPAWN_FIGHT_DIR = "content/quests/src/integration/kotlin"
SPAWN_FIGHT_MARK_RX = re.compile(r"spawned\s*=\s*true|QuestBossFight|questBoss")
SPAWN_CLOCK_MARK_RX = re.compile(r"\bkillSpawned\(")
SPAWN_FIGHT_CLASS_RX = re.compile(r"^(?:internal\s+|private\s+)?class\s+(\w+Test)\b", re.M)
# Classes that fight a script-spawned npc without any mark, picked by name (12-28): ShutInLandingsTest, r62's red,
# fights Ivan's two juvinates by clicks since r62d (AmbushWatch, no `spawned = true` any more). The six RealFight /
# helper-file fights below (840b2eb66's review): the kind that cost r62's full run, none with a mark.
SPAWN_FIGHT_NAMED = {"ShutInLandingsTest", "GalvekFightTest", "Ds2GrandShipTest", "Ds2GrandShipPlaythroughTest",
                     "RfdRealFightsTest", "DragonSlayerCrandorPlaythroughTest", "DragonSlayerIIPlaythroughTest"}


def spawn_fight_routes(files):
    """The changed files that can change how a quest fight on a script-spawned npc starts or ends."""
    return [f for f in files if SPAWN_FIGHT_RX.match(f)]


def spawn_clock_routes(files):
    """The changed files that are the spawn clock itself (they also bring the killSpawned classes)."""
    return [f for f in files if SPAWN_CLOCK_RX.match(f)]


def spawn_fight_classes(root=None, clock=False):
    """The quest test classes (sorted) in the checkout at root (default: the repo this file is in) that fight a
    script-spawned npc, go through the quest-boss toolkit or have a real fight step; with clock=True also those that
    kill a spawned npc (killSpawned). [] if none can be read."""
    root = root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    out = set()
    for dp, _, fns in os.walk(os.path.join(root, SPAWN_FIGHT_DIR)):
        for f in fns:
            if f.endswith("Test.kt"):
                try:
                    t = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
                except OSError:
                    continue
                classes = SPAWN_FIGHT_CLASS_RX.findall(t)
                if SPAWN_FIGHT_MARK_RX.search(t) or clock and SPAWN_CLOCK_MARK_RX.search(t) or SPAWN_FIGHT_NAMED & set(classes):
                    out.update(classes)
    return sorted(out)


# 12-29 (r70b's release run 52492743055, red on two tests no round had picked): two changes that reach tests through
# the harness rather than through their imports.
#  - The default xp rates (PlayerFeatures.kt's skillXpDefaults; Prayer went to 1x): every integration test that
#    reads a stat's xp after a real action (statMap.getXP(...)) can see another number. PrayerAltarsTest was red on the
#    half xp getXP drops at 1x.
#  - The test world's own collision map (CollisionFlagMap.kt, GameTestScope.kt): every integration test that writes
#    collision itself (flags.add/remove/set(..., CollisionFlag.X) or allocZoneCollision) depends on where those writes
#    land. NpcBarrierInteractionTest was red when they went to the game's map instead of its world's.
# The classes are found by searching the tests' text in the checkout (any module), never from a fixed list; each comes
# with its Gradle task. Said as REQUIRED lines here; round_start.with_test_world adds them to the focused run.
XP_RATE_PARTS = [r"api/player/src/main/kotlin/org/rsmod/api/player/features/PlayerFeatures\.kt$"]
XP_RATE_RX = re.compile("^(" + "|".join(XP_RATE_PARTS) + ")")
XP_MARK_RX = re.compile(r"\.getXP\(")
TEST_COLLISION_PARTS = [r"engine/routefinder/src/main/kotlin/org/rsmod/routefinder/collision/CollisionFlagMap\.kt$",
                        r"api/testing/src/main/kotlin/org/rsmod/api/testing/scope/GameTestScope\.kt$"]
TEST_COLLISION_RX = re.compile("^(" + "|".join(TEST_COLLISION_PARTS) + ")")
COLLISION_WRITE_RX = re.compile(r"\.(?:add|remove|set)\([^()\n]*CollisionFlag\.|\ballocZoneCollision\(")
MARKED_CLASS_RX = re.compile(r"^(?:internal\s+|private\s+)?class\s+(\w+Test)\b", re.M)
_SKIP_DIRS = {".git", "build", ".gradle", ".data", "node_modules"}


def xp_rate_routes(files):
    """The changed files that set the default xp rates."""
    return [f for f in files if XP_RATE_RX.match(f)]


def test_collision_routes(files):
    """The changed files that decide where a test's own collision writes land."""
    return [f for f in files if TEST_COLLISION_RX.match(f)]


def marked_classes(mark_rx, root=None):
    """{class: its Gradle integration task} of every *Test.kt under a src/integration/ folder of the checkout at root
    (default: the repo this file is in) whose text matches mark_rx. {} if none can be read."""
    root = root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    top = root.replace("\\", "/").rstrip("/")
    out = {}
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in _SKIP_DIRS]
        p = dp.replace("\\", "/")
        if "/src/integration/" not in p + "/":
            continue
        module = p.split("/src/integration/")[0][len(top) + 1:]
        for f in fns:
            if not f.endswith("Test.kt"):
                continue
            try:
                t = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
            except OSError:
                continue
            if mark_rx.search(t):
                for c in MARKED_CLASS_RX.findall(t):
                    out[c] = ":" + module.replace("/", ":") + ":integration"
    return dict(sorted(out.items()))


def test_world_rules(files, root=None):
    """[(why, {class: task})] for each of the two rules above that the changed files fire (an empty dict: it fired but
    no class could be read)."""
    out = []
    if xp_rate_routes(files):
        out.append((f"the default xp rates changed: {xp_rate_routes(files)[0]}", marked_classes(XP_MARK_RX, root)))
    if test_collision_routes(files):
        out.append((f"where a test's own collision writes land changed: {test_collision_routes(files)[0]}",
                    marked_classes(COLLISION_WRITE_RX, root)))
    return out


def main(argv):
    base = argv[0] if argv else "origin/main"
    changed = [x for x in git("diff", "--name-only", "--no-renames", f"{base}...HEAD").splitlines() if x]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    table = os.path.join(os.path.dirname(OUT), "selection.tsv")

    def done(first, lines=(), runs=(), rows=()):
        print(first)
        if any(c.startswith("content/quests/src/main/") for c in changed):  # a hint only: the ticket on the laptop is what asks
            print("  REQUIRED in a focused run on this commit before its release run: *InterruptionTest* (quest code changed)")
        walks = walk_routes(changed)
        if walks:  # 12-28 (r60's red run 52301713479): round_start.with_strict_walk's rule, said here for rounds by hand
            names = strict_walk_classes(".") or ["*StrictWalk*Test"]
            print("  REQUIRED in a focused run on this commit before its release run: the StrictWalk classes (a walking"
                  f" route or shortcut changed: {walks[0]}): {','.join(names)}")
        fights = spawn_fight_routes(changed)
        if fights:  # 12-28 (r62's red run 52336894435): round_start.with_spawn_fight's rule, said here for rounds by hand
            names = spawn_fight_classes(".", clock=bool(spawn_clock_routes(changed))) or ["(none could be read)"]
            print("  REQUIRED in a focused run on this commit before its release run: the spawn-fight classes (how a"
                  f" scripted npc starts or fights changed: {fights[0]}): {','.join(names)}")
        for why, found in test_world_rules(changed, "."):  # 12-29 (r70b's red run 52492743055)
            print(f"  REQUIRED in a focused run on this commit before its release run: the test-world classes ({why}):"
                  f" {','.join(found) or '(none could be read)'}")
        for x in lines:
            print("  " + x)
        with open(OUT, "w", encoding="utf-8", newline="\n") as f:
            f.writelines(r + "\n" for r in runs)
        with open(table, "w", encoding="utf-8", newline="\n") as f:
            f.write("module\tclass\twhy\n")
            f.writelines("\t".join(r) + "\n" for r in rows)
        return 0

    kind, _whys = tools_only.classify(changed) if changed else ("full", [])
    if kind == "tools":
        limit = limits()
        picks, bad = standard_picks(uses.Sources(steps=int(limit["steps"]), hub=int(limit["hub"])))
        if bad:
            return done(f"mode=full (tools-only, but the standard set is not all found: {bad[0]})", [f"standard set: {x}" for x in bad])
        table_rows = [(m, c, w) for m in sorted(picks) for c, w in sorted(picks[m].items())]
        runs = [":" + m.replace("/", ":") + ":integration" + "".join(f" --tests {c}" for c in sorted(cs)) for m, cs in sorted(picks.items())]
        lines = [f"tools-only: {c}" for c in changed] + [f"{m}: {c.split('.')[-1]} ({w})" for m, c, w in table_rows]
        return done(f"mode=affected (tools-only: standard set, {len(changed)} path(s), list {tools_only.list_blob()})", lines, runs, table_rows)
    rows = core_paths()
    # #1530 item 9: sweeps.tsv changed only by added rows for test classes this change adds (short_release rule 2c's
    # form, one function) is no core change: those tests are picked. Anything else in that file stays core.
    sweep_rows, sweep_notes = [], []
    if SWEEPS in changed:
        import short_release  # noqa: PLC0415 (its rule 2c, never a copy)
        _d, _n, (sweep_rows, why) = short_release.sweeps_form_at(git("merge-base", base, "HEAD").strip(), "HEAD")
        if why:
            sweep_rows = []
            sweep_notes = [f"core {SWEEPS}: {w}" for w in why]
    core = [(c, core_reason(c, rows)) for c in changed if core_reason(c, rows) and not (c == SWEEPS and sweep_rows)]
    if core:
        return done(f"mode=full ({len(core)} core file(s), e.g. {core[0][0]}: {core[0][1]})",
                    sweep_notes + [f"core {c}: {r}" for c, r in core])
    gate = gate_files(base, changed)
    if gate:
        return done(f"mode=full ({len(gate)} gate file(s), e.g. {gate[0][0]}: {gate[0][1]})", [f"gate {p}: {w}" for p, w in gate])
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
