#!/usr/bin/env python3
"""Affected integration tests for a worker branch push (2026-12-06, CI speed: "skill builds shouldn't
need the quest tests"). The full sharded suite stays the merge gate on every integ/batchNN; this
only picks what a branch push runs.

From `git diff --name-only <base>...HEAD`:
  full      engine/, api/, server/, build-logic/, gradle files, .github/, tools/ci/, or
            content/quests resources (shared spawns/dialogue): everything can depend on them.
  module    content/<...>/<module>/src/...: that module's own :integration task (if it has
            src/integration), plus every content/quests integration test class that imports the
            module's packages (or, for content/quests/src/main/.../<pkg>, that quest package).
  specs     content/bosses/specs/<key>.toml counts as content/bosses (it ships as its resource), plus the
            tests of every quest whose code names "<key>" (a quest boss).
  tests     a changed integration test file runs itself.
  none      docs/tools-only changes run no tests (static gates still run).
Prints `mode=<full|affected|none>` and, for affected, one gradle invocation per line to
.data/ci/affected-tests.txt (`:path:integration --tests <Class> ...`). Exit 0.
Usage: python3 -I tools/ci/affected_tests.py [base, default origin/main]
"""
import os
import re
import subprocess
import sys

# Core: everything runs through these (the player, the game loop, the net layer, the test harness).
FULL_PREFIXES = ("engine/", "server/", "build-logic/", "gradle/", ".github/", "tools/ci/",
                 "api/testing/", "api/player/", "api/game-process/", "api/net/", "api/core/",
                 "api/script/", "api/script-advanced/", "api/plugin-commons/", "api/registry/",
                 "api/type/", "api/cache/", "api/repo/", "api/route/", "api/utils/")
# Ref/config modules every test imports: changing a ref or a config row runs their own tests
# only (static gates cover the data: npc_anim_skeletons, varbit_width, ...).
NO_PROPAGATE = {"api/config", "api/cache-enricher"}
QUESTS_RES = "content/quests/src/main/resources/org/rsmod/content/quests/"
FULL_FILES = {"build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew"}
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


def main(argv):
    base = argv[0] if argv else "origin/main"
    changed = [l for l in git("diff", "--name-only", f"{base}...HEAD").splitlines() if l]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    full = [c for c in changed if c.startswith(FULL_PREFIXES) or c in FULL_FILES]
    if full:
        print(f"mode=full ({len(full)} shared file(s), e.g. {full[0]})")
        open(OUT, "w").close()
        return 0
    modules, quest_pkgs, test_files = set(), set(), set()
    named, extra_tests, reasons = set(), set(), []
    for c in changed:
        if not c.startswith(("content/", "api/")) or not c.endswith((".kt", ".kts", ".toml", ".dialogue", ".tsv", ".json")):
            continue
        if "/src/integration/" in c:
            test_files.add(c)
        m = module_of(c)
        if m is None:
            if c.endswith("build.gradle.kts"):
                modules.add(os.path.dirname(c))
            continue
        if m == "content/quests":
            narrow = narrow_shared(base, c)
            if narrow is not None:
                p_, n_, t_, why = narrow
                quest_pkgs |= p_; named |= n_; extra_tests |= t_; reasons.append(why)
                continue
            for root in (QUESTS_MAIN, QUESTS_RES):
                if c.startswith(root):
                    rest = c[len(root):]
                    # A shared quest resource (objs.toml, npcs.toml at the root): every quest test.
                    quest_pkgs.add("org.rsmod.content.quests" + ("." + rest.split("/")[0] if "/" in rest else ""))
            continue
        modules.add(m)
        spec = BOSS_SPEC_RX.fullmatch(c)
        if spec:
            named.add(spec.group(1))
    runs = {}  # gradle task -> set of --tests classes (empty set = whole task)
    pkgs = set(quest_pkgs)
    for m in sorted(modules):
        if os.path.isdir(os.path.join(m, "src", "integration")):
            runs[":" + m.replace("/", ":") + ":integration"] = set()
        if m not in NO_PROPAGATE:
            pkgs |= packages(m)
    quest = ":content:quests:integration"
    np_, nt_ = name_hits(named)
    pkgs |= np_
    if extra_tests or nt_:
        runs.setdefault(quest, set()).update(extra_tests | nt_)
    for p, pkg, cls, imports, text in quest_test_classes():
        hit = p in test_files or any(any(i == k or i.startswith(k + ".") for k in pkgs) for i in imports)
        if hit:
            runs.setdefault(quest, set()).update(f"{pkg}.{c}" for c in cls)
    # Closure: a test that drives another test class by name (InterruptionTest replays playthrough
    # classes it never imports; missed b227's Crab Quest red) runs when that class is selected.
    sel = runs.get(quest, set())
    if sel:
        simple = {c.split(".")[-1] for c in sel}
        rx = re.compile(r"\b(" + "|".join(map(re.escape, sorted(simple))) + r")\b")
        for p, pkg, cls, _imports, text in quest_test_classes():
            if not all(f"{pkg}.{c}" in sel for c in cls) and rx.search(text):
                sel.update(f"{pkg}.{c}" for c in cls)
    for f in test_files:
        m = module_of(f)
        if m and m != "content/quests":
            runs[":" + m.replace("/", ":") + ":integration"] = set()
    if not runs:
        print(f"mode=none ({len(changed)} changed file(s), no integration tests affected)")
        open(OUT, "w").close()
        return 0
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        for task, classes in sorted(runs.items()):
            f.write(task + "".join(f" --tests {c}" for c in sorted(classes)) + "\n")
    print(f"mode=affected tasks={len(runs)} quest_classes={len(runs.get(quest, ()))}")
    for r in reasons:
        print(f"  narrowed {r}")
    for task, classes in sorted(runs.items()):
        print(f"  {task}: {', '.join(sorted(c.split('.')[-1] for c in classes)) or 'all'}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
