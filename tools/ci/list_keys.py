#!/usr/bin/env python3
"""Which boss or quest an exception row is for (Ryan 2026-12-23: a reviewer names each row he approves).

Pure functions: no git, files or clock. tools/ci/short_release.py and tools/ci/rail_rows.py (ratchet-guard) both
read rows with them, so the SHIP and the release rule name a row the same way: its list and its key.

KEYED holds the lists whose rows name their boss or quest. For each: the column of the key, the columns that must be
exact (no wildcard, not empty: a row may not reach further than the one npc, quest value or tile it is about), and what
the key is:
  npc        an npc's internal name (a boss spec's [npc] main, variants or spawns_as)
  quest      a quest's name as declared (`name = "<quest>"` in its Kotlin, or in its spec)
  quest_dir  the quest's package under content/quests/src/main/kotlin/org/rsmod/content/quests/
A list that is not here has no key: short_release then runs the release run, and ratchet-guard names its rows by the
first column.
"""
import re

KEYED = {
    "tools/quest-check/npc_anim_skeletons_allow.tsv": (0, (0, 1), "npc"),
    "tools/quest-check/stage_invisible_baseline.tsv": (0, (0, 1, 2), "quest"),
    "tools/quest-check/step_invisible_baseline.tsv": (0, (0, 1, 2), "quest"),
    "tools/quest-check/qh_semantic_allow.tsv": (0, (0, 1, 2), "quest_dir"),
}
KINDS = {"npc": "npc of a boss spec", "quest": "quest", "quest_dir": "quest package"}
WILD = re.compile(r"[*?\[\]]")


def is_row(line):
    """A data row: not blank, not a comment."""
    return bool(line.strip()) and not line.lstrip().startswith("#")


def row_key(path, row):
    """The key a reviewer names this row by: the KEYED column, else the first one. '' when there is none."""
    col = KEYED[path][0] if path in KEYED else 0
    cells = row.split("\t")
    return cells[col].strip() if len(cells) > col else ""


def row_problem(path, row):
    """None when the row names exactly one thing in its exact columns, else why not (a KEYED list only)."""
    if path not in KEYED:
        return f"{path}: not a list whose rows name their boss or quest"
    _, exact, _ = KEYED[path]
    cells = row.split("\t")
    for c in exact:
        cell = cells[c].strip() if len(cells) > c else ""
        if not cell:
            return f"{path}: row {row[:60]!r} has no column {c + 1}"
        if WILD.search(cell):
            return f"{path}: {cell!r} is a wildcard: the row reaches further than one {KINDS[KEYED[path][2]]}"
    return None


def added_rows(diff):
    """{path: [rows]} that `git diff -U0 --no-renames` adds: each + line, a changed row too (it is a new row).
    Comments and blank lines are left out; they change no gate."""
    out, path = {}, None
    for line in diff.split("\n"):
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("+") and path and is_row(line[1:]):
            out.setdefault(path, []).append(line[1:].rstrip("\r"))
    return out


def named(lines, prefix, path, key, least=10):
    """Does one of these lines name the row: `<prefix> <path>: <key>: <why of at least [least] characters>`?"""
    head = f"{prefix} {path}: {key}: "
    return any(x.strip().startswith(head) and len(x.strip()[len(head):].strip()) >= least for x in lines)
