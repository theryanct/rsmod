#!/usr/bin/env python3
"""Fails on added main-source calls to an @InternalApi member that has no opt-in (rsmod-backlog#1382).

Kotlin refuses such a call at compile time (Dad, 77a902432: `npc.clearHeroPoints()`, focused 50676989398
red), but only after a CI compile. This finds it before the push:
- the names: every `fun`/`val`/`var` marked @InternalApi in tracked main Kotlin (the annotation may sit on
  the line before, on the same line, or carry a message over several lines);
- the lines: the lines added since the merge base with --base (default origin/main), committed or not, in
  `*/src/main/*.kt`, that use one of the names: `.name`; `::name` and a bare `name(` (a receiver lambda,
  with/apply, the same package) only for a name no declaration without @InternalApi shares, which could be
  meant instead (Music::hidden). Comments, strings and imports don't count.
Kotlin enforces the opt-in only where the marker class is on the compile classpath: a module whose
build.gradle.kts names engine.annotations, or pluginCommons (which exports it with api()). Other modules
compile such calls (api/game-process's timer processors do), so their lines are not checked.
An opt-in covers only what Kotlin's does: @file:OptIn(InternalApi::class) the whole file; an
@OptIn(InternalApi::class) or an @InternalApi (which propagates) the declaration it sits on, to its closing
brace (a class header may run over lines), or for an expression body to the end of its more-indented lines.
Names too common to tell apart (SKIP) are never flagged.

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


def mask(text):
    """[text] with comments, strings and char literals blanked (newlines kept), so offsets and lines still match."""
    out = list(text)
    i, n = 0, len(text)

    def blank(a, b):
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    while i < n:
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            blank(i, j)
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            blank(i, j)
            i = j
        elif text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            blank(i, j)
            i = j
        elif text[i] in "\"'":
            q, j = text[i], i + 1
            while j < n and text[j] != q and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            blank(i, j + 1)
            i = j + 1
        else:
            i += 1
    return "".join(out)


def _after_parens(text, i):
    """The offset after the balanced (...) that starts at [i]."""
    depth = 0
    while i < len(text):
        depth += {"(": 1, ")": -1}.get(text[i], 0)
        i += 1
        if depth == 0:
            break
    return i


def _internal_decls(code):
    """[(offset of the declaration, name)] of the fun/val/var each @InternalApi in masked [code] marks."""
    out = []
    for a in re.finditer(r"@InternalApi\b", code):
        rest = a.end()
        if code[rest:rest + 1] == "(":
            rest = _after_parens(code, rest)
        m = DECL.search(code, rest, rest + 400)
        if m:
            out.append((m.start(), m.group(1)))
    return out


def declared_names(text):
    """Names of the members marked @InternalApi in [text]."""
    return {name for _, name in _internal_decls(mask(text))}


def shared_names(texts, names):
    """Those of [names] that a declaration without @InternalApi shares: a bare `name(` may be that one."""
    shared = set()
    for text in texts:
        code = mask(text)
        internal = {at for at, _ in _internal_decls(code)}
        for m in DECL.finditer(code):
            if m.group(1) in names and m.start() not in internal:
                shared.add(m.group(1))
    return shared


OPT_IN = re.compile(r"@OptIn\s*\([^)]*\bInternalApi\b|@InternalApi\b")
FILE_OPT_IN = re.compile(r"@file\s*:\s*OptIn\s*\([^)]*\bInternalApi\b")
DECL_KEYWORD = re.compile(r"\b(?:fun|val|var|class|object|interface|constructor)\b")


def _indent(line):
    return len(line) - len(line.lstrip())


def opted_in_spans(code):
    """[(from, to)] offsets of masked [code] that an @OptIn(InternalApi::class) or an @InternalApi covers: the
    declaration it sits on, to its closing brace, or for an expression body to the end of its more-indented lines."""
    spans = []
    for a in OPT_IN.finditer(code):
        if code.startswith("@OptIn", a.start()):
            rest = _after_parens(code, code.index("(", a.start()))
        else:
            rest = _after_parens(code, a.end()) if code[a.end():a.end() + 1] == "(" else a.end()
        k = DECL_KEYWORD.search(code, rest)
        if not k:
            continue
        # A class header may run over lines (`class A` / `@Inject` / `constructor(...)`) to its `{`.
        header = k.group(0) in ("class", "object", "interface")
        i, depth = k.end(), 0
        while i < len(code):
            c = code[i]
            if c in "(<":
                depth += 1
            elif c in ")>" and depth and not (c == ">" and code[i - 1] == "-"):
                depth -= 1
            elif depth == 0 and (c == "{" or (c == "=" and not header)):
                break
            elif depth == 0 and c == "\n" and not header:
                break  # a declaration without a body
            i += 1
        if i >= len(code) or code[i] == "\n":
            spans.append((a.start(), i))
        elif code[i] == "{":
            spans.append((a.start(), _after_braces(code, i)))
        elif code[i] == "=":
            line_start = code.rfind("\n", 0, k.start()) + 1
            own = _indent(code[line_start:code.find("\n", line_start) if "\n" in code[line_start:] else len(code)])
            end = code.find("\n", i)
            while end >= 0:
                nxt = code.find("\n", end + 1)
                line = code[end + 1:nxt if nxt >= 0 else len(code)]
                if not line.strip() or _indent(line) <= own:
                    break
                end = nxt
            spans.append((a.start(), len(code) if end < 0 else end))
    return spans


def _after_braces(code, i):
    depth = 0
    while i < len(code):
        depth += {"{": 1, "}": -1}.get(code[i], 0)
        i += 1
        if depth == 0:
            break
    return i


def flag_file(text, added, names, shared):
    """[(line number, name)] for the [added] (line number, text) lines of [text] that use an @InternalApi name with no
    opt-in covering them: `.name`, `::name`, or, for a name no other declaration [shared], a bare `name(`."""
    code = mask(text)
    if FILE_OPT_IN.search(code):
        return []
    spans = opted_in_spans(code)
    starts = [0]
    for line in code.split("\n"):
        starts.append(starts[-1] + len(line) + 1)
    lines = code.split("\n")
    out = []
    for n, _ in added:
        if n < 1 or n > len(lines):
            continue
        at, line = starts[n - 1], lines[n - 1]
        if any(a <= at < b for a, b in spans):
            continue
        if re.match(r"\s*import\b", line):
            continue  # an import needs no opt-in; the call does
        for name in sorted(names - SKIP):
            e = re.escape(name)
            if re.search(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?" + e + r"\b", line):
                continue
            # `Music::hidden` is another class's: a reference to a shared name can't be told apart.
            if re.search(r"\.\s*" + e + r"\b", line) or (
                name not in shared and re.search(r"::\s*" + e + r"\b|(?<![\w.:])" + e + r"\s*\(", line)
            ):
                out.append((n, name))
    return out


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
    names, texts = set(), []
    for path in git(a.root, "ls-files", "*.kt").splitlines():
        if not is_main_kt(path):
            continue
        with open(os.path.join(a.root, path), encoding="utf-8", errors="replace") as f:
            texts.append(f.read())
        if ANNOTATION in texts[-1]:
            names |= declared_names(texts[-1])
    any_decl = re.compile(r"\b(?:fun|val|var)\s[^\n]*\b(?:" + "|".join(map(re.escape, sorted(names))) + r")\b") if names else None
    shared = shared_names([t for t in texts if any_decl and any_decl.search(t)], names)
    flagged, files, modules = 0, 0, {}
    for path, lines in sorted(added_lines(a.root, a.base).items()):
        full = os.path.join(a.root, path)
        if not os.path.exists(full) or not module_sees_marker(a.root, path, modules):
            continue
        files += 1
        with open(full, encoding="utf-8", errors="replace") as f:
            text = f.read()
        by_line = dict(lines)
        for n, name in flag_file(text, lines, names, shared):
            flagged += 1
            print(f"{path}:{n}: {name}: {by_line[n].strip()}")
    if flagged:
        print("  @InternalApi needs an opt-in (@OptIn(InternalApi::class)) or a public alternative.")
    print(f"INTERNAL-API flagged={flagged} files={files} names={len(names)} shared={len(shared)}")
    return 1 if flagged else 0


if __name__ == "__main__":
    sys.exit(main())
