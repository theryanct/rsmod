#!/usr/bin/env python3
"""Which in-game tests does this change need? Used for item/ runs, worker branches and releases (integ/**).

A release runs only the tests it touches (Ryan 2026-12-19); the daily run on main runs everything. From
`git diff --name-only <base>...HEAD`, every changed file must be covered by one of these rules:
  core      tools/ci/core_paths.tsv (one list, one reason per line): everything runs.
  module    content/<...>/<module>: that module's own tests, plus every quest test that imports its packages
            (content/quests: the changed quest's package).
  uses      any Kotlin file in api/, content/ or server/: the tests that use it, directly or through one other file (uses.py).
  names     data files (toml, tsv, json, .sym) and api/config lists: the tests that use a name in the changed rows.
  specs     content/bosses/specs/<key>.toml: the boss tests and the tests of every quest that names "<key>".
  tests     a changed test file runs itself; a changed helper runs the tests that use it.
  file      a file a test names, such as a baseline it reads: that test.
  static    documents, tools, other workflows, unit tests: the static checks and unit tests cover them.
  (none)    no rule knows the file: everything runs.
Everything also runs when the picks are more than two thirds of all test time (test_times.tsv): a large bundle.
Every picked set gets the registry tests and the spawn sweeps on top.

Prints `mode=<full|affected|none>` and why; for affected, one Gradle invocation per line in
.data/ci/affected-tests.txt (`:path:integration --tests <Class> ...`) and .data/ci/selection.tsv (module, class, rule).
Usage: python3 -I tools/ci/affected_tests.py [base, default origin/main]
"""
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import uses  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
LARGE = 2 / 3  # picks above this share of all test time: run everything
# Ref/config modules every test imports: their changed lines count by name ("names"), not as a module.
NO_PROPAGATE = {"api/config", "api/cache-enricher"}
QUESTS_RES = "content/quests/src/main/resources/org/rsmod/content/quests/"
# Covered by the static checks and unit tests, which always run. The core list comes first.
STATIC_RX = re.compile(r"(docs/|tools/|\.github/|\.claude/)|.*\.md$|.*/src/(test|jmh|konsistTest|docTest)/|\.git(ignore|attributes)$|\.editorconfig$")
NAME_RX = re.compile(r"[a-z][a-z0-9]*(?:_[a-z0-9]+)+|(?<=[\"'])[a-z][a-z0-9_]{2,}(?=[\"'])")
QUEST_TESTS = "content/quests/src/integration/kotlin"
QUESTS_MAIN = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
BOSS_SPEC_RX = re.compile(r"content/bosses/specs/(\w+)\.toml")  # beside src/, see content/bosses/build.gradle.kts
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)
IMPORT_RX = re.compile(r"^import\s+([\w.]+)", re.M)
CLASS_RX = re.compile(r"^(?:internal\s+|private\s+)?class\s+(\w+)", re.M)
OUT = os.path.join(".data", "ci", "affected-tests.txt")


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
    r = subprocess.run(["git", "show", f"{ref}:{path}"], capture_output=True, text=True)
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
        if line.strip() and not line.startswith("#"):
            path, reason = line.rstrip("\n").split("\t")
            assert path.strip() and reason.strip(), line
            rows.append((path, reason))
    return rows


def core_reason(path, rows):
    return next((r for p, r in rows if path == p or p.endswith("/") and path.startswith(p)), None)


def test_times():
    """{(module, class): seconds} of the last measured full run."""
    out = {}
    for line in open(os.path.join(HERE, "test_times.tsv"), encoding="utf-8"):
        if line.strip() and not line.startswith("#"):
            m, c, s = line.rstrip("\n").split("\t")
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
    """-> (picks {module: {class: why}}, unknown files, notes)."""
    picks, unknown, notes = {}, [], []
    tests = {p: src.test_classes(p) for p, k in src.files.items() if k.is_test}

    def pick(path, why):
        for c in tests.get(path, ()):
            picks.setdefault(module_of(path), {}).setdefault(c, why)

    def pick_module(m, why):
        for p in tests:
            if module_of(p) == m:
                pick(p, why)

    def spread(seeds, label, steps=uses.STEPS):
        seen = src.reach(seeds, steps)
        for p in seen:
            pick(p, f"{label}: {uses.why(seen, p)}")

    quest_pkgs, pkg_why, seeds = set(), {}, set()
    for c in changed:
        if STATIC_RX.match(c):
            # A tool's data file can be a test's input: `file` below still looks for its name.
            pass
        elif BOSS_SPEC_RX.fullmatch(c):
            key = BOSS_SPEC_RX.fullmatch(c).group(1)
            pick_module("content/bosses", f"specs: {c}")
            for p in name_hits({key})[0]:
                quest_pkgs.add(p); pkg_why[p] = c
        elif c.endswith((".kt", ".java")) and module_of(c):
            m = module_of(c)
            if "/src/integration/" in c:
                if c in tests:
                    pick(c, f"tests: {c}")
                spread([c], "tests")  # also who drives this class by name, or uses this helper
                continue
            if m == "content/quests":
                narrow = narrow_shared(base, c)
                if narrow is not None:
                    quest_pkgs |= narrow[0]; notes.append(narrow[3])
                    pkg_why.update({p: c for p in narrow[0]})
                    continue
                rest = c[len(QUESTS_MAIN):] if c.startswith(QUESTS_MAIN) else ""
                p = "org.rsmod.content.quests" + ("." + rest.split("/")[0] if "/" in rest else "")
                quest_pkgs.add(p); pkg_why[p] = c
            elif m in NO_PROPAGATE:
                pick_module(m, f"module: {c}")
                names = {n for l in changed_lines(base, c) for n in re.findall(r'"([a-z][a-z0-9_]+)"', l)}
                code = [l for l in changed_lines(base, c) if l.strip() and not re.match(r"\s*(val \w+ =|import |//|\*|/\*)", l)]
                if code:
                    spread([c], "uses")
                spread(sorted(src.naming(names)), f"names in {os.path.basename(c)}", 1)
                continue
            else:
                pick_module(m, f"module: {c}")
                if m.startswith("content/"):
                    for p in packages(m):
                        quest_pkgs.add(p); pkg_why[p] = c
            if c in src.files:
                seeds.add(c)
            else:
                notes.append(f"deleted: {c}")  # its users had to change too, or it doesn't compile
        elif c.startswith(("api/", "content/", "server/")) and c.endswith("build.gradle.kts"):
            m = os.path.dirname(c)
            pick_module(m, f"module: {c}")
            seeds |= {p for p in src.files if p.startswith(m + "/src/main/")}
        elif c.endswith((".toml", ".tsv", ".json", ".sym", ".dialogue", ".journal", ".txt")) and c.startswith(("api/", "content/", "server/", ".data/")):
            m = module_of(c)
            narrow = narrow_shared(base, c) if m == "content/quests" else None
            if m and "/src/integration/" in c:
                pass  # a test's own input: the `file` rule must find its reader
            elif narrow is not None:
                names = narrow[1]; notes.append(narrow[3])
                hit_pkgs, hit_tests = name_hits(names)
                quest_pkgs |= hit_pkgs; pkg_why.update({p: c for p in hit_pkgs})
                for p, cl in tests.items():
                    if set(cl) & hit_tests:
                        pick(p, f"names: {c}")
                continue
            elif m == "content/quests" and c.startswith(QUESTS_RES) and "/" in c[len(QUESTS_RES):]:
                p = "org.rsmod.content.quests." + c[len(QUESTS_RES):].split("/")[0]
                quest_pkgs.add(p); pkg_why[p] = c
                continue
            else:
                if m:
                    pick_module(m, f"module: {c}")
                names = row_names(base, c)
                if names:
                    spread(sorted(src.naming(names)), f"names in {os.path.basename(c)}", 1)  # a file that names it is a user
                    continue
                if not changed_lines(base, c):
                    continue
                unknown.append(c)
                continue
        else:
            unknown.append(c)
        if not c.endswith((".kt", ".java")):
            readers = [p for p in src.in_string.get(os.path.basename(c), ()) if p in src.files]
            spread(sorted(readers), "file", 1)
            if not readers and "/src/integration/" in c:
                unknown.append(c)
    if seeds:
        spread(sorted(seeds), "uses")
    for path, pkg, cls, imports, _t in quest_test_classes():
        k = next((k for i in imports for k in quest_pkgs if i == k or i.startswith(k + ".")), None)
        if k:
            pick(path, f"module: {pkg_why.get(k, k)}")
    # A test that drives another test class by name (InterruptionTest replays playthroughs it never imports).
    quest = picks.get("content/quests", {})
    if quest:
        rx = re.compile(r"\b(" + "|".join(sorted({re.escape(c.split(".")[-1]) for c in quest})) + r")\b")
        for path, _pkg, _cls, _imports, text in quest_test_classes():
            m = None if path not in tests or all(c in quest for c in tests[path]) else rx.search(text)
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
    src = uses.Sources()
    picks, unknown, notes = select(base, changed, src)
    if unknown:
        return done(f"mode=full (no rule covers {len(unknown)} file(s), e.g. {unknown[0]})", [f"no rule: {c}" for c in unknown])
    n = sum(map(len, picks.values()))
    if not n:
        return done(f"mode=none ({len(changed)} changed file(s), no integration tests affected)", notes)
    real = {c for p, k in src.files.items() if k.is_test for c in src.test_classes(p)}
    for c in REGISTRY_TESTS | SPAWN_TESTS:
        if c in real:
            picks.setdefault("content/quests", {}).setdefault(c, "always")
    times = test_times()
    total = sum(times.values())
    need = sum(times.get((m, c), 2.0) for m, cs in picks.items() for c in cs)
    n = sum(map(len, picks.values()))
    size = f"{n} classes, {need / 60:.1f} of {total / 60:.1f} min of tests"
    table_rows = [(m, c, w) for m in sorted(picks) for c, w in sorted(picks[m].items())]
    if need > LARGE * total:
        return done(f"mode=full (large: the picks are {size})", notes, rows=table_rows)
    runs = [":" + m.replace("/", ":") + ":integration" + "".join(f" --tests {c}" for c in sorted(cs)) for m, cs in sorted(picks.items())]
    lines = [f"narrowed {x}" for x in notes] + [f"{m}: {c.split('.')[-1]} ({w})" for m, c, w in table_rows]
    picked = {c for cs in picks.values() for c in cs}
    booted = [p for p in src.booted_tests() if not picked & set(src.test_classes(p))]
    lines.append(f"not picked, though they run on the fully started server ({len(booted)}): " + ", ".join(os.path.basename(p)[:-3] for p in booted))
    return done(f"mode=affected tasks={len(runs)} quest_classes={len(picks.get('content/quests', ()))} ({size})", lines, runs, table_rows)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
