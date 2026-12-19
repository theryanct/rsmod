#!/usr/bin/env python3
"""Strict playthrough gate: a per-quest progress ratchet (trust pyramid V2, 2026-12-11).

The strict runner (strict-quests.yml: real walking, real scripts, world spawns, no injected
shortcuts) writes one row per quest (strict-quest-report-shard*.tsv: quest, test, result,
first_failing_step, class, reason, ..., steps_done, steps_total). steps_done counts the steps the
main test got through over ALL its playthroughs (a runner's "step N" restarts per playthrough, so
it is not used as progress).

strict_gate_baseline.tsv holds one row per quest: test, result, floor (steps_done), total, and the
class + step seen when the row was last raised (information only). The rules:

  * a quest that PASSes in the baseline must PASS (no regression of a walking quest);
  * a failing quest may not get less far: steps_done >= floor, or, when its playthrough changed
    length, steps left (total - done) may not grow;
  * a baselined quest missing from the report, or reported ERROR / SKIP, fails (a crashed shard,
    a renamed class or a lost artifact is not a pass);
  * the walked test must be the one the row names. The report walks a quest's longest complete test,
    so a new, longer test can take the main walk's place and leave the rest unwalked while the steps
    look better (The Hand in the Sand, run 50482631145). A row's test changes only by hand, with a
    'Strict-Test-Change: <Quest>: <why>' trailer in the same change; --raise keeps such a row;
  * a quest not in the baseline that FAILs fails (add its row; check-diff wants a trailer);
    a new PASS is reported for --raise;
  * every failure class is recorded (OPTIONS, NO_ROUTE, RELOG_LOSS, CRASH, ...); none is exempt.
    The ~100 quests failing on 12-11 block nothing: their rows are the baseline and only improve.

Modes:
  strict_gate.py <report dir>                gate a strict run against the baseline
  strict_gate.py <report dir> --raise        rewrite the baseline taking the better of old / new
                                             per quest (never lowers a floor, never drops a row)
  strict_gate.py --check-diff [base-ref]     the baseline file itself vs its merge-base copy
                                             (default origin/main). A PASS row turned non-PASS
                                             or removed fails unless a Strict-Pass-Drop trailer
                                             names that quest with reason false-pass or runner-fix
                                             (and the row's dropped column says the same); each
                                             use prints one line and counts in pass_excused=. A
                                             fallen floor, a vanished non-PASS row or a new
                                             non-PASS row fails unless a commit in the range carries
                                               Baseline-Grow: tools/ci/strict_gate_baseline.tsv: <why>
                                             baseline_ratchet.py (Batch boot, BASELINE-RATCHET
                                             signal) runs this mode whenever the file changes: a
                                             risen floor rewrites its line, which its own row rule
                                             would read as growth. A risen floor never needs the
                                             trailer; a fallen floor, a vanished row (a spec or a
                                             quest renamed) or a new non-PASS row does.
  --baseline PATH  use another baseline file (fixtures)
  --drop Q=REASON  with --raise: let quest Q's PASS row become FAIL (REASON: false-pass or
                   runner-fix); the commit needs the matching Strict-Pass-Drop trailer
  --shards N       the run had N shards: a shard with no report is one failure, not N missing quests
  --filter A,B     the run had STRICT_FILTER=A,B: only baseline quests whose name contains one of
                   them (case ignored) are expected in the report

Prints STRICT-GATE rows=N pass=P baseline=B regressed=R missing=M new_fail=F raised=U held=H filter=F.
Report-only lines: a floor held by steps left (::warning::), a class swap at the same or a later
step, a new passing quest, a quest better than its row (run --raise).
"""
import glob
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
BASELINE = os.path.join(HERE, "strict_gate_baseline.tsv")
REL = "tools/ci/strict_gate_baseline.tsv"
HEADER = ("# quest\ttest\tresult\tfloor\ttotal\tclass\tstep\tdropped  (strict progress ratchet; tools/ci/strict_gate.py;"
          " floor = steps_done, '-' = not measured yet; only rises; dropped = why a PASS became FAIL)\n")
TRAILER = re.compile(r"^Baseline-Grow:\s*(\S+?):\s*(.{10,})$", re.M)
# Ryan 12-11: a strict PASS may leave the baseline (turn FAIL, or its row removed) only with one of
# these per quest, one quest per line, and every use is counted:
#   Strict-Pass-Drop: <Quest>: false-pass   (the old pass was hollow)
#   Strict-Pass-Drop: <Quest>: runner-fix   (a runner change exposed it)
# optionally followed by ": <note>".
DROP_LINE = re.compile(r"^Strict-Pass-Drop:(.*)$", re.M)
DROP_BODY = re.compile(r"^\s*([A-Za-z0-9_]+):\s*([a-z-]+)\s*(?::\s*(.*))?$")
DROP_REASONS = ("false-pass", "runner-fix")
# One quest per line: why its row names another test now.
TEST_CHANGE = re.compile(r"^Strict-Test-Change:\s*([A-Za-z0-9_]+):\s*(\S.{9,})$", re.M)


def num(v):
    try:
        return int(v)
    except (TypeError, ValueError):
        return None


def read_report(root):
    """Rows by quest, and the shard numbers whose report file was found."""
    rows, shards = {}, set()
    for p in sorted(glob.glob(os.path.join(root, "**", "strict-quest-report*.tsv"), recursive=True)):
        m = re.search(r"-shard(\d+)\.tsv$", p)
        shards.add(int(m.group(1)) if m else 0)
        lines = open(p, encoding="utf-8", errors="replace").read().splitlines()
        if not lines:
            continue
        head = lines[0].split("\t")
        for l in lines[1:]:
            v = l.split("\t")
            if len(v) >= len(head) - 1 and v[0] != "quest":
                r = dict(zip(head, v))
                rows[r["quest"]] = r
    return rows, shards


def parse_baseline(text):
    base = {}
    for l in text.splitlines():
        if not l.strip() or l.startswith("#"):
            continue
        v = l.split("\t") + [""] * 8
        base[v[0]] = dict(quest=v[0], test=v[1], result=v[2], floor=num(v[3]), total=num(v[4]),
                          cls=v[5], step=v[6], dropped=v[7].strip())
    return base


def write_baseline(path, base):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(HEADER)
        for q in sorted(base):
            b = base[q]
            f.write("\t".join([q, b["test"], b["result"], "-" if b["floor"] is None else str(b["floor"]),
                               "-" if b["total"] is None else str(b["total"]), b["cls"], b["step"],
                               b.get("dropped", "")]).rstrip("\t") + "\n")


def went_back(old, new):
    """True when `new` (done, total) got less far than the `old` floor.

    An unmeasured floor is not judged. Against a measured floor, a row without steps_done, a total
    of 0 or less (the playthrough capture failed) or done above total counts as going back."""
    of, ot = old
    nf, nt = new
    if of is None:
        return False
    if nf is None or nt is None or nt <= 0 or nt < nf:
        return True
    if nf >= of:
        return False
    # The playthrough changed length (a spec grew or shrank): judge by steps left instead.
    if ot is not None and ot != nt:
        return (nt - nf) > (ot - of)
    return True


def held_by_steps_left(old, new):
    """The floor held only because the playthrough's length changed (done fell, steps left did not grow)."""
    return old[0] is not None and new[0] is not None and new[0] < old[0] and not went_back(old, new)


def other_test(b, r):
    """The walked test when it isn't the one the row names (a row that names none isn't judged), else None."""
    walked = r.get("test") or "-"
    if r.get("result") in ("ERROR", "SKIP") or b["test"] in ("", "-") or walked == b["test"]:
        return None
    return walked


def strip_step(s):
    return re.sub(r"^step \d+\s*", "", s or "").strip()


MISSING_SHOWN = 10


def gate(root, path, raise_mode, only=None, shards=None, drops=None):
    rows, seen = read_report(root)
    if not rows:
        print("::error::strict_gate: no strict report rows (the strict run produced nothing)")
        return 1
    full = parse_baseline(open(path, encoding="utf-8").read()) if os.path.exists(path) else {}
    base = {q: b for q, b in full.items() if not only or any(f.lower() in q.lower() for f in only)}
    regressed, missing, new_fail, new_pass, raised, held, swaps = [], [], [], [], [], [], []
    for q, b in sorted(base.items()):
        r = rows.get(q)
        if r is None:
            missing.append(q)
            continue
        res = r.get("result", "")
        done, total = num(r.get("steps_done")), num(r.get("steps_total"))
        where = f"{r.get('class', '-')} at '{strip_step(r.get('first_failing_step'))}'"
        old, new = (b["floor"], b["total"]), (done, total)
        if res in ("ERROR", "SKIP") and b["result"] not in ("ERROR", "SKIP"):
            regressed.append(f"{q}: {res} ({r.get('class', '-')}: {r.get('reason', '')[:160]}); baseline {b['result']}")
        elif other_test(b, r):
            regressed.append(f"{q}: walked another test: '{other_test(b, r)}' ({res} {done}/{total}), its row names "
                             f"'{b['test']}' ({b['result']} {b['floor']}/{b['total']}); make the new test shorter or not "
                             f"complete, or change the row with a 'Strict-Test-Change: {q}: <why>' trailer")
        elif b["result"] == "PASS" and res != "PASS":
            regressed.append(f"{q}: PASS -> {res}, {where} ({done}/{total} steps)")
        elif went_back(old, new):
            regressed.append(f"{q}: got less far: {done}/{total} steps, floor {b['floor']}/{b['total']}; now {where}")
        else:
            if held_by_steps_left(old, new):
                held.append(f"{q}: {done}/{total} steps against floor {b['floor']}/{b['total']}: the playthrough changed "
                            f"length and steps left did not grow; check the spec change did not trim the end")
            elif (res == "PASS" and b["result"] != "PASS") or (done is not None and (b["floor"] is None or done > b["floor"])):
                raised.append(f"{q}: {b['result']} {b['floor']}/{b['total']} -> {res} {done}/{total}")
            if res == "FAIL" and b["result"] == "FAIL" and b["cls"] not in ("", "-") and r.get("class") != b["cls"]:
                swaps.append(f"{q}: {b['cls']} at '{b['step']}' -> {where} ({done}/{total}, floor {b['floor']})")
    for q, r in sorted(rows.items()):
        if q in base:
            continue
        if r.get("result") == "PASS":
            new_pass.append(q)
        else:
            new_fail.append(f"{q}: {r.get('result')} {r.get('class', '-')} at '{strip_step(r.get('first_failing_step'))}' "
                            f"({r.get('steps_done', '?')}/{r.get('steps_total', '?')}): not in the baseline")
    passed = sum(1 for r in rows.values() if r.get("result") == "PASS")

    if raise_mode:
        out = dict(full)
        for q, r in rows.items():
            b = base.get(q)
            done, total = num(r.get("steps_done")), num(r.get("steps_total"))
            res = r.get("result", "")
            fresh = dict(quest=q, test=r.get("test", "-"), result=res, floor=done, total=total,
                         cls=r.get("class", "-"), step=strip_step(r.get("first_failing_step")) or "-",
                         dropped="" if (res == "PASS" or b is None) else b.get("dropped", ""))
            if b is None and q in full:
                continue  # outside --filter: never rewrite a row this run did not gate
            if b is None:
                out[q] = fresh
            elif other_test(b, r):
                continue  # another test's steps say nothing about this row
            elif b["result"] == "PASS" and res != "PASS" and (drops or {}).get(q) in DROP_REASONS:
                fresh["dropped"] = drops[q]  # --drop: the PR also needs the Strict-Pass-Drop trailer
                out[q] = fresh
            elif ((b["result"] == "PASS" and res != "PASS")
                  or (res in ("ERROR", "SKIP") and b["result"] not in ("ERROR", "SKIP"))
                  or went_back((b["floor"], b["total"]), (done, total))
                  or (res != "PASS" and b["floor"] is not None and b["total"] is not None
                      and (done < b["floor"] or (total - done) > (b["total"] - b["floor"])))):
                # Never loosen a row: a regression stays red; a floor held by steps left, or a
                # longer playthrough with more steps left, keeps the old row (--check-diff would
                # read the new one as a loosening). Update it by hand with a Baseline-Grow trailer.
                continue
            else:
                out[q] = fresh
        write_baseline(path, out)
        print(f"strict_gate: wrote {len(out)} baseline rows ({len(out) - len(full)} new, {len(raised)} raised)")
        return 0

    dropped = sorted((q, b) for q, b in base.items() if b.get("dropped"))
    lost_shards = sorted(set(range(shards)) - seen) if shards else []
    print(f"STRICT-GATE rows={len(rows)} pass={passed} baseline={len(base)} regressed={len(regressed)} "
          f"missing={len(missing)} new_fail={len(new_fail)} raised={len(raised)} held={len(held)} "
          f"pass_dropped={len(dropped)} "
          f"filter={','.join(only) if only else ''}")
    if lost_shards:
        print(f"::error::strict_gate: shard(s) {lost_shards} wrote no report (crashed or artifact lost): "
              f"{len(missing)} baselined quests unreported")
    elif missing:
        for q in missing[:MISSING_SHOWN]:
            print(f"::error::strict_gate: {q}: in the baseline, not in the report (crashed shard, renamed class or lost artifact)")
        if len(missing) > MISSING_SHOWN:
            print(f"::error::strict_gate: ... and {len(missing) - MISSING_SHOWN} more baselined quests not in the report")
    for m in regressed:
        print(f"::error::strict_gate: {m}")
    for m in new_fail:
        print(f"::error::strict_gate: {m}")
    for m in held:
        print(f"::warning::strict_gate: floor held by steps left: {m}")
    for m in swaps:
        print(f"  class swap (report only): {m}")
    for q, b in dropped:
        r = rows.get(q, {})
        print(f"  pass dropped ({b['dropped']}): {q}: floor {b['floor']}/{b['total']}, now {r.get('result', '-')} "
              f"{r.get('steps_done', '?')}/{r.get('steps_total', '?')}")
    for q in new_pass:
        print(f"  new quest passes strict (run --raise to record it): {q}")
    for m in raised:
        print(f"  better than the baseline (run --raise to lock it in): {m}")
    return 1 if (regressed or missing or new_fail or lost_shards) else 0


def git(*args):
    return subprocess.run(("git",) + args, capture_output=True, text=True, check=True).stdout


def check_diff(base_ref, path, rel):
    merge_base = git("merge-base", base_ref, "HEAD").strip()
    shown = subprocess.run(("git", "show", f"{merge_base}:{rel}"), capture_output=True, text=True)
    old = parse_baseline(shown.stdout) if shown.returncode == 0 else {}
    new = parse_baseline(open(path, encoding="utf-8").read()) if os.path.exists(path) else {}
    excuse = {m.group(1): m.group(2) for m in TRAILER.finditer(git("log", "--format=%B", f"{merge_base}..HEAD"))}.get(rel)
    hard, bad, excused_drops = [], [], []  # hard: Baseline-Grow does not excuse it
    drops = {}
    for m in DROP_LINE.finditer(git("log", "--format=%B", f"{merge_base}..HEAD")):
        d = DROP_BODY.match(m.group(1))
        if not d:
            hard.append(f"Strict-Pass-Drop line not '<Quest>: <reason>': {m.group(0).strip()[:120]}")
        elif d.group(2) not in DROP_REASONS:
            hard.append(f"Strict-Pass-Drop: {d.group(1)}: reason '{d.group(2)}' is not one of {', '.join(DROP_REASONS)}")
        else:
            drops[d.group(1)] = d.group(2)
    log = git("log", "--format=%B", f"{merge_base}..HEAD")
    changes = {m.group(1): m.group(2) for m in TEST_CHANGE.finditer(log)}
    renamed = {q for q, o in old.items() if q in new and o["test"] not in ("", "-") and new[q]["test"] != o["test"]}
    for q in sorted(renamed - set(changes)):
        hard.append(f"{q}: its row names another test ('{old[q]['test']}' -> '{new[q]['test']}') without a "
                    f"'Strict-Test-Change: {q}: <why>' trailer")
    for q in sorted(set(changes) - renamed):
        hard.append(f"Strict-Test-Change: {q}: names no row whose test this diff changes")
    used = set()
    for q, o in sorted(old.items()):
        n = new.get(q)
        if o["result"] == "PASS" and (n is None or n["result"] != "PASS"):
            what = "row removed" if n is None else f"PASS -> {n['result']}"
            steps = f"{o['floor']}/{o['total']} -> " + ("-" if n is None else f"{n['floor']}/{n['total']}")
            if q not in drops:
                hard.append(f"{q}: {what} without a 'Strict-Pass-Drop: {q}: <{'|'.join(DROP_REASONS)}>' trailer")
            elif n is not None and n.get("dropped") != drops[q]:
                hard.append(f"{q}: {what}: its row's dropped column says '{n.get('dropped')}', the trailer says '{drops[q]}'")
            else:
                used.add(q)
                excused_drops.append(f"{q}: {drops[q]}: {what}, steps {steps}")
            continue
        if n is None:
            bad.append(f"{q}: row removed")
        elif o["floor"] is not None and n["floor"] is None:
            bad.append(f"{q}: floor {o['floor']} -> unmeasured")
        elif o["floor"] is not None and n["result"] != "PASS" and (
                n["floor"] < o["floor"] or n["total"] is None or o["total"] is None
                or (n["total"] - n["floor"]) > (o["total"] - o["floor"])):
            # Strict here, unlike the gate: in the file itself nothing shows the playthrough really
            # changed length, so a fallen floor or more steps left (a raised total) is a loosening.
            bad.append(f"{q}: floor {o['floor']}/{o['total']} -> {n['floor']}/{n['total']}")
    for q, n in sorted(new.items()):
        if q not in old and n["result"] != "PASS":
            bad.append(f"{q}: new {n['result']} row")
    for q in sorted(set(drops) - used):
        hard.append(f"Strict-Pass-Drop: {q}: names no PASS row that this diff drops")
    print(f"STRICT-GATE-DIFF base={merge_base[:9]} old={len(old)} new={len(new)} hard={len(hard)} "
          f"pass_excused={len(excused_drops)} loosened={len(bad)} excused={'yes' if (bad and excuse) else 'no'}")
    for m in excused_drops:
        print(f"  pass drop excused: {m}")
    for q in sorted(renamed & set(changes)):
        print(f"  test changed: {q}: '{old[q]['test']}' -> '{new[q]['test']}': {changes[q]}")
    for m in hard:
        print(f"::error::strict_gate --check-diff: {m}")
    for m in bad:
        print(("  excused: " if excuse else "::error::strict_gate --check-diff: ") + m)
    if bad and excuse:
        print(f"  Baseline-Grow: {rel}: {excuse}")
    return 1 if hard or (bad and not excuse) else 0


def main(argv):
    path = BASELINE
    if "--baseline" in argv:
        i = argv.index("--baseline")
        path = argv[i + 1]
        argv = argv[:i] + argv[i + 2:]
    if "--check-diff" in argv:
        rest = [a for a in argv if not a.startswith("--")]
        rel = os.path.relpath(path, git("rev-parse", "--show-toplevel").strip()).replace(os.sep, "/") if path != BASELINE else REL
        return check_diff(rest[0] if rest else "origin/main", path, rel)
    only = None
    if "--filter" in argv:
        i = argv.index("--filter")
        only = [f.strip() for f in argv[i + 1].split(",") if f.strip()] or None
        argv = argv[:i] + argv[i + 2:]
    shards = None
    if "--shards" in argv:
        i = argv.index("--shards")
        shards = int(argv[i + 1])
        argv = argv[:i] + argv[i + 2:]
    drops = {}
    while "--drop" in argv:
        i = argv.index("--drop")
        q, _, why = argv[i + 1].partition("=")
        if why not in DROP_REASONS:
            print(f"::error::strict_gate: --drop {argv[i + 1]}: reason must be one of {', '.join(DROP_REASONS)}")
            return 2
        drops[q] = why
        argv = argv[:i] + argv[i + 2:]
    root = next((a for a in argv if not a.startswith("--")), ".")
    return gate(root, path, "--raise" in argv, only, shards, drops)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
