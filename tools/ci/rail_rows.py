#!/usr/bin/env python3
"""Rail rows for tools/ci/verify.py (v8 §4 R0c, L2; manager's reviewed answers 2026-12-12). Pure
functions: no git, gh, files or clock (callers pass text and lists), so tools/ci/rail_rows_test.py
pins every must-fail and must-pass case in Batch boot. All three rows are enforced (checks.touched).

  ratchet-guard  a `*_baseline.*` / allow-list data file under tools/, or the [gates] / [fixtures]
                 tables of tools/ci/features.toml, may only lose lines; added lines fail unless the
                 SHIP file says `ratchet-guard: <reason>` and names each added row (a changed one too):
                 `ratchet-guard: <list>: <row id>: <why>`, one line per row (tools/ci/list_keys.row_id).
  ci-rail        a diff touching .github/**, a gate file or a fixture must be named in the SHIP file
                 (`ci-rail: <reason>`). A touched gate SCRIPT (.py/.sh, not a test) must be mapped in
                 features.toml [gates] to fixtures, one of them in the same diff, and every mapped
                 fixture's signal ([fixtures]) must be in the head's Batch boot log. Unmapped -> fail.
                 `python -m tools...` or `working-directory: tools...` in .github is unhandled -> fail.
                 Deleting a gate script (manager 12-12) needs `ci-rail: delete <path>: <reason>`, no
                 head gate file still naming it, and its own fixture + [gates]/[fixtures] entries gone
                 in the same diff. A rename that stays in the head's gate set is a touch (the new path
                 needs its mapping and fixture); a rename out of it is a deletion.
                 Lists with their own checker (baseline_ratchet DELEGATE) are not ratchet-guarded here.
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
import list_keys  # noqa: E402  (the key a reviewer names a row by)

SHIP_KEYS = ("ratchet-guard", "ci-rail", "no-test", "no-scenario")
SHIP_ROWS = "ratchet-guard lines"  # every `ratchet-guard:` line of the SHIP, for the rows they name; no SHIP key has a space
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
            if k.strip() == "ratchet-guard":
                out[SHIP_ROWS] = out.get(SHIP_ROWS, ()) + (line.strip(),)
    return out


DELETE_RX = re.compile(r"^\s*ci-rail:\s*delete\s+(\S+?):\s*(\S.*)$", re.M)


def ship_deletes(text):
    """{path: reason} from SHIP lines `ci-rail: delete <path>: <reason>`."""
    return {m.group(1): m.group(2).strip() for m in DELETE_RX.finditer(text or "")}


def still_invoked(path, head_gate_texts, by_name=True):
    """Head gate files (.github/** + gate code, {path: text}) that still name `path`: its full path,
    and with by_name its file name or (for .py) an `import mod` / `from mod import`. Over-inclusive on
    purpose: a comment naming it also blocks the deletion (fails closed). A rename keeps its file
    name, so renames check the full old path only (by_name=False)."""
    name = posixpath.basename(path)
    rx = None
    if by_name and name.endswith(".py"):
        mod = re.escape(name[:-3])
        rx = re.compile(rf"^\s*(?:from\s+{mod}\b|import\s+(?:[\w.]+\s*,\s*)*{mod}\b)", re.M)
    return sorted(p for p, t in head_gate_texts.items()
                  if p != path and (path in t or (by_name and (name in t or (rx and rx.search(t))))))


def is_test(path):
    name = posixpath.basename(path)
    return name.endswith(".py") and (name.endswith("_test.py") or name.startswith("test_"))


# Gate DATA that decides a release's route as much as a script does (tools-only review B1, 12-24): a change to one
# needs a mapped fixture in the same diff, like a gate script. tools_only_test.py pins both files' contents, so a
# widened list or a shrunk standard set is red there AND here unless the test changes with it.
# notice_places_allow.tsv (3.5, op_new): each row lets a boss notice stand away from its arena; op_new_test.py pins the
# rows by name.
GATE_DATA = ("tools/ci/tools_only_paths.tsv", "tools/ci/standard_set.txt", "tools/ci/notice_places_allow.tsv")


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
    progress, e.g. dod_done) and its DELEGATE (lists with their own direction-aware checker, e.g.
    strict_gate_baseline.tsv -> strict_gate.py --check-diff, which baseline_ratchet runs in boot under
    the static-gates row). Scripts are code, not lists."""
    if (not path.startswith("tools/") or path.endswith(CODE_EXT) or path in baseline_ratchet.EXEMPT
            or path in baseline_ratchet.DELEGATE):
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


RATCHET = "tools/ci/baseline_ratchet.py"


EXEMPT_NAMES = ("EXEMPT", "DELEGATE")


def _exemption_sets(text):
    """({name: set}, other_writes) for baseline_ratchet's EXEMPT and DELEGATE (DELEGATE keys), parsed,
    never run. other_writes counts every write besides one plain top-level `NAME = <literal>`:
    `|=`, annotated or nested assignments, `.add()`/`.update()`-style calls, subscript stores. Any of
    those can grow a list the literal does not show. None when unparsable or not a literal."""
    import ast
    out, other, seen = {n: set() for n in EXEMPT_NAMES}, 0, set()
    try:
        tree = ast.parse(text or "")
        top = set()
        for node in tree.body:
            if isinstance(node, ast.Assign) and len(node.targets) == 1 and getattr(node.targets[0], "id", None) in out:
                name = node.targets[0].id
                if name in seen:
                    other += 1  # a second top-level assignment overrides the first
                seen.add(name)
                out[name] = set(ast.literal_eval(node.value))
                top.add(id(node))
        top_targets = {id(n.targets[0]) for n in tree.body if id(n) in top}
        for node in ast.walk(tree):
            # Any binding of the name besides the top-level literal: nested/annotated/augmented
            # assignment, for/with/except targets, walrus, del (Store/Del ctx all rebind it).
            if isinstance(node, ast.Name) and node.id in out and not isinstance(node.ctx, ast.Load) \
                    and id(node) not in top_targets:
                other += 1
            elif isinstance(node, ast.arg) and node.arg in out:
                other += 1  # a parameter named EXEMPT shadows the list
            elif isinstance(node, ast.alias) and (node.asname or node.name.split(".")[-1]) in out:
                other += 1  # `from x import y as EXEMPT` / `import EXEMPT`
            elif isinstance(node, ast.alias) and node.name.split(".")[-1] in out:
                other += 1  # importing the list into another name
            elif isinstance(node, (ast.Assign, ast.AnnAssign, ast.NamedExpr)) \
                    and isinstance(node.value, ast.Name) and node.value.id in out:
                other += 1  # aliasing: X = EXEMPT; X.add(...) mutates the list through X
            elif isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) \
                    and getattr(node.func.value, "id", None) in out:
                other += 1
            elif isinstance(node, ast.Subscript) and isinstance(node.ctx, ast.Store) \
                    and getattr(node.value, "id", None) in out:
                other += 1
    except Exception:  # noqa: BLE001  (syntax error, non-literal, unhashable: all fail closed)
        return None
    return out, other


def exemption_growth(base_text, head_text):
    """Paths the head ADDS to baseline_ratchet's EXEMPT or DELEGATE, plus any new write to them other
    than the plain literal (review #295 r2 item 3). Both lists take a file out of ratchet-guard, and
    rail_rows reads them from the head checkout, so growth is judged against the base. An unparsable
    head counts as growth."""
    base = _exemption_sets(base_text) or ({n: set() for n in EXEMPT_NAMES}, 0)
    head = _exemption_sets(head_text)
    if head is None:
        return 1
    return sum(len(head[0][k] - base[0][k]) for k in head[0]) + max(0, head[1] - base[1])


def numstat_z(text):
    """`git diff --numstat -z --no-renames` -> {path: added lines}; an unreadable count ("-", binary)
    is 1 (growth, fails closed). Records are "added<TAB>deleted<TAB>path<NUL>"; a path keeps tabs."""
    out = {}
    for rec in (text or "").split("\0"):
        if rec.count("\t") < 2:
            continue
        a, _, p = rec.split("\t", 2)
        out[p] = int(a) if a.isdigit() else 1
    return out


def renames_z(text):
    """`git diff --name-status -z -M --diff-filter=R` -> {old: new}. Tokens come in triples
    "R<score>", old, new (NUL-separated, raw paths)."""
    toks = [t for t in (text or "").split("\0") if t]
    return {toks[i + 1]: toks[i + 2] for i in range(0, len(toks) - 2, 3) if toks[i].startswith("R")}


class AddedLines(dict):
    """{path: added line count}, plus .rows {path: [the rows themselves]} (list_keys.added_rows of the same diff)."""

    def __init__(self, counts, rows):
        super().__init__(counts)
        self.rows = rows


TOOLS_LIST = GATE_DATA[0]


def rows_read(path):
    """The lists whose added rows verify reads for ratchet_guard: the shrink-only lists, and the tools-only list (S2).
    B2 (12-24 review): the tools-only list is no shrink-only list, so verify read none of its rows and S2 refused every
    added line of it, named or not."""
    return is_guarded(path) or path == TOOLS_LIST


def _tools_rows(added):
    """The added rows of the tools-only list that are not `full` rows (nor comments or blanks); [] when it gained none;
    None when it gained lines but the rows can't be told."""
    if added.get(TOOLS_LIST, 0) <= 0:
        return []
    rows = getattr(added, "rows", None)
    if rows is None or TOOLS_LIST not in rows:
        return None
    return [r for r in rows[TOOLS_LIST] if r.strip() and not r.startswith("#") and r.split("\t", 1)[0] != "full"]


def ratchet_guard(added, ship, features_added=0, exempt_added=0):
    """added: AddedLines (`git diff --numstat --text --no-renames` counts, with the rows; an unreadable count
    is passed as >= 1); features_added: table_growth() of features.toml; exempt_added:
    exemption_growth() of baseline_ratchet.py. The SHIP names each added row (Ryan 2026-12-23: a reviewer approves
    rows, not a count): `ratchet-guard: <list>: <row id>: <why>`, one line per row, the id as list_keys.row_id reads
    it (the row's exact columns joined by " | "). A list that grew
    by comments or blank lines only, and the gate tables, need the plain `ratchet-guard: <reason>`."""
    grew = {p: n for p, n in sorted(added.items()) if is_guarded(p) and n > 0}
    # S2 (12-24): the tools-only list is an allow list too: every added row that is not a `full` row (a new tools row, a
    # full row turned tools) must be named like a grown baseline row. Added full rows, comments and blanks are stricter.
    # Rows that can't be read while the list grew count as growth (fail closed).
    loose = _tools_rows(added)
    if loose is None or loose:
        grew[TOOLS_LIST] = added.get(TOOLS_LIST, 0) if loose is None else len(loose)
    if features_added:
        grew[f"{FEATURES} [gates]/[fixtures]"] = features_added
    if exempt_added:
        grew[f"{RATCHET} EXEMPT/DELEGATE"] = exempt_added
    if not grew:
        return True, "no baseline, allow-list or gate-map line added"
    what = ", ".join(f"{p} +{n}" for p, n in grew.items())
    if "ratchet-guard" not in ship:
        return False, f"lines added to shrink-only lists ({what}); the SHIP file must say `ratchet-guard: <reason>`"
    lists, rows = [p for p in grew if p in added], getattr(added, "rows", None)
    if lists and rows is None:
        return False, f"lines added ({what}), but not which rows: nobody can tell whether the SHIP names them"
    if loose is None:
        return False, f"lines added to {TOOLS_LIST}, but not which rows: nobody can tell whether the SHIP names them"
    lines = ship.get(SHIP_ROWS, ())
    unnamed = [f"{p}: {rid}" for p in lists
               for rid in list_keys.unnamed(lines, "ratchet-guard:", p, loose if p == TOOLS_LIST else rows.get(p, []))]
    if unnamed:
        return False, (f"rows added that the SHIP does not name ({'; '.join(unnamed[:8])}"
                       f"{' ...' if len(unnamed) > 8 else ''}): give each `ratchet-guard: <list>: <row id>: <why>`")
    return True, f"lines added ({what}), each row named; SHIP: {ship['ratchet-guard']}"


# ---- ci-rail ------------------------------------------------------------------------------------

def _touch_rule(p, changed, gmap, fixtures, found):
    """A touched (or renamed-to) gate script: mapped, a fixture in the diff, every signal in boot."""
    fx = gmap.get(p) or []
    if not fx:
        return [f"{p} is a gate with no fixture: map it in features.toml [gates] and add the fixture in this diff"]
    out = [] if any(f in changed for f in fx) else [f"{p} changed without one of its fixtures {fx}"]
    for f in fx:
        sig = fixtures.get(f)
        if not sig:
            out.append(f"fixture {f} has no signal in features.toml [fixtures]")
        elif not found.get(sig):
            out.append(f"fixture {f}: signal {sig!r} not in the head's Batch boot log")
    return out


def _delete_rule(p, d, gmap, fixtures):
    """A gate script gone at the head (not renamed): named for deletion, nothing still calls it, and
    its own fixtures and map entries are gone too (a fixture another gate still maps stays)."""
    out = []
    if p not in d["deletes"]:
        out.append(f"{p} deleted: the SHIP file must say `ci-rail: delete {p}: <reason>`")
    if d["invoked"].get(p):
        out.append(f"{p} deleted but still named by {d['invoked'][p][:4]}")
    if p in gmap:
        out.append(f"{p} deleted but still mapped in features.toml [gates]")
    # A fixture stays only if another live gate maps it: not the gate's own new (non-gate) path after a
    # move out, and not a [gates] key that is no gate at the head.
    own = {p, d["renames"].get(p)}
    still_used = {f for g, fs in gmap.items() if g not in own
                  and (d["head_gates"] is None or g in d["head_gates"]) for f in fs}
    for f in d["base_gmap"].get(p, []):
        if f in still_used:
            continue
        if f in d["renames"]:
            out.append(f"{p} deleted but its fixture {f} was renamed to {d['renames'][f]}, not removed")
        elif f not in d["deleted"]:
            out.append(f"{p} deleted but its fixture {f} is kept")
        if f in fixtures:
            out.append(f"{p} deleted but {f} is still in features.toml [fixtures]")
    return out


# head_gates: gate_set(head) alone. None (not given) treats every rename as staying a gate (a touch);
# verify.py always passes it.
NO_DELETIONS = {"deleted": set(), "renames": {}, "base_gmap": {}, "deletes": {}, "invoked": {}, "invoked_path": {},
                "head_gates": None}


def ci_rail(changed, ship, gates, gmap, fixtures, found, unhandled=(), dels=None):
    """changed: --no-renames paths (deletions included); gates: gate_set(base) | gate_set(head);
    gmap: {gate script: [fixtures]} and fixtures: {fixture: signal} at the head; found: {signal: bool}
    in the head's Batch boot log; unhandled: gate_set problems from base and head.
    dels: {"deleted": paths gone at the head, "renames": {old: new} (-M), "base_gmap": base [gates],
    "deletes": ship_deletes(), "invoked": {deleted path: head gate files still naming it}}."""
    d = dict(NO_DELETIONS, **(dels or {}))
    problems = list(unhandled)
    base_fixture_paths = {f for fs in d["base_gmap"].values() for f in fs}
    fixture_paths = set(fixtures) | {f for fs in gmap.values() for f in fs} | base_fixture_paths
    hit = [p for p in changed if p.startswith(".github/") or p in gates or p in fixture_paths or p in GATE_DATA]
    if not hit and not problems:
        return True, "no .github/, gate or fixture change"
    if hit and "ci-rail" not in ship:
        problems.append("the SHIP file must say `ci-rail: <reason>`")
    gone_gates = {p for p in d["deleted"] if p in gates and is_code(p)}
    for p in hit:
        moved_out = (p in d["renames"] and p in gates and is_code(p)
                     and d["head_gates"] is not None and d["renames"][p] not in d["head_gates"])
        if moved_out:
            # Manager 12-12: a rename whose new path is no gate at the head (tools/attic/...) retires
            # the gate, so it is a deletion: `delete` line, nothing calling it, fixture removed.
            problems += _delete_rule(p, d, gmap, fixtures)
        elif p in d["renames"] and (p in gates and is_code(p) or p in base_fixture_paths):
            # A rename is a touch: the new path carries the gate (or fixture) and its mapping.
            new = d["renames"][p]
            if p in gates and is_code(p):
                problems += _touch_rule(new, changed, gmap, fixtures, found)
                if d["invoked_path"].get(p):
                    problems.append(f"{p} renamed to {new} but {d['invoked_path'][p][:4]} still call the old path")
            elif new not in fixtures:
                problems.append(f"fixture {p} renamed to {new} but {new} has no [fixtures] signal")
        elif p in d["deleted"] and p in gates and is_code(p):
            problems += _delete_rule(p, d, gmap, fixtures)
        elif p in d["deleted"] and p in base_fixture_paths:
            owners = [g for g, fs in d["base_gmap"].items() if p in fs]
            live = [g for g in owners if g not in gone_gates]
            if live:
                problems.append(f"fixture {p} deleted while its gate(s) {live} stay")
        elif p in gates and is_code(p):
            problems += _touch_rule(p, changed, gmap, fixtures, found)
        elif p in GATE_DATA and p not in d["deleted"]:
            problems += _touch_rule(p, changed, gmap, fixtures, found)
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


# ---- scenario-test (v8 V3) ----------------------------------------------------------------------

def scenario_module(path):
    """The non-quest content module an ADDED path creates or extends, else None.
    content/<...>/src/main/**/*.kt -> the path before /src/; content/<...>/build.gradle.kts (a new
    module) -> its dirname. content/quests/** is graded by the quest loop, not V3."""
    if not path.startswith("content/") or path.startswith("content/quests/"):
        return None
    if posixpath.basename(path) == "build.gradle.kts":
        d = posixpath.dirname(path)
        return d if d != "content" else None
    i = path.find("/src/main/")
    if i > 0 and path.endswith(".kt"):
        return path[:i]
    return None


def constituent_rows(rail, paths_nr, packages):
    """bundle_check (ii): one constituent's ratchet-guard, ci-rail, diff-requires and scenario-test on
    what its merge added to the bundle line (first parent..merge), read against its SHIP text.
    rail: verify.rail_inputs() for that
    range; paths_nr: its --no-renames paths; packages: {integration test path: package}.
    -> ([problem lines, each prefixed with its row], {module: [scenario test classes]})."""
    out = []
    ok, d = ratchet_guard(rail["added"], rail["ship"], rail["features_added"], rail["exempt_added"])
    if not ok:
        out.append(f"ratchet-guard: {d}")
    ok, d = ci_rail(paths_nr, rail["ship"], rail["gates"], rail["gmap"], rail["fixtures"], rail["found"],
                    rail["unhandled"], rail["dels"])
    if not ok:
        out.append(f"ci-rail: {d}")
    ok, d = diff_requires(rail["messages"], rail["kept"], rail["ship"])
    if not ok:
        out.append(f"diff-requires: {d}")
    ok, d, classes = scenario_test(rail["added_paths"], rail["kept"], rail["ship"], packages)
    if not ok:
        out.append(f"scenario-test: {d}")
    return out, classes


def scenario_tests(module, changed):
    """Kotlin files under <module>/src/integration/kotlin/ the diff adds or changes (no resources)."""
    root = module + "/src/integration/kotlin/"
    return sorted(p for p in changed if p.startswith(root) and p.endswith(".kt"))


def scenario_class(path, packages):
    """Fully qualified class for a test file: its `package` line (packages: {path: package}) + stem,
    the name the JUnit XML carries. Simple names collide across modules, so never match on those."""
    stem = posixpath.basename(path)[:-3]
    pkg = (packages or {}).get(path)
    return f"{pkg}.{stem}" if pkg else stem


def scenario_test(added, changed, ship, packages=None):
    """added: --no-renames --diff-filter=A paths (a file renamed into src/main counts as added);
    changed: --no-renames --diff-filter=d paths. -> (ok, detail, {module: [test classes]}).

    A non-quest content module that gains a source file (or is new) must gain or change a test
    class in its own integration source set, unless the SHIP file says `no-scenario: <reason>`.
    Known gap (v8 wording, "adds"): a feature written into an EXISTING file does not trigger it.
    The classes returned must then have run (scenario_junit)."""
    mods = sorted({m for m in (scenario_module(p) for p in added) if m})
    if not mods:
        return True, "no non-quest content source file or module added", {}
    classes, missing = {}, []
    for m in mods:
        tests = scenario_tests(m, changed)
        if tests:
            classes[m] = [scenario_class(t, packages) for t in tests]
        else:
            missing.append(m)
    if missing and "no-scenario" not in ship:
        return False, (f"no integration test added or changed for {missing} (add one under "
                       "<module>/src/integration/kotlin/, or the SHIP file says `no-scenario: <reason>`)"), classes
    why = f"; SHIP no-scenario: {ship['no-scenario']} for {missing}" if missing else ""
    return True, f"tests {classes}{why}", classes


def scenario_junit(classes, counts):
    """classes: {module: [fully qualified class]}; counts: {fully qualified class: (tests,
    failures+errors)} from the gated run's JUnit XML (unsplit names, so a same-named class in
    another module never stands in). Every *Test class must have >= 1 testcase and none red, and
    each module needs at least one class that ran (an empty class, or a module with no integration
    task, fails)."""
    get = lambda c: counts.get(c, (0, 0))  # noqa: E731
    bad = []
    for m, cs in sorted(classes.items()):
        bad += [c for c in cs if (c.endswith("Test") and get(c)[0] < 1) or get(c)[1] > 0]
        if not any(get(c)[0] >= 1 for c in cs):
            bad.append(f"{m}: no class ran")
    lines = [f"{c}: tests={get(c)[0]} failures={get(c)[1]}" for cs in classes.values() for c in cs]
    return (not bad), lines, ("scenario classes ran" if not bad else f"not run/red: {bad}")
