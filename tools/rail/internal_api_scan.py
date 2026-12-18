#!/usr/bin/env python3
"""prepush: changed .kt files that call an @InternalApi member without @OptIn(InternalApi::class).

    python internal_api_scan.py FILE.kt ...   (run in the worktree root)

CI fails these with "This feature is internal and should be used cautiously"
(e.g. launchLenient). Internal names are the funs declared right after @InternalApi in the
repo, minus names that also have a public declaration (get/build overloads would false-positive).
"""
import os
import re
import subprocess
import sys

DECL = re.compile(r"\bfun\s+(?:<[^>]+>\s+)?(?:[\w.<>?, ]+\.)?(\w+)\s*\(")


def internal_names():
    files = subprocess.run(["git", "ls-files", "*.kt"], capture_output=True, text=True).stdout.split()
    internal, public = set(), set()
    for f in files:
        try:
            lines = open(f, encoding="utf-8", errors="replace").read().splitlines()
        except OSError:
            continue
        pending = 0
        for line in lines:
            s = line.strip()
            if s.startswith("@InternalApi"):
                pending = 3  # annotation, maybe other annotations, then the fun line
                if DECL.search(s):
                    internal.add(DECL.search(s).group(1))
                    pending = 0
                continue
            m = DECL.search(s)
            if m:
                (internal if pending else public).add(m.group(1))
                pending = 0
            elif pending and not s.startswith("@"):
                pending -= 1
    return internal - public


def main(paths):
    names = internal_names()
    if not names:
        return 0
    call = re.compile(r"(?<![\w])(" + "|".join(sorted(map(re.escape, names))) + r")\s*[({]")
    bad = 0
    for p in paths:
        if not os.path.isfile(p) or not p.replace("\\", "/").startswith("content/"):
            continue  # api/engine modules compile these without an opt-in; content modules don't
        src = open(p, encoding="utf-8", errors="replace").read()
        if re.search(r"@(?:file:)?OptIn\([^)]*InternalApi::class", src):
            continue
        code = re.sub(r"//[^\n]*", "", src)
        hits = []
        for i, line in enumerate(code.splitlines(), 1):
            declared = {m.start(1) for m in DECL.finditer(line)}  # `fun name(` is not a call
            for m in call.finditer(line):
                if m.start(1) not in declared:
                    hits.append(f"{p}:{i}: {m.group(1)}")
        if hits:
            bad += 1
            print("INTERNAL-API (needs @OptIn(InternalApi::class)):")
            for h in hits[:5]:
                print("  " + h)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
