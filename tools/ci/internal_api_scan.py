#!/usr/bin/env python3
"""Fails on added main-source calls to an @InternalApi member that has no opt-in (rsmod-backlog#1382).

Kotlin refuses such a call at compile time (Dad, 77a902432: `npc.clearHeroPoints()`, focused 50676989398
red), but only after a CI compile. This finds it before the push:
- the names: every `fun`/`val`/`var` marked @InternalApi in tracked main Kotlin (the annotation may sit on
  the line before, on the same line, or carry a message over several lines);
- the lines: the lines added since the merge base with --base (default origin/main), committed or not, in
  `*/src/main/*.kt`, that use one of the names as `.name`.
Kotlin enforces the opt-in only where the marker class is on the compile classpath: a module whose
build.gradle.kts names engine.annotations, or pluginCommons (which exports it with api()). Other modules
compile such calls (api/game-process's timer processors do), so their lines are not checked.
A file that mentions InternalApi at all (an @OptIn or its own @InternalApi) is left to the compiler: the
opt-in may cover the call. Names too common to tell apart (SKIP) are never flagged.

Prints INTERNAL-API flagged= files= names=; exit 1 when flagged is non-zero.
Usage: internal_api_scan.py [--root DIR] [--base REF]
"""
import argparse
import os
import re
import subprocess
import sys

ANNOTATION = "@InternalApi"
DECL = re.compile(r"\b(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w.]+(?:<[^>]*>)?\??\.)?(\w+)")
# Declared @InternalApi too, but a `.get`, `.put`, `.build` or `.internal` is far more often something else.
SKIP = {"get", "put", "build", "internal"}
COMMENT = re.compile(r"^\s*(//|\*|/\*)")
HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@")


def declared_names(text):
    """Names of the members marked @InternalApi in [text]."""
    names = set()
    start = 0
    while True:
        at = text.find(ANNOTATION, start)
        if at < 0:
            return names
        rest = at + len(ANNOTATION)
        start = rest
        if text[rest:rest + 1].isalnum():
            continue  # another annotation's name
        if text[rest:rest + 1] == "(":
            depth, i = 0, rest
            while i < len(text):
                depth += {"(": 1, ")": -1}.get(text[i], 0)
                i += 1
                if depth == 0:
                    break
            rest = i
        m = DECL.search(text, rest, rest + 400)
        if m:
            names.add(m.group(1))


def flag_line(line, names, file_text):
    """The @InternalApi names an added [line] calls without an opt-in in its file."""
    if COMMENT.match(line) or "InternalApi" in file_text.replace(line, ""):
        return []
    code = line.split("//", 1)[0] if '"' not in line else line
    return [n for n in sorted(names - SKIP) if re.search(r"\.\s*" + re.escape(n) + r"\b", code)]


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], check=True, capture_output=True, text=True,
                          encoding="utf-8").stdout


def is_main_kt(path):
    return path.endswith(".kt") and "/src/main/" in "/" + path


MARKER_DEPS = ("projects.engine.annotations", "projects.api.pluginCommons")


def module_sees_marker(root, path, cache):
    """Whether the module holding [path] (nearest build.gradle.kts above it) has the marker on its classpath."""
    d = os.path.dirname(path)
    while d:
        if d not in cache:
            build = os.path.join(root, d, "build.gradle.kts")
            if os.path.exists(build):
                with open(build, encoding="utf-8") as f:
                    text = f.read()
                cache[d] = any(dep in text for dep in MARKER_DEPS)
            else:
                cache[d] = None
        if cache[d] is not None:
            return cache[d]
        d = os.path.dirname(d)
    return False


def added_lines(root, base):
    """{path: [(line number, text)]} added since the merge base of [base] and the working tree."""
    mb = git(root, "merge-base", base, "HEAD").strip()
    out, path, n = {}, None, 0
    for raw in git(root, "diff", "-U0", "--no-color", "--no-ext-diff", mb).splitlines():
        if raw.startswith("+++ "):
            p = raw[4:]
            path = p[2:] if p.startswith("b/") else None
            continue
        m = HUNK.match(raw)
        if m:
            n = int(m.group(1))
            continue
        if path and is_main_kt(path) and raw.startswith("+"):
            out.setdefault(path, []).append((n, raw[1:]))
            n += 1
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--base", default="origin/main")
    a = ap.parse_args()
    names = set()
    for path in git(a.root, "ls-files", "*.kt").splitlines():
        if not is_main_kt(path):
            continue
        with open(os.path.join(a.root, path), encoding="utf-8", errors="replace") as f:
            text = f.read()
        if ANNOTATION in text:
            names |= declared_names(text)
    flagged, files, modules = 0, 0, {}
    for path, lines in sorted(added_lines(a.root, a.base).items()):
        full = os.path.join(a.root, path)
        if not os.path.exists(full) or not module_sees_marker(a.root, path, modules):
            continue
        files += 1
        with open(full, encoding="utf-8", errors="replace") as f:
            text = f.read()
        for n, line in lines:
            for name in flag_line(line, names, text):
                flagged += 1
                print(f"{path}:{n}: {name}: {line.strip()}")
    if flagged:
        print("  @InternalApi needs an opt-in (@OptIn(InternalApi::class)) or a public alternative.")
    print(f"INTERNAL-API flagged={flagged} files={files} names={len(names)}")
    return 1 if flagged else 0


if __name__ == "__main__":
    sys.exit(main())
