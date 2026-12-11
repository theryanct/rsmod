#!/usr/bin/env python3
"""Runtime NOOP gate (trust pyramid #4, 2026-12-10; the Fisher King class).

The strict runner (strict-quests.yml: real scripts, real map, no injected shortcuts) writes one row per
quest playthrough (strict-quest-report-shard*.tsv: quest, test, result, first_failing_step, class,
reason, ...). A click that does nothing (NOOP), a target that isn't there (NOTHING), an op no script
handles (UNHANDLED) or a reach the engine refuses (REACH_REFUSED) is what a player meets as "the
click did nothing". This fails on any such (quest, class, step) row not in strict_gate_baseline.tsv
(only shrinks). Other classes (OPTIONS, NO_ROUTE, CRASH) are reported, not gated.

Usage: strict_gate.py <dir with strict-quest-report-shard*.tsv> [--write-baseline]
Prints STRICT-GATE rows=N gated=G baseline=B new=K.
"""
import glob
import os
import re
import sys

GATED = {"NOOP", "NOTHING", "UNHANDLED", "REACH_REFUSED"}
BASELINE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "strict_gate_baseline.tsv")


def key(row):
    # "step 12 Talk-to fisher_king" -> "Talk-to fisher_king" (step numbers move when a spec grows)
    return (row["quest"], row["class"], re.sub(r"^step \d+\s*", "", row["first_failing_step"]).strip())


def main(argv):
    root = next((a for a in argv if not a.startswith("--")), ".")
    rows = []
    for p in glob.glob(os.path.join(root, "**", "strict-quest-report*.tsv"), recursive=True):
        lines = open(p, encoding="utf-8", errors="replace").read().splitlines()
        if not lines:
            continue
        head = lines[0].split("\t")
        for l in lines[1:]:
            v = l.split("\t")
            if len(v) >= len(head) - 1 and v[0] != "quest":
                rows.append(dict(zip(head, v)))
    if not rows:
        print("::error::strict_gate: no strict report rows (the strict run produced nothing)")
        return 1
    gated = sorted({key(r) for r in rows if r.get("result") == "FAIL" and r.get("class") in GATED})
    if "--write-baseline" in argv:
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as f:
            f.write("# quest\tclass\tstep (strict runner click-did-nothing rows; only shrinks; tools/ci/strict_gate.py)\n")
            for k in gated:
                f.write("\t".join(k) + "\n")
        print(f"strict_gate: wrote {len(gated)} baseline rows")
        return 0
    base = set()
    if os.path.exists(BASELINE):
        base = {tuple(l.rstrip("\n").split("\t")[:3]) for l in open(BASELINE, encoding="utf-8") if l.strip() and not l.startswith("#")}
    new = [k for k in gated if k not in base]
    passed = sum(1 for r in rows if r.get("result") == "PASS")
    print(f"STRICT-GATE rows={len(rows)} pass={passed} gated={len(gated)} baseline={len(base)} new={len(new)}")
    for q, c, s in new:
        print(f"::error::strict_gate: {q}: {c} at '{s}' (a player's click does nothing there)")
    for k in sorted(base - set(gated)):
        print(f"  baseline row not seen (fixed? remove it): {chr(9).join(k)}")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
