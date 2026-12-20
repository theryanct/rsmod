#!/usr/bin/env python3
"""Full-runner check (2026-11-30, false green: a quest's "playthrough pass" only meant SOME test
passed). A quest is FULL when one test class's QH-TRACE output holds an unbroken chain of state
changes that starts at 0 (unstarted) and reaches the quest's QuestDef `complete` value: each line's
`before` equals the previous line's `after` (repeated values allowed).

Writes .data/integ/full-runner.tsv (quest dir, name, from0, reaches_complete, complete, full) and
prints FULL-RUNNER full=<n>/<m>. RATCHET: every quest dir not listed in full_runner_gaps_baseline.txt
must be full (exit 1 otherwise); a listed quest that is now full is reported so the list shrinks.

Usage: python3 -I tools/ci/full_runner.py [--trace ci-xml] [--out .data/integ/full-runner.tsv] [--only dir,dir]
--only: a run of picked tests judges just these quests; the others are written as not-run.
"""
import argparse
import html
import importlib.util
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
BASELINE = os.path.join(HERE, "full_runner_gaps_baseline.txt")
# quest dir<TAB>reason: may START its chain with a traced ForceState 0>N (an unbuildable prereq, e.g.
# Biohazard needs Plague City's elenaquest). Any other ForceState breaks the chain.
FORCE_ALLOW = os.path.join(HERE, "full_runner_forcestate_allow.tsv")

_spec = importlib.util.spec_from_file_location("qh_semantic", os.path.join(ROOT, "tools", "quest-check", "qh_semantic.py"))
qh = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(qh)


def traces_by_file(trace_dir):
    """{xml file: [(quest name, before, after), ...]} in output order."""
    out = {}
    for root, _, files in os.walk(trace_dir):
        for fn in sorted(files):
            if not (fn.startswith("TEST-") and fn.endswith(".xml")):
                continue
            path = os.path.join(root, fn)
            rows = []
            with open(path, encoding="utf-8", errors="replace") as fh:
                for raw in fh:
                    if "QH-TRACE" not in raw:
                        continue
                    for seg in html.unescape(raw).split("\n"):
                        i = seg.find("QH-TRACE\t")
                        if i < 0:
                            continue
                        f = seg[i:].rstrip("\r").split("\t")
                        if len(f) >= 4 and f[2].strip().isdigit() and f[3].strip().isdigit():
                            kind = f[4].strip() if len(f) > 4 else ""
                            rows.append((qh.norm(f[1]), int(f[2]), int(f[3]), kind))
            if rows:
                out[path] = rows
    return out


def chains(rows, name, force_ok=False):
    """(from0 seen, max value reached by an unbroken chain from 0) for one quest in one file.
    A ForceState line starts a chain only at before=0 and only when force_ok; otherwise it breaks it."""
    from0, best, cur = False, -1, None
    for q, b, a, kind in rows:
        if q != name:
            continue
        if kind == "ForceState":
            if b == 0 and force_ok:
                from0, cur = True, a
                best = max(best, a)
            else:
                cur = None
            continue
        if b == 0:
            from0, cur = True, 0
        if cur is not None and b == cur:
            cur = a
            best = max(best, a)
        elif cur is not None and b != cur:
            cur = None  # chain broken (a jump, or another test's lines)
            if b == 0:
                cur = a
    return from0, best


def quest_table():
    """{normed name: (dir, display name, complete value)}"""
    quests = {}
    for d in sorted(os.listdir(qh.QUESTS)):
        if not os.path.isdir(os.path.join(qh.QUESTS, d)):
            continue
        for name, _var, comp, _row in qh.quest_defs(os.path.join(qh.QUESTS, d)):
            if isinstance(comp, int):
                quests.setdefault(qh.norm(name), (d, name, comp))
    return quests


def force_allowed():
    if not os.path.exists(FORCE_ALLOW):
        return set()
    with open(FORCE_ALLOW, encoding="utf-8") as f:
        return {l.split("\t")[0].strip() for l in f if l.strip() and not l.startswith("#")}


def plays(rows, name, complete, force_ok=False):
    """Does one file's trace hold the quest from 0 to complete?"""
    from0, best = chains(rows, name, force_ok)
    return from0 and best >= complete


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--trace", default="ci-xml")
    ap.add_argument("--out", default=os.path.join(".data", "integ", "full-runner.tsv"))
    ap.add_argument("--only")
    a = ap.parse_args()
    only = None if a.only is None else {x for x in a.only.split(",") if x}

    quests, force_ok = quest_table(), force_allowed()
    files = traces_by_file(a.trace)
    if not files and only != set():
        print("FULL-RUNNER: no QH-TRACE lines found (did the playthroughs run?)")
        return 1
    rows = []
    # Parts of a quest of several parts (Recipe for Disaster) that a test really played: a step that isn't ForceState.
    played = {r[0] for frows in files.values() for r in frows if r[3] != "ForceState"}
    parts = {}
    for key, (d, _name, _comp) in quests.items():
        parts.setdefault(d, set()).add(key)
    for key, (d, name, comp) in sorted(quests.items(), key=lambda kv: kv[1][0]):
        from0 = False
        reach = -1
        for frows in files.values():
            f0, best = chains(frows, key, d in force_ok)
            from0 |= f0
            if f0:
                reach = max(reach, best)
        # A quest of several parts (Recipe for Disaster): in a run of picked tests, a part no test played wasn't run when
        # another part of the same quest was (#357's release run 50676418946 played only Awowogei's). A ForceState line alone
        # (a boss test setting the quest up) plays nothing. A quest of one part, or one of which no part was played, is judged
        # as before, and so is every part in the full run.
        others = parts[d] - {key}
        ran = only is None or key in played or not others or not (others & played)
        full = "yes" if from0 and reach >= comp else "no" if (only is None or d in only) and ran else "not-run"
        rows.append((d, name, "yes" if from0 else "NO", "yes" if reach >= comp else "NO", str(comp), full))

    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True)
    with open(a.out, "w", encoding="utf-8") as f:
        f.write("quest\tname\tfrom0\treaches_complete\tcomplete\tfull\n")
        for r in rows:
            f.write("\t".join(r) + "\n")

    baseline = set()
    if os.path.exists(BASELINE):
        baseline = {l.split("#")[0].strip() for l in open(BASELINE, encoding="utf-8")} - {""}
    gaps = {r[0] for r in rows if r[5] == "no"}
    new = sorted(gaps - baseline)
    fixed = sorted(baseline - gaps)
    if only is not None:
        fixed = sorted(d for d in fixed if any(r[0] == d and r[5] == "yes" for r in rows))
        print(f"FULL-RUNNER picked tests only: judged {len(only)} quest(s), not run {sum(r[5] == 'not-run' for r in rows)}")
    print(f"FULL-RUNNER full={sum(r[5] == 'yes' for r in rows)}/{len(rows)} gaps={len(gaps)} baselined={len(gaps & baseline)} "
          f"new={len(new)} fixed={len(fixed)}")
    for d in new:
        r = next(x for x in rows if x[0] == d)
        print(f"  NEW GAP {d}: from0={r[2]} reaches_complete={r[3]} (complete {r[4]})")
    if fixed:
        print("  now full (remove from tools/ci/full_runner_gaps_baseline.txt): " + ", ".join(fixed))
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main())
