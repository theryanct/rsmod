#!/usr/bin/env python3
"""A new quest or boss comes with tests of its parts (Ryan 2026-12-19: part, whole, bundle, ship).

For every spec file and every quest package that origin/main doesn't have yet: at least one test other than a playthrough must
name it. A playthrough (*PlaythroughTest) walks the whole quest, so when it fails it can't say which part is wrong.
Named = the spec's key as a string in test code, or a test that imports (or lies in) a package whose code names the key.
Static, seconds. Exit 1 with the missing ones. Usage: python3 -I tools/ci/part_tests.py [base, default origin/main]
"""
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from uses import TEST_RX  # noqa: E402

SPEC_RX = re.compile(r"content/(?:bosses|quests)/specs/(\w+)\.toml")
QUESTS = "content/quests/src/main/kotlin/org/rsmod/content/quests/"
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True, encoding="utf-8", errors="replace").stdout


def new_things(added, base_files):
    """-> ([spec keys], [quest packages]) that the base doesn't have."""
    specs = sorted(m.group(1) for m in map(SPEC_RX.fullmatch, added) if m and m.group(1) != "schema")
    old = {f[len(QUESTS):].split("/")[0] for f in base_files if f.startswith(QUESTS) and "/" in f[len(QUESTS):]}
    new = {f[len(QUESTS):].split("/")[0] for f in added if f.startswith(QUESTS) and "/" in f[len(QUESTS):]}
    return specs, sorted(new - old)


def missing(specs, packages, files):
    """files: {path: text} of all Kotlin under content/. -> one line per new spec or package without a test of its parts."""
    tests = {p: t for p, t in files.items() if re.search(r"/src/(integration|test)/", p) and not p.endswith("PlaythroughTest.kt")}
    mains = {p: t for p, t in files.items() if "/src/main/" in p}

    def uses(pkg):
        # A package's own test, or one that imports it. Only a file that holds a test counts.
        return [p for p, t in tests.items() if TEST_RX.search(t) and (re.search(r"^import\s+" + re.escape(pkg) + r"\b", t, re.M) or (PKG_RX.search(t) or [None, ""])[1] == pkg)]
    out = []
    for key in specs:
        named = [p for p, t in tests.items() if f'"{key}"' in t]
        pkgs = {m.group(1) for p, t in mains.items() if f'"{key}"' in t and not p.endswith(("/BossSpec.kt", "/QuestSpec.kt", "/Bosses.kt")) for m in [PKG_RX.search(t)] if m}
        if not named and not any(uses(k) for k in pkgs):
            out.append(f"{key}.toml: no test of its parts names it (only playthroughs, or nothing)")
    return out + [f"quest package {k}: no test of its parts imports it" for k in packages if not uses("org.rsmod.content.quests." + k)]


def main(argv):
    base = git("merge-base", argv[0] if argv else "origin/main", "HEAD").strip()
    added = git("diff", "--name-only", "--diff-filter=A", "--no-renames", base, "HEAD").splitlines()
    specs, packages = new_things(added, git("ls-tree", "-r", "--name-only", base, "--", QUESTS).splitlines())
    files = {}
    for dp, dns, fns in os.walk("content") if specs or packages else ():
        dns[:] = [d for d in dns if d not in ("build", ".gradle")]
        for fn in fns:
            if fn.endswith(".kt"):
                p = os.path.join(dp, fn).replace(os.sep, "/")
                with open(p, encoding="utf-8", errors="replace") as f:
                    files[p] = f.read()
    bad = missing(specs, packages, files)
    for x in bad:
        print("::error::" + x)
    print(f"PART-TESTS new specs={len(specs)} new quest packages={len(packages)} without part tests={len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
