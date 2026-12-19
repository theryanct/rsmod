#!/usr/bin/env python3
"""Places where a strict playthrough puts the player without walking there (called by strict_gate.py).

Strict used to trust `standAt(..., teleport = true)`: Freeing King Awowogei passed past a gate no player
could get through (rsmod-backlog#1328). Strict now tries to walk to every such place. Where it finds no
way it still goes on, and reports the place in the report's jump_places column.

strict_jumps.tsv lists those places, one per row: quest, place, proof.
  place  as the report writes it: "x,z,level", or "area x0..x1,z0..z1" for a declared strictTeleports area
  proof  "-"                open: nobody has shown that a player can get there. The quest can't PASS.
         "<Test>: <text>"   another test takes that way on the real map. Its class must exist, be
                              enabled, hold <text> and name the place's tile (for an area: a tile in it).

The rules on every strict run: a reported place must be on the list, a quest with an open one may not PASS,
and every named proof must exist (a renamed or emptied test proves nothing).
A listed place is not tried again (a broken-off attempt can change the quest): the test places the player
there as before. To see whether strict can walk it by now, take its row out and run the quest.
--check-diff [base-ref] (baseline_ratchet.py runs it when the list changes): an open row may not be added,
a proof may not be taken back, every named proof must exist, and strict_gate_baseline.tsv may not say PASS
for a quest with an open row. The list's first commit is its starting point, not growth.

What it can't see: a move inside a test's `server("...")` block counts only when the block itself moves the
player, not when a script does so in the ticks after it, and whether a proof really covers the way is for
the review to judge.
"""
import glob
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REL = "tools/ci/strict_jumps.tsv"
BASELINE_REL = "tools/ci/strict_gate_baseline.tsv"
OPEN = "-"


def parse(text):
    """{(quest, place): proof}, and the lines that aren't quest, place, proof."""
    listed, bad = {}, []
    for line in text.splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        v = [c.strip() for c in line.split("\t")]
        if len(v) != 3 or not all(v) or (v[0], v[1]) in listed:
            bad.append(line)
        else:
            listed[(v[0], v[1])] = v[2]
    return listed, bad


def read(path):
    return parse(open(path, encoding="utf-8").read()) if os.path.exists(path) else ({}, [])


def places(cell):
    return [] if cell in (None, "", "-") else cell.split("|")


def judge(rows, listed, problems=()):
    """(errors, notes, summary line) for a strict report's rows by quest."""
    errors, notes = list(problems), []
    n_open = n_proven = part = 0
    for quest, row in sorted(rows.items()):
        if "jump_places" not in row:
            if any(q == quest for q, _ in listed):
                errors.append(f"{quest}: the report has no jump_places column, so its listed places can't be judged")
            continue
        seen = places(row["jump_places"])
        opened = [p for p in seen if listed.get((quest, p), OPEN) == OPEN]
        n_open += len(opened)
        n_proven += len(seen) - len(opened)
        part += row.get("coverage", "").startswith("part")
        for p in seen:
            if (quest, p) not in listed:
                errors.append(f"{quest}: the test puts the player on {p} and strict finds no way there; not in {REL}")
        if row.get("result") == "PASS" and opened:
            errors.append(f"{quest}: PASS with {len(opened)} unproven place(s): {', '.join(opened)}")
        waiting = places(row.get("jump_places_unseen"))
        for q, p in sorted(listed):
            if q == quest and p not in seen and p not in waiting and row.get("result") not in ("ERROR", "SKIP"):
                notes.append(f"{quest}: {p} wasn't used in this run (gone from the test, or the run stopped before it)")
        if seen or row.get("coverage", "").startswith("part"):
            notes.append(f"{quest}: {row.get('result')} {row.get('steps_done')}/{row.get('steps_total')} steps, "
                         f"{len(opened)} open and {len(seen) - len(opened)} proven place(s), covers {row.get('coverage')}")
    return errors, notes, f"STRICT-JUMPS quests={len(rows)} open={n_open} proven={n_proven} part={part} errors={len(errors)}"


def tiles(code):
    """The (x, z) tiles a test names: "3078, 9890" as in at(...) and CoordGrid(...), or "0_48_154_6_34"."""
    found = {(int(x), int(z)) for x, z in re.findall(r"(?<![\d_])(\d{4}), ?(\d{4,5})(?![\d_])", code)}
    for mx, mz, x, z in re.findall(r"(?<![\d_])\d_(\d+)_(\d+)_(\d+)_(\d+)(?![\d_])", code):
        found.add((int(mx) * 64 + int(x), int(mz) * 64 + int(z)))
    return found


def proof_problem(root, place, proof):
    """Why [proof] doesn't hold for [place], or None."""
    m = re.match(r"^(\w+): (.+)$", proof)
    if not m:
        return f"proof '{proof}' isn't '<Test>: <text>'"
    test = m.group(1)
    files = glob.glob(os.path.join(root, "content", "**", "src", "integration", "**", test + ".kt"), recursive=True)
    if len(files) != 1:
        return f"{len(files)} test files named {test}.kt"
    # Comments prove nothing: without them an emptied test has no tiles left.
    code = re.sub(r"/\*.*?\*/|(?<!:)//[^\n]*", "", open(files[0], encoding="utf-8").read(), flags=re.S)
    if not re.search(r"\bclass " + test + r"\b", code) or "@Test" not in code:
        return f"{test}.kt has no test class {test}"
    if "@Disabled" in code:
        return f"{test}.kt has a disabled test"
    if m.group(2) not in code:
        return f"{test}.kt doesn't hold '{m.group(2)}'"
    n = [int(v) for v in re.findall(r"\d+", place)]
    if place.startswith("area "):
        named = any(n[0] <= x <= n[1] and n[2] <= z <= n[3] for x, z in tiles(code))
    else:
        named = (n[0], n[1]) in tiles(code)
    return None if named else f"{test}.kt doesn't name {place}"


def proof_errors(root, listed):
    """Every strict run checks all proofs: a renamed or emptied test must not leave a row looking proven."""
    checked = [(q, p, proof_problem(root, p, proof)) for (q, p), proof in sorted(listed.items()) if proof != OPEN]
    return [f"{q}: {p}: {why}" for q, p, why in checked if why]


def compare(old, new, passing):
    """Errors in the list itself against its earlier version ([old] None: the list is new)."""
    errors = []
    for (quest, place), proof in sorted(new.items()):
        if proof != OPEN:
            continue
        if old is not None and (quest, place) not in old:
            errors.append(f"{quest}: new open row {place}; the list only shrinks")
        elif old is not None and old[(quest, place)] != OPEN:
            errors.append(f"{quest}: {place} loses its proof")
        if quest in passing:
            errors.append(f"{quest}: PASS in {BASELINE_REL} with the open row {place}")
    return errors


def check_diff(base_ref):
    def git(*args):
        return subprocess.run(("git",) + args, capture_output=True, text=True)

    root = git("rev-parse", "--show-toplevel").stdout.strip()
    base = git("merge-base", base_ref, "HEAD").stdout.strip()
    if not root or not base:
        print(f"::error::strict_jumps --check-diff: no merge base with {base_ref}")
        return 1
    shown = git("show", f"{base}:{REL}")
    old = parse(shown.stdout)[0] if shown.returncode == 0 else None
    new, bad = read(os.path.join(root, REL))
    passing = set()
    baseline = os.path.join(root, BASELINE_REL)
    if os.path.exists(baseline):
        for line in open(baseline, encoding="utf-8"):
            v = line.rstrip("\n").split("\t")
            if len(v) > 2 and not line.startswith("#") and v[2] == "PASS":
                passing.add(v[0])
    errors = [f"not '<quest> <place> <proof>' with tabs, or twice: {b[:120]}" for b in bad] + compare(old, new, passing)
    errors += proof_errors(root, new)
    print(f"STRICT-JUMPS-DIFF base={base[:9]} old={'new list' if old is None else len(old)} new={len(new)} "
          f"open={sum(1 for p in new.values() if p == OPEN)} errors={len(errors)}")
    for e in errors:
        print(f"::error::strict_jumps --check-diff: {e}")
    return 1 if errors else 0


if __name__ == "__main__":
    if "--check-diff" not in sys.argv:
        sys.exit("usage: strict_jumps.py --check-diff [base-ref]; strict_gate.py judges a report")
    refs = [a for a in sys.argv[1:] if not a.startswith("--")]
    sys.exit(check_diff(refs[0] if refs else "origin/main"))
