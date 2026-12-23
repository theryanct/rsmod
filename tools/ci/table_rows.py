#!/usr/bin/env python3
"""Row by row: which keys of a data table a change adds, changes or removes (affected_tests.py, "rows").

A table with one key per row (table_rows.tsv names each one, with the tests that load and check all of it) is read
the way its loader reads it. Then:
  - a purely new row, under a key the table did not have: only the names of that key (the npc a drop table is for,
    the varp a .sym row declares) lead to tests, plus the table's own whole-table tests;
  - a changed or removed row: every name in its old and its new text, as the "names" rule has always done;
  - anything this can't vouch for gives None, and the caller falls back to the "names" rule for the whole diff:
    a line the loader would not take, a duplicate key (a new row that overwrites an old one), rows whose order
    changed, a change before the first row (a header, a default), a numeric id with no name in .data/symbols,
    a shared drop table that changed (every table referring to it would change), a .sym id or name used again.
Comments and blank lines count only where the loader reads them (drop and clue tables drop `#...`; a .sym file has none).

Usage (fixtures): python3 -I tools/ci/table_rows_test.py
"""
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
NAME_RX = re.compile(r"[a-z][a-z0-9]*(?:_[a-z0-9]+)+|(?<=[\"'])[a-z][a-z0-9_]{2,}(?=[\"'])")
CELL_RX = re.compile(r"[a-z][a-z0-9_]{2,}")
INT_RX = re.compile(r"-?\d+")
SYM_DIR = ".data/symbols/"


class Rows:
    """The result for one file: {key: names} of the new keys, and the names of the changed and removed rows."""

    def __init__(self, added, changed, removed, names):
        self.added, self.changed, self.removed, self.names = added, changed, removed, names

    def __repr__(self):
        return f"Rows(added={sorted(self.added)}, changed={sorted(self.changed)}, removed={sorted(self.removed)})"


def tables(path=None):
    """[(path or folder/, kind, whole-table test classes, why)] of table_rows.tsv."""
    out = []
    for line in open(path or os.path.join(HERE, "table_rows.tsv"), encoding="utf-8"):
        if line.strip() and not line.startswith("#"):
            where, kind, tests, why = line.rstrip("\n").split("\t")
            assert kind in PARSERS and why.strip() and tests.strip(), line
            out.append((where, kind, [t for t in tests.split(",") if t and t != "-"], why))
    return out


def table_of(path, rows=None):
    """(kind, whole-table tests) of the table_rows.tsv row for this file, or None: only listed tables are read by row."""
    for where, kind, tests, _why in rows if rows is not None else tables():
        if path == where or where.endswith("/") and path.startswith(where) and path.endswith("." + kind):
            return kind, tests
    return None


_NPC_NAMES = {}


def npc_names(root=ROOT):
    """{id: name} of .data/symbols/npc.sym."""
    if root not in _NPC_NAMES:
        p = os.path.join(root, SYM_DIR, "npc.sym")
        rows = {}
        if os.path.exists(p):
            for line in open(p, encoding="utf-8"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) == 2 and INT_RX.fullmatch(parts[0]):
                    rows[int(parts[0])] = parts[1]
        _NPC_NAMES[root] = rows
    return _NPC_NAMES[root]


class Bad(Exception):
    """The loader would not read this as the parser does: the caller falls back."""


INT_MAX = 2**31 - 1


def ints(*cells, least=None):
    """Each cell a number as the loader's toInt() reads it (in the Int range), at least [least]; written plainly
    (no leading zero or plus): `01` beside `1` would be one key to the loader and two here."""
    for c in cells:
        if not INT_RX.fullmatch(c) or str(int(c)) != c or not -INT_MAX - 1 <= int(c) <= INT_MAX:
            raise Bad(f"not a plain number: {c!r}")
        if least is not None and int(c) < least:
            raise Bad(f"{c} is below {least}: the loader refuses it")


def ids_to_names(cells, npcs):
    out = set()
    for c in cells.split(","):
        ints(c)
        if int(c) not in npcs:
            raise Bad(f"npc id {c} has no name in npc.sym")
        out.add(npcs[int(c)])
    return out


def names_in(text):
    """The game names in a row, as affected_tests.row_names finds them (words with an underscore, quoted names, tsv cells)."""
    out = set(NAME_RX.findall(text))
    for line in text.splitlines():
        out |= {c for c in line.split("\t") if CELL_RX.fullmatch(c)}
    return out


def parse_drop(text, npcs):
    """[(key, text, key names)] of drop_tables.tsv (NpcDropTables.load), the head before the first table."""
    rows, head, cur = [], [], None
    seen_ids, refs, shared_lines = set(), [], {}
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        parts = [p.strip() for p in line.split("\t")]
        kind = parts[0]
        if kind in ("table", "shared"):
            if len(parts) < 2 or not parts[1]:
                raise Bad(raw)
            if kind == "table":
                names = ids_to_names(parts[1], npcs)
                for i in parts[1].split(","):
                    if i in seen_ids:
                        raise Bad(f"npc {i} in two tables")
                    seen_ids.add(i)
                cur = [f"table {parts[1]}", [line], names, [raw]]
            else:
                cur = [f"shared {parts[1]}", [line], set(), [raw]]
                shared_lines.setdefault(parts[1], 0)
            rows.append(cur)
            continue
        if kind == "rolls":
            ints(parts[1], least=1)  # 0: the main table never rolls
        elif kind == "always":
            if len(parts) < 5:
                raise Bad(raw)
            ints(*parts[1:4])
        elif kind in ("main", "tertiary"):
            if len(parts) < 7:
                raise Bad(raw)
            ints(*parts[1:4])
            ints(parts[5], least=0)
            ints(parts[6], least=1)  # the denominator: 0 throws at load
            if len(parts) > 7 and parts[7]:
                ints(parts[7], least=1)  # lineRolls: require(it >= 1)
        elif kind == "alwaysref":  # require(npcs != null); after the file, a known non-empty shared table
            if len(parts) < 2 or not parts[1] or not cur or not cur[0].startswith("table "):
                raise Bad(raw)
            refs.append(parts[1])
        elif kind == "sharedref":
            if len(parts) < 4:
                raise Bad(raw)
            ints(parts[2], least=0)
            ints(parts[3], least=1)
            if len(parts) > 4 and parts[4]:
                ints(parts[4], least=1)
            refs.append(parts[1])  # an unknown one rolls nothing, silently: not harmless either
        else:
            raise Bad(f"unknown drop table line: {raw}")
        (cur[1] if cur else head).append(line)
        if cur:
            cur[3].append(raw)
            if cur[0].startswith("shared ") and kind in ("main", "sharedref"):
                shared_lines[cur[0][7:]] += 1
    for ref in refs:
        if not shared_lines.get(ref):
            raise Bad(f"a reference to an unknown or empty shared table: {ref}")
    # A changed table's names: its comments' too (the "names" rule found the objs there).
    return [(k, "\n".join(t), n, n | names_in("\n".join(r))) for k, t, n, r in rows], "\n".join(head)


def parse_clue(text, npcs):
    """[(key, text, key names)] of clue_drops.tsv (ClueDrops.load): one per tier and npc."""
    rows, head = [], []
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        parts = [p.strip() for p in line.split("\t")]
        if parts[0] != "clue":
            head.append(line)  # the loader skips it; a change to it falls back
            continue
        if len(parts) < 5 or not parts[1]:
            raise Bad(raw)
        ints(parts[3], least=0)
        ints(parts[4], least=1)  # random.of(0) throws at the kill
        names = ids_to_names(parts[2], npcs)
        rows.append((f"clue {parts[1]} {parts[2]}", line, names, names | names_in(raw)))
    seen = set()
    for key, *_rest in rows:  # one tier and npc in two rows: the loader adds both, so one row's key isn't its own
        for i in key.split(" ", 2)[2].split(","):
            if (key.split(" ")[1], i) in seen:
                raise Bad(f"npc {i} twice in tier {key.split(' ')[1]}")
            seen.add((key.split(" ")[1], i))
    return rows, "\n".join(head)


TOML_KV_RX = re.compile(r"""(\w+)\s*=\s*(.*)""")


def parse_npcs(text, _npcs):
    """[(key, text, key names)] of the cache enricher's npcs.toml: `[[config]]` blocks, one `npc = '<name>'` each.
    A block's names are its npc and the names in its values (not its keys: `attack_anim` is a field, not a game name)."""
    rows, head, cur = [], [], None
    for raw in text.splitlines():
        t = raw.strip()
        if not t or t.startswith("#"):
            continue
        if "'''" in t or '"""' in t:
            raise Bad("a multi-line string")
        if t.startswith("["):
            if t != "[[config]]":
                raise Bad(f"another table: {t}")
            cur = [None, [], set()]
            rows.append(cur)
            continue
        m = TOML_KV_RX.fullmatch(t)
        if cur is None or not m:
            if cur is None:
                head.append(t)
                continue
            raise Bad(raw)
        key, value = m.groups()
        if key == "npc":
            v = re.fullmatch(r"""(['"])([^'"]+)\1\s*(#.*)?""", value)
            if v is None or cur[0] is not None:
                raise Bad(raw)
            cur[0] = v.group(2)
        cur[1].append(t)
        cur[2] |= set(NAME_RX.findall(value.split("#", 1)[0] if value[:1] not in "'\"" else value))
    out = []
    for npc, lines, names in rows:
        if npc is None:
            raise Bad("a block without npc")
        out.append((f"npc {npc}", "\n".join(lines), {npc}, names | {npc}))
    return out, "\n".join(head)


def parse_sym(text, _npcs):
    """[(key, text, key names)] of a .sym file: `<id>\\t<name>`."""
    rows, ids = [], set()
    for raw in text.splitlines():
        if not raw.strip():
            continue
        p = raw.split("\t")
        if len(p) != 2 or not p[0] or not p[1]:
            raise Bad(raw)
        # An id is a plain number, or `<name>:<number>` (component.sym, dbcol.sym): `010` and `10` are one id.
        num = p[0].rsplit(":", 1)[-1] if ":" in p[0] else p[0]
        if ":" in p[0] and not p[0].split(":", 1)[0]:
            raise Bad(raw)
        ints(num)
        if p[0] in ids:
            raise Bad(f"id {p[0]} twice")
        ids.add(p[0])
        rows.append((p[1], raw, {p[1]}))
    return rows, ""


# The line kinds parse_drop knows (table_rows_test.py checks them against the loader's `when`).
DROP_KINDS = ("table", "shared", "rolls", "always", "alwaysref", "main", "tertiary", "sharedref")
PARSERS = {"drop": parse_drop, "clue": parse_clue, "npcs": parse_npcs, "sym": parse_sym}


def diff(kind, old_text, new_text, npcs=None):
    """Rows for the change, or None (fall back: see the module doc)."""
    npcs = npc_names() if npcs is None else npcs
    try:
        old, old_head = PARSERS[kind](old_text, npcs)
        new, new_head = PARSERS[kind](new_text, npcs)
    except (Bad, IndexError, ValueError):
        return None
    if old_head != new_head:
        return None
    o, n = {}, {}
    for rows, into in ((old, o), (new, n)):
        for row in rows:
            key, text, names = row[:3]
            if key in into:
                return None  # a duplicate key: a new row under an old key
            into[key] = (text, names, row[3] if len(row) > 3 else names | names_in(text))
    common_old = [r[0] for r in old if r[0] in n]
    common_new = [r[0] for r in new if r[0] in o]
    if common_old != common_new:
        return None  # rows moved
    if kind == "sym":
        old_ids = {v[0].split("\t")[0]: k for k, v in o.items()}
        for k, (t, _n, _a) in n.items():
            i = t.split("\t")[0]
            if i in old_ids and old_ids[i] != k:
                return None  # an id used again under another name
    added = {k: n[k][1] for k in n if k not in o}
    changed = [k for k in n if k in o and n[k][0] != o[k][0]]
    removed = [k for k in o if k not in n]
    if any(k.startswith("shared ") for k in changed + removed):
        return None  # every table with its sharedref changes too
    names = set()
    for k in changed:
        names |= o[k][2] | n[k][2]
    for k in removed:
        names |= o[k][2]
    return Rows(added, changed, removed, names)
