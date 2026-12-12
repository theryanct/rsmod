#!/usr/bin/env python3
"""Laptop metrics (v8 §4 M1, the metrics_local rows). The manager runs it at the first check-in each day.

  python3 -I tools/rail/metrics_local.py

Inputs (no defaults: a metric whose input is missing prints `unknown`, never a guess):
  RSMOD_ESCAPES  the escape ledger TSV (L1): columns id, date (MM-DD or YYYY-MM-DD, CT days), status,
                 cluster, closed_by_test (yes / no / blank = unknown)
  RSMOD_LIVE     the live server checkout (its HEAD is the deployed commit, as deploy-from-ci.sh reads it)
  RSMOD_REPO     a checkout with origin = theryanct/rsmod, used for git and gh (fetches PR heads);
                 not the live checkout

1 Escapes in the rolling last 7 days, by cluster; AUDIT for a cluster with 3 or more ("that cluster's
  step is audited before new content in it"). Undated rows (blank, unreadable, or a future day) are
  counted apart, never dropped. Share closed with a test: yes / (yes + no) over fixed rows; blank is
  unknown, never "no" (the unknown count is printed).
2 Oldest undeployed passing merge touching api/ content/ engine/ server/: every first-parent commit after
  the live HEAD on origin/main, judged by gate_eval (tools/ci/deploy_check.evaluate, the same definition the
  merge hook and the deploy check use). DEPLOY when its age is over 2 h. A passing merge after a failing
  one counts here although deploy_check would stop its prefix at the failure (this metric is the age of
  waiting work, not what one deploy could take).

Exit 0 (a report). Summary line:
  METRICS-LOCAL escapes_7d=N undated=U audit=<clusters|-> test_share=P|unknown test_unknown=K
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

def ledger_today(now):
    """The ledger's dates are Central Time days: today's date there (CST, UTC-6, when no tz data)."""
    try:
        from zoneinfo import ZoneInfo
        return now.astimezone(ZoneInfo("America/Chicago")).date()
    except Exception:  # noqa: BLE001  (no tzdata on this machine)
        return (now - timedelta(hours=6)).date()


def row_date(text, today):
    """A date: MM-DD (the ledger's form) or YYYY-MM-DD. An MM-DD in a later month than today's is last
    year (December rows read in January); a day later this month or any future full date is a typo:
    None (undated), as are blank and unreadable values."""
    from datetime import date
    text = (text or "").strip()
    try:
        if len(text) == 10:
            d = date.fromisoformat(text)
        elif len(text) == 5:
            d = date.fromisoformat(f"{today.year}-{text}")
            if d.month > today.month:
                d = d.replace(year=today.year - 1)
        else:
            return None
    except ValueError:
        return None
    return None if d > today else d


def escapes(rows, now):
    """rows: dicts from the ledger. -> {"recent": {cluster: n}, "undated": n, "audit": [cluster],
    "test_share": float|None, "total": n}"""
    recent, undated, yes, no, unknown = {}, 0, 0, 0, 0
    # Ledger dates are CT days: the window is today and the 6 days before it (rolling, not calendar weeks).
    today = ledger_today(now)
    start = today - timedelta(days=6)
    for r in rows:
        if not (r.get("id") or "").strip():
            continue
        if (r.get("status") or "").strip() == "fixed":
            v = (r.get("closed_by_test") or "").strip().lower()
            yes, no, unknown = yes + (v == "yes"), no + (v == "no"), unknown + (v not in ("yes", "no"))
        d = row_date(r.get("date"), today)
        if d is None:
            undated += 1
        elif start <= d <= today:
            c = (r.get("cluster") or "").strip() or "(no cluster)"
            recent[c] = recent.get(c, 0) + 1
    audit = sorted(c for c, n in recent.items() if n >= AUDIT_AT)
    # Share closed with a test: yes / (yes + no) over fixed rows; blank is unknown, never "no".
    share = yes / (yes + no) if yes + no else None
    return {"recent": dict(sorted(recent.items(), key=lambda kv: -kv[1])), "undated": undated,
            "audit": audit, "test_share": share, "test_unknown": unknown,
            "total": sum(1 for r in rows if (r.get("id") or "").strip())}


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
        shown = "unknown (no fixed row has closed_by_test yes/no)" if share is None else format(share, ".0%")
        print(f"share of fixed escapes closed with a test: {shown}; {esc['test_unknown']} fixed rows unknown")
    und, why = undeployed(now)
    if und is None:
        print(f"undeployed passing merges: unknown ({why})")
        n, oldest, age = None, None, None
    else:
        n, oldest, age = und
        flag = deploy_flag(age)
        when = "age unknown" if age is None else f"{age:.1f} h{'  DEPLOY (over 2 h)' if flag else ''}"
        print(f"undeployed passing merges touching {' '.join(CODE_DIRS)}: {n}"
              + ("" if oldest is None else f"; oldest {oldest[:9]}, {when}"))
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
        ("test_unknown", unknown if esc is None else esc["test_unknown"]),
        ("undeployed", unknown if und is None else und[0]),
        ("oldest_age_h", "-" if age is None else format(age, ".1f")),
        # 0 only when there is nothing to deploy or the oldest is known to be under 2 h.
        ("deploy", unknown if und is None or (und[1] is not None and age is None) else int(bool(deploy_flag(age)))),
    ]
    return "METRICS-LOCAL " + " ".join(f"{k}={v}" for k, v in fields)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
