#!/usr/bin/env python3
"""Rail rows for tools/ci/verify.py (v8 §4 R0c, L2; manager's reviewed answers 2026-12-12). Pure
functions: no git, gh, files or clock (callers pass text and lists), so tools/ci/rail_rows_test.py
pins every must-fail and must-pass case in Batch boot. All three rows are enforced (checks.touched).

  ratchet-guard  a `*_baseline.*` / allow-list data file under tools/, or the [gates] / [fixtures]
                 tables of tools/ci/features.toml, may only lose lines; added lines fail unless the
                 SHIP file says `ratchet-guard: <reason>`.
  ci-rail        a diff touching .github/**, a gate file or a fixture must be named in the SHIP file
                 (`ci-rail: <reason>`). A touched gate SCRIPT (.py/.sh, not a test) must be mapped in
                 features.toml [gates] to fixtures, one of them in the same diff, and every mapped
                 fixture's signal ([fixtures]) must be in the head's Batch boot log. Unmapped -> fail.
                 `python -m tools...` or `working-directory: tools...` in .github is unhandled -> fail.
  diff-requires  commits citing a ledger id (ESC-n) in merge-base..sha must include a file under an
                 integration source set or a tool fixture, unless the SHIP file says `no-test: <reason>`.
                 Deleted files do not count (the caller passes --diff-filter=d paths).

Gate set (computed, never hand-listed), from BOTH the merge base and the head so one diff cannot drop
the workflow line and change the gate together: every file under tools/ named in .github/** (any
extension), all of tools/ci/**, tools/quest-check/**, tools/lint/**, and what gate code calls: local
Python imports and file names in strings or shell paths (`$(dirname "$0")/lazyfind.py`).
Limit: verify.py imports check_record from ~/.claude/hooks, outside the repo and outside this walk.
"""
import fnmatch
import os
import posixpath
import re
import sys
import tomllib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import baseline_ratchet  # noqa: E402  (one list of shrink-only files: its PATTERNS and EXEMPT)

SHIP_KEYS = ("ratchet-guard", "ci-rail", "no-test")
ESC_RX = re.compile(r"\bESC-\d+\b", re.I)
GATE_DIRS = ("tools/ci/", "tools/quest-check/", "tools/lint/")
CODE_EXT = (".py", ".sh")
GUARDED_TABLES = ("gates", "fixtures")
FEATURES = "tools/ci/features.toml"

TOOLS_TOKEN = re.compile(r"tools/[\w./-]+")
FILE_TOKEN = re.compile(r"([\w-][\w.-]*\.(?:py|sh))\b")
IMPORT_RX = re.compile(r"^\s*(?:from\s+([\w.]+)\s+import\b|import\s+([\w.]+(?:\s*,\s*[\w.]+)*))", re.M)
UNHANDLED = [
    (re.compile(r"python[\d.]*\s+(?:-\S+\s+)*-m\s+tools\b"), "`python -m tools...` (module run the gate walk cannot follow)"),
    (re.compile(r"working-directory:\s*['\"]?\.?/?tools\b"), "`working-directory:` into tools/ (relative calls the walk cannot follow)"),
    (re.compile(r"\b(?:cd|pushd)\s+['\"]?\.?/?tools\b"), "`cd`/`pushd` into tools/ (relative calls the walk cannot follow)"),
]


def parse_ship(text):
    """{key: reason} for the SHIP keys named at line start with a non-empty reason."""
    out = {}
    for line in (text or "").splitlines():
        k, sep, reason = line.strip().partition(":")
        if sep and k.strip() in SHIP_KEYS and reason.strip():
            out.setdefault(k.strip(), reason.strip())
    return out


def is_test(path):
    name = posixpath.basename(path)
    return name.endswith(".py") and (name.endswith("_test.py") or name.startswith("test_"))


def is_code(path):
    return path.endswith(CODE_EXT) and not is_test(path)


# ---- gate set -----------------------------------------------------------------------------------

def module_index(tree):
    """{module name: [tools/**/<name>.py]}: a bare import may reach any tools/ dir through a
    sys.path.insert, so it resolves to every same-named module under tools/ (fails closed)."""
    idx = {}
    for p in tree:
        if p.startswith("tools/") and p.endswith(".py"):
            idx.setdefault(posixpath.basename(p)[:-3], []).append(p)
    return idx


def _refs(path, text, tree, index):
    """Repo files a gate code file calls: imports (any tools/ dir), tools/ paths, file names next to it."""
    d = posixpath.dirname(path)
    out = set()
    for m in IMPORT_RX.finditer(text):
        for mod in (m.group(1) or m.group(2) or "").split(","):
            mod = mod.strip().split(" ")[0]
            first = mod.split(".")[0]
            for cand in [posixpath.join(d, first + ".py"), mod.replace(".", "/") + ".py"] + index.get(first, []):
                if cand in tree:
                    out.add(cand)
    for tok in TOOLS_TOKEN.findall(text):
        if tok.rstrip(".") in tree:
            out.add(tok.rstrip("."))
    for name in FILE_TOKEN.findall(text):
        cand = posixpath.join(d, name)
        if cand in tree:
            out.add(cand)
    return out


def gate_set(tree, read):
    """tree: every path at one revision; read(path) -> text or None. -> (gates, unhandled problems)."""
    tree = set(tree)
    gates, problems = set(), []
    for p in sorted(x for x in tree if x.startswith(".github/")):
        text = read(p) or ""
        for tok in TOOLS_TOKEN.findall(text):
            if tok.rstrip(".") in tree:
                gates.add(tok.rstrip("."))
        for rx, why in UNHANDLED:
            if rx.search(text):
                problems.append(f"{p}: {why}")
    gates |= {p for p in tree if p.startswith(GATE_DIRS)}
    todo = [p for p in gates if p.endswith(CODE_EXT)]
    seen, index = set(), module_index(tree)
    while todo:
        p = todo.pop()
        if p in seen:
            continue
        seen.add(p)
        for r in _refs(p, read(p) or "", tree, index):
            if r not in gates:
                gates.add(r)
                if r.endswith(CODE_EXT):
                    todo.append(r)
    return gates, problems


# ---- ratchet-guard ------------------------------------------------------------------------------

def is_guarded(path):
    """Shrink-only data under tools/: baseline_ratchet's PATTERNS (baselines, allow lists, suppress
    lists, *_max.txt) plus any *_baseline.* / *allow* data file, minus its EXEMPT (lists where growth is
    progress, e.g. dod_done). Scripts are code, not lists."""
    if not path.startswith("tools/") or path.endswith(CODE_EXT) or path in baseline_ratchet.EXEMPT:
        return False
    name = posixpath.basename(path)
    return ("_baseline." in name or "allow" in name
            or any(fnmatch.fnmatch(path, g) for g in baseline_ratchet.PATTERNS))


def _tables(text, tables):
    try:
        cfg = tomllib.loads(text or "")
    except tomllib.TOMLDecodeError:
        return None
    return {t: cfg.get(t) if isinstance(cfg.get(t), dict) else {} for t in tables}


def table_growth(base_text, head_text, tables=GUARDED_TABLES):
    """Entries of features.toml [gates]/[fixtures] that are new or changed at the head (parsed, so
    header spelling, comments and quoting cannot hide them). An unparsable head counts as growth."""
    base = _tables(base_text, tables) or {t: {} for t in tables}
    head = _tables(head_text, tables)
    if head is None:
        return 1
    return sum(1 for t in tables for k, v in head[t].items() if base[t].get(k) != v)


def ratchet_guard(added, ship, features_added=0):
    """added: {path: added line count} (`git diff --numstat --text --no-renames`; an unreadable count
    is passed as >= 1); features_added: table_growth() of features.toml."""
    grew = {p: n for p, n in sorted(added.items()) if is_guarded(p) and n > 0}
    if features_added:
        grew[f"{FEATURES} [gates]/[fixtures]"] = features_added
    if not grew:
        return True, "no baseline, allow-list or gate-map line added"
    what = ", ".join(f"{p} +{n}" for p, n in grew.items())
    if "ratchet-guard" in ship:
        return True, f"lines added ({what}); SHIP: {ship['ratchet-guard']}"
    return False, f"lines added to shrink-only lists ({what}); the SHIP file must say `ratchet-guard: <reason>`"


# ---- ci-rail ------------------------------------------------------------------------------------

def ci_rail(changed, ship, gates, gmap, fixtures, found, unhandled=()):
    """changed: --no-renames paths (deletions included); gates: gate_set(base) | gate_set(head);
    gmap: {gate script: [fixtures]}; fixtures: {fixture: signal}; found: {signal: bool} in the
    head's Batch boot log; unhandled: gate_set problems from base and head."""
    problems = list(unhandled)
    fixture_paths = set(fixtures) | {f for fs in gmap.values() for f in fs}
    hit = [p for p in changed if p.startswith(".github/") or p in gates or p in fixture_paths]
    if not hit and not problems:
        return True, "no .github/, gate or fixture change"
    if hit and "ci-rail" not in ship:
        problems.append("the SHIP file must say `ci-rail: <reason>`")
    for p in hit:
        if not (p in gates and is_code(p)):
            continue
        fx = gmap.get(p) or []
        if not fx:
            problems.append(f"{p} is a gate with no fixture: map it in features.toml [gates] and add the fixture in this diff")
            continue
        if not any(f in changed for f in fx):
            problems.append(f"{p} changed without one of its fixtures {fx}")
        for f in fx:
            sig = fixtures.get(f)
            if not sig:
                problems.append(f"fixture {f} has no signal in features.toml [fixtures]")
            elif not found.get(sig):
                problems.append(f"fixture {f}: signal {sig!r} not in the head's Batch boot log")
    if problems:
        return False, "; ".join(problems) + (f" (rail paths: {hit[:6]})" if hit else "")
    return True, f"rail paths {hit[:6]}; SHIP: {ship['ci-rail']}"


# ---- diff-requires ------------------------------------------------------------------------------

def is_test_path(path):
    return fnmatch.fnmatch(path, "*/src/integration/*") or (path.startswith("tools/") and is_test(path))


def diff_requires(messages, paths, ship):
    """messages: commit messages in merge-base..sha; paths: --no-renames --diff-filter=d paths."""
    ids = sorted({m for msg in messages for m in ESC_RX.findall(msg or "")})
    if not ids:
        return True, "no ledger id cited"
    tests = [p for p in paths if is_test_path(p)]
    if tests:
        return True, f"{', '.join(ids)}: test(s) in diff {tests[:4]}"
    if "no-test" in ship:
        return True, f"{', '.join(ids)}: no test; SHIP no-test: {ship['no-test']}"
    return False, (f"{', '.join(ids)} cited but the diff includes no integration test or tool fixture; "
                   "add one or have the SHIP file say `no-test: <reason>`")
