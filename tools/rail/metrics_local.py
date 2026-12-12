#!/usr/bin/env python3
"""Laptop metrics (v8 §4 M1, the metrics_local rows). The manager runs it at the first check-in each day.

  python3 -I tools/rail/metrics_local.py

Inputs (no defaults: a metric whose input is missing prints `unknown`, never a guess):
  RSMOD_ESCAPES  the escape ledger TSV (L1): columns id, date (MM-DD or YYYY-MM-DD), status, cluster;
                 optional closed_by_test (yes/no) for the share closed with a test
  RSMOD_LIVE     the live server checkout (its HEAD is the deployed commit, as deploy-from-ci.sh reads it)
  RSMOD_REPO     a checkout with origin = theryanct/rsmod, used for git and gh (fetches PR heads);
                 not the live checkout

1 Escapes in the rolling last 7 days, by cluster; AUDIT for a cluster with 3 or more ("that cluster's
  step is audited before new content in it"). Undated rows are counted apart, never dropped.
  Share closed with a test: fixed rows with closed_by_test=yes over fixed rows (unknown without that column).
2 Oldest undeployed passing merge touching api/ content/ engine/ server/: every first-parent commit after
  the live HEAD on origin/main, judged by gate_eval (tools/ci/deploy_check.evaluate, the same definition the
  merge hook and the deploy check use). DEPLOY when its age is over 2 h.

Exit 0 (a report). Summary line:
  METRICS-LOCAL escapes_7d=N undated=U audit=<clusters|-> test_share=P|unknown
                undeployed=N oldest_age_h=H|- deploy=0|1|unknown
Pure functions are pinned by tools/rail/metrics_local_test.py in Batch boot.
"""
import csv
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
CI = os.path.join(HERE, "..", "ci")
AUDIT_AT = 3
DEPLOY_AFTER_H = 2
CODE_DIRS = ("api/", "content/", "engine/", "server/")


# ---- pure ----------------------------------------------------------------------------------------

def row_date(text, now):
    """MM-DD (the ledger's form; the year is the latest one not in the future) or YYYY-MM-DD; None if
    blank or unreadable."""
    text = (text or "").strip()
    try:
        if len(text) == 10:
            return datetime.strptime(text, "%Y-%m-%d").replace(tzinfo=timezone.utc)
        if len(text) == 5:
            d = datetime.strptime(f"{now.year}-{text}", "%Y-%m-%d").replace(tzinfo=timezone.utc)
            return d if d <= now else d.replace(year=now.year - 1)
    except ValueError:
        return None
    return None


def escapes(rows, now):
    """rows: dicts from the ledger. -> {"recent": {cluster: n}, "undated": n, "audit": [cluster],
    "test_share": float|None, "total": n}"""
    recent, undated, fixed, tested, has_col = {}, 0, 0, 0, False
    # Ledger dates are days: the window is today and the 6 days before it (rolling, not calendar weeks).
    start = now.replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(days=6)
    for r in rows:
        if not (r.get("id") or "").strip():
            continue
        if "closed_by_test" in r:
            has_col = True
        if (r.get("status") or "").strip() == "fixed":
            fixed += 1
            tested += (r.get("closed_by_test") or "").strip().lower() == "yes"
        d = row_date(r.get("date"), now)
        if d is None:
            undated += 1
        elif start <= d <= now:
            c = (r.get("cluster") or "").strip() or "(no cluster)"
            recent[c] = recent.get(c, 0) + 1
    audit = sorted(c for c, n in recent.items() if n >= AUDIT_AT)
    share = (tested / fixed) if has_col and fixed else None
    return {"recent": dict(sorted(recent.items(), key=lambda kv: -kv[1])), "undated": undated,
            "audit": audit, "test_share": share, "total": sum(1 for r in rows if (r.get("id") or "").strip())}


def oldest_undeployed(steps, paths_of, time_of, now):
    """steps: gate_eval.eval_range()["steps"] (oldest first, each with "commit" and "ok").
    -> (passing steps touching CODE_DIRS, oldest such commit or None, its age in hours or None)."""
    hits = [s["commit"] for s in steps if s.get("ok") and any(p.startswith(CODE_DIRS) for p in paths_of(s["commit"]))]
    if not hits:
        return 0, None, None
    t = time_of(hits[0])
    return len(hits), hits[0], (None if t is None else (now - t).total_seconds() / 3600)


def deploy_flag(age_h):
    return None if age_h is None else age_h > DEPLOY_AFTER_H


# ---- I/O -----------------------------------------------------------------------------------------

def git(repo, *args):
    r = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout.strip() if r.returncode == 0 else None


def undeployed(now):
    live_dir, repo = os.environ.get("RSMOD_LIVE"), os.environ.get("RSMOD_REPO")
    if not live_dir or not repo:
        return None, "set RSMOD_LIVE (live checkout) and RSMOD_REPO (a non-live checkout)"
    if os.path.realpath(live_dir) == os.path.realpath(repo):
        return None, "RSMOD_REPO must not be the live checkout (PR heads are fetched into it)"
    live = git(live_dir, "rev-parse", "HEAD")
    if git(repo, "fetch", "-q", "origin", "main") is None:
        return None, "git fetch origin main failed"
    target = git(repo, "rev-parse", "origin/main")
    if not live or not target:
        return None, "cannot read the live HEAD or origin/main"
    sys.path.insert(0, CI)
    import deploy_check  # noqa: E402  (its evaluate() runs gate_eval.collect + eval_range)
    require = deploy_check.require_list(os.path.join(os.path.expanduser("~"), ".claude", "merge-gate.json"))
    if not require:
        return None, "no merge-gate require list"
    result, error = deploy_check.evaluate(live, target, repo, require)
    if error:
        return None, error

    def paths_of(c):
        out = git(repo, "diff", "--name-only", f"{c}^1", c)
        return [] if out is None else out.splitlines()

    def time_of(c):
        out = git(repo, "log", "-1", "--format=%cI", c)
        return datetime.fromisoformat(out) if out else None

    return oldest_undeployed(result["steps"], paths_of, time_of, now), None


def main(argv):
    now = datetime.now(timezone.utc)
    path = os.environ.get("RSMOD_ESCAPES")
    esc = None
    if path and os.path.isfile(path):
        with open(path, encoding="utf-8", newline="") as f:
            esc = escapes(list(csv.DictReader(f, delimiter="\t")), now)
    print("## Local metrics (v8 M1)")
    if esc is None:
        print(f"escapes: unknown (RSMOD_ESCAPES {'unset' if not path else 'not a file'})")
    else:
        print(f"escapes, last 7 days: {sum(esc['recent'].values())} of {esc['total']} ({esc['undated']} undated, not counted)")
        for c, n in esc["recent"].items():
            print(f"  {n:>3}  {c}{'  AUDIT: audit this cluster step before new content in it' if c in esc['audit'] else ''}")
        share = esc["test_share"]
        shown = "unknown (no closed_by_test column)" if share is None else format(share, ".0%")
        print(f"share of fixed escapes closed with a test: {shown}")
    und, why = undeployed(now)
    if und is None:
        print(f"undeployed passing merges: unknown ({why})")
        n, oldest, age = None, None, None
    else:
        n, oldest, age = und
        flag = deploy_flag(age)
        print(f"undeployed passing merges touching {' '.join(CODE_DIRS)}: {n}"
              + ("" if oldest is None else f"; oldest {oldest[:9]}, {age:.1f} h{'  DEPLOY (over 2 h)' if flag else ''}"))
    print(summary_line(esc, und, age))
    return 0


def cluster_key(name):
    """One token per cluster for the key=value line: the ledger's leading cluster number, else a slug."""
    first = name.split(" ", 1)[0]
    return first if first.isdigit() else "_".join(name.split())


def summary_line(esc, und, age):
    unknown = "unknown"
    share = None if esc is None else esc["test_share"]
    fields = [
        ("escapes_7d", unknown if esc is None else sum(esc["recent"].values())),
        ("undated", unknown if esc is None else esc["undated"]),
        ("audit", unknown if esc is None else (",".join(map(cluster_key, esc["audit"])) or "-")),
        ("test_share", unknown if share is None else format(share, ".2f")),
        ("undeployed", unknown if und is None else und[0]),
        ("oldest_age_h", "-" if age is None else format(age, ".1f")),
        ("deploy", unknown if und is None else int(bool(deploy_flag(age)))),
    ]
    return "METRICS-LOCAL " + " ".join(f"{k}={v}" for k, v in fields)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
