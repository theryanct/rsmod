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
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)
IMPORT_RX = re.compile(r"^import\s+([\w.]+)", re.M)
CLASS_RX = re.compile(r"^(?:internal\s+|private\s+)?class\s+(\w+)", re.M)
OUT = os.path.join(".data", "ci", "affected-tests.txt")


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def module_of(path):
    """content/skills/fishing/src/main/... -> content/skills/fishing"""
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
            for root in (QUESTS_MAIN, QUESTS_RES):
                if c.startswith(root):
                    rest = c[len(root):]
                    # A shared quest resource (objs.toml, npcs.toml at the root): every quest test.
                    quest_pkgs.add("org.rsmod.content.quests" + ("." + rest.split("/")[0] if "/" in rest else ""))
            continue
        modules.add(m)
    runs = {}  # gradle task -> set of --tests classes (empty set = whole task)
    pkgs = set(quest_pkgs)
    for m in sorted(modules):
        if os.path.isdir(os.path.join(m, "src", "integration")):
            runs[":" + m.replace("/", ":") + ":integration"] = set()
        if m not in NO_PROPAGATE:
            pkgs |= packages(m)
    quest = ":content:quests:integration"
    for p, pkg, cls, imports, text in quest_test_classes():
        hit = p in test_files or any(any(i == k or i.startswith(k + ".") for k in pkgs) for i in imports)
        if hit:
            runs.setdefault(quest, set()).update(f"{pkg}.{c}" for c in cls)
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
    for task, classes in sorted(runs.items()):
        print(f"  {task}: {', '.join(sorted(c.split('.')[-1] for c in classes)) or 'all'}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
