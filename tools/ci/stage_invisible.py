#!/usr/bin/env python3
"""Stage-visibility gate (trust pyramid #1, 2026-12-10). PlaythroughRunner.stageVisibility logs
`STAGE-INVISIBLE <quest> <value> <x,z,level> nearest=<npc>(<id>)@x,z,l d=N <QH text>` when the
player left a quest value whose Quest Helper NpcStep had no npc a client shows (resolved form, models
+ an op) within 8 tiles of its point: not a live npc, not an unstaged world spawn (STAGE-SPAWN
evidence), not an npc the step itself spawned. This collects those lines from the merged JUnit XML
and fails on any (quest, value, tile) not in tools/quest-check/stage_invisible_baseline.tsv.

Baseline columns: quest, value, x,z,level, nearest=... (WRITTEN BY THIS GATE, never by hand: a
hand-typed distance was wrong 12-10), then an optional note. A note starting QH-MISMATCH or
TRIGGER-SPAWN must cite `path:line` of a file in the repo (the Quest Helper / trigger source it
rests on); the gate fails when the cited file or line doesn't exist.

Baseline rows that no longer occur are listed (not a failure: a test that did not run would
otherwise fail the gate; integ_evidence covers that).
Usage: python3 -I tools/ci/stage_invisible.py [results root, default .] [--write-baseline]
  --write-baseline  rewrite the baseline from this run: seen rows only (cleared rows pruned), the
                    gate's nearest= column, existing notes kept.
"""
import html
import os
import re
import sys

BASELINE = os.path.join("tools", "quest-check", "stage_invisible_baseline.tsv")
RX = re.compile(r"STAGE-INVISIBLE\t([^\t\n<]*)\t([^\t\n<]*)\t([^\t\n<]*)(?:\t(nearest=[^\t\n<]*))?")
NOTE_KINDS = ("QH-MISMATCH", "TRIGGER-SPAWN")
CITE = re.compile(r"([\w./-]+\.\w+):(\d+)")
HEADER = ("# quest\tvalue\tx,z,level\tnearest world spawn (written by tools/ci/stage_invisible.py --write-baseline)"
          "\tnote (QH-MISMATCH / TRIGGER-SPAWN must cite path:line)\n")


def load_baseline():
    rows = {}
    if os.path.exists(BASELINE):
        for line in open(BASELINE, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            if len(p) >= 3 and not line.startswith("#"):
                note = next((c for c in p[3:] if c and not c.startswith("nearest=")), "")
                rows[tuple(p[:3])] = note
    return rows


def bad_citation(note):
    """Why a QH-MISMATCH / TRIGGER-SPAWN note's file:line citation fails, or None."""
    if not note.startswith(NOTE_KINDS):
        return None
    cites = CITE.findall(note)
    if not cites:
        return "cites no path:line"
    for path, line in cites:
        if not os.path.isfile(path):
            return f"cites {path}, which doesn't exist"
        n = sum(1 for _ in open(path, encoding="utf-8", errors="replace"))
        if int(line) < 1 or int(line) > n:
            return f"cites {path}:{line}, but the file has {n} lines"
    return None


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    root = args[0] if args else "."
    seen, nearest, judged, spawned = set(), {}, {}, 0
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                text = html.unescape(open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read())
                for q, v, t, near in RX.findall(text):
                    seen.add((q, v, t))
                    if near:
                        nearest[(q, v, t)] = near
                spawned += text.count("STAGE-SPAWN\t")
                for q, n in re.findall(r"STAGE-JUDGED\t([^\t\n<]*)\t(\d+)", text):
                    judged[q] = max(judged.get(q, 0), int(n))
    base = load_baseline()
    if "--write-baseline" in argv:
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as f:
            f.write(HEADER)
            for k in sorted(seen):
                f.write("\t".join(list(k) + [nearest.get(k, "nearest=?")] + ([base[k]] if base.get(k) else [])) + "\n")
        print(f"stage_invisible: wrote {len(seen)} rows ({len(set(base) - seen)} pruned, {len(seen - set(base))} added)")
        return 0
    new = sorted(seen - set(base))
    gone = sorted(set(base) - seen)
    cite_bad = [(k, why) for k, note in sorted(base.items()) if (why := bad_citation(note))]
    print(f"STAGE-INVISIBLE seen={len(seen)} baseline={len(base)} new={len(new)} not_seen={len(gone)} "
          f"via_world_spawn={spawned} quests_with_qh={len(judged)} quests_judged={sum(1 for n in judged.values() if n)} "
          f"points_judged={sum(judged.values())} bad_citations={len(cite_bad)}")
    for k in new:
        q, n, o = k
        print(f"::error::STAGE-INVISIBLE new: {q} at value {n}: nothing a player can see or click near {o} "
              f"(Quest Helper's npc step; {nearest.get(k, 'nearest=?')})")
    for (q, n, o), why in cite_bad:
        print(f"::error::stage_invisible baseline: {q}\t{n}\t{o}: the note {why}")
    for q, n, o in gone:
        print(f"  baseline row not seen (fixed? remove it): {q}\t{n}\t{o}")
    return 1 if new or cite_bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
