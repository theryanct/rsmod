#!/usr/bin/env python3
"""May this release skip its release run? (Ryan 2026-12-20, 18:27: "skip the release run when the short runs passed".)

A release (integ/**) is `short` only when every one of these holds; otherwise it runs today's affected or full plan:
  1. the release line is origin/main plus merges only, and every merge is clean: `git show --remerge-diff` of each is
     empty, so no conflict was resolved by hand and nothing came in that no item brought;
  2. no changed file is the test harness or runner, CI, a gate, or core code (affected_tests' core list): see BLOCKED.
     An exception list (a name ending _allow, _baseline or allowlist, .tsv or .txt) under tools/quest-check/ or in
     the in-game tests' resources that only loses rows is allowed; a truth or reference list never is;
  3. every item (a merge parent that is not on origin/main, read from the commits, never from a list) and the release
     commit itself have a green focused run (focused-integ.yml) and a green strict run (strict-quests.yml) on their own
     sha or on a commit with the same tree. The newest finished run of each kind decides: a red one newer than the green
     one wins. Cancelled runs say nothing;
  4. the newest finished daily full run on main is green, and less than 48 hours old. Stricter than daily.py, which
     passes over a daily run that broke without test results: here that one is not green, so the release run runs.
The ticket and the reviews (SHIPs) live on the laptop, where CI can't see them: verify.py checks those before a merge.
Anything that can't be checked means "not short", never the smaller plan.

Usage: python3 -I tools/ci/short_release.py <rev> [base, default origin/main]   exit 0 short, 1 not short
"""
import json
import re
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
REPO = "theryanct/rsmod"
WORKFLOWS = ("focused-integ.yml", "strict-quests.yml")
RED = ("failure", "timed_out", "startup_failure", "action_required")
# Rule 2, besides affected_tests' core list (engine, api/testing, the build, the test choice and the parts).
BLOCKED = (
    (".github/", "CI"),
    ("tools/ci/", "CI and its gates"),
    ("tools/rail/", "the gates"),
    ("tools/quest-check/", "the quest gates"),
    ("tools/quests/", "the quest tools the gates use"),
)
SHRINK_ONLY_OK = ("tools/quest-check/",)
# Only exception lists may lose rows without counting: an allow list or a baseline. A truth or reference list
# (qh_steps.tsv, client_shared_vars.txt, quest_end_states.tsv, ...) that loses rows makes a gate weaker.
EXCEPTION_LIST = re.compile(r"[_-](allow|baseline|allowlist)\.(tsv|txt)$")


def blocked(changes, core):
    """changes: [(path, added lines, deleted lines)] (None for a binary file); core: [(prefix, why)].
    -> [(path, why)] of the files that need the release run."""
    out = []
    for path, added, deleted in changes:
        why = next((w for p, w in core if path == p or (p.endswith("/") and path.startswith(p))), None)
        if why is None:
            why = next((w for p, w in BLOCKED if path.startswith(p)), None)
            if why and path.startswith(SHRINK_ONLY_OK) and EXCEPTION_LIST.search(path) and added == 0 and deleted:
                why = None  # a shrink-only list that only shrank: stricter, not looser
        if why is None and "/src/integration/" in path and not path.endswith("Test.kt"):
            shrank = "/src/integration/resources/" in path and EXCEPTION_LIST.search(path) and added == 0 and deleted
            why = None if shrank else "the test harness (in-game test code or data that is not a test class)"
        if why:
            out.append((path, why))
    return out


def run_verdict(runs, tree_of, tree):
    """runs: one workflow's runs, newest first, {databaseId, headSha, status, conclusion}; tree_of(sha) -> tree or None.
    -> (ok, text). The newest finished run on a commit with this tree decides."""
    for r in runs:
        if r["status"] != "completed" or r["conclusion"] not in ("success",) + RED:
            continue
        if tree_of(r["headSha"]) != tree:
            continue
        if r["conclusion"] == "success":
            return True, f"run {r['databaseId']} green on {r['headSha'][:9]}"
        return False, f"run {r['databaseId']} on {r['headSha'][:9]} is {r['conclusion']}, newer than any green one"
    return False, "no finished run on this commit or one with the same files"


def daily_green(runs, now, max_age_h=48):
    """runs: the daily full runs on main, newest first. -> (ok, text): the newest finished one decides."""
    import datetime
    for r in runs:
        if r["status"] != "completed":
            continue
        age = (now - datetime.datetime.fromisoformat(r["updatedAt"].replace("Z", "+00:00"))).total_seconds() / 3600
        name = f"daily run {r['databaseId']}, {age:.0f} h ago"
        if age > max_age_h:
            return False, f"{name}: older than {max_age_h} hours"
        if r["conclusion"] != "success":
            return False, f"{name}: {r['conclusion']}"
        return True, f"{name}: green"
    return False, "no finished daily run on main"


def decide(merge_issues, line_issues, blocked_files, verdicts, daily_rule):
    """-> (short, [reasons]). verdicts: [(what, workflow, ok, text)]; daily_rule: (kind, text, _), kind "ok" when
    daily_green() says the newest daily run is green."""
    why = list(line_issues) + list(merge_issues)
    why += [f"{p}: {w}" for p, w in blocked_files]
    why += [f"{what}: {wf}: {text}" for what, wf, ok, text in verdicts if not ok]
    if not verdicts:
        why.append("no item and no release commit to judge")
    kind, text, _ = daily_rule
    if kind != "ok":
        why.append(f"the daily run on main: {text}")
    return not why, why


def git(*args):
    r = subprocess.run(["git", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"git {' '.join(args[:3])}: {r.stderr.strip()[:200]}")
    return r.stdout


def tree_of(sha, cache={}):  # noqa: B006 - one run, one cache
    if sha not in cache:
        r = subprocess.run(["git", "rev-parse", "-q", "--verify", sha + "^{tree}"], capture_output=True, text=True)
        cache[sha] = r.stdout.strip() if r.returncode == 0 else None
    return cache[sha]


def changes(base, head):
    out = []
    for line in git("diff", "--numstat", "--no-renames", base, head).splitlines():
        a, d, path = line.split("\t", 2)
        out.append((path, None if a == "-" else int(a), None if d == "-" else int(d)))
    return out


def line_of(base, head):
    """-> (line issues, merge issues, items). The first-parent line base..head must be merges only."""
    line_issues, merge_issues, items = [], [], []
    for row in git("rev-list", "--first-parent", "--parents", f"{base}..{head}").splitlines():
        sha, *parents = row.split()
        if len(parents) < 2:
            line_issues.append(f"{sha[:9]} is a commit of its own on the release line, not a merge of a reviewed item")
            continue
        if git("show", "--remerge-diff", "--format=", sha).strip():
            merge_issues.append(f"merge {sha[:9]} is not clean: a conflict was resolved by hand, or something came in")
        for p in parents[1:]:
            if subprocess.run(["git", "merge-base", "--is-ancestor", p, base]).returncode != 0:
                items.append(p)
    return line_issues, merge_issues, items


def daily_runs():
    r = subprocess.run(["gh", "run", "list", "-R", REPO, "--workflow", "nightly-ci.yml", "--branch", "main", "-L", "20",
                        "--json", "databaseId,status,conclusion,updatedAt,createdAt"], capture_output=True, text=True,
                       encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"the daily runs could not be read from GitHub: {r.stderr.strip()[:150]}")
    return sorted(json.loads(r.stdout), key=lambda x: x["createdAt"], reverse=True)


def runs_of(workflow):
    r = subprocess.run(["gh", "run", "list", "-R", REPO, "--workflow", workflow, "-L", "400",
                        "--json", "databaseId,headSha,status,conclusion,createdAt"], capture_output=True, text=True,
                       encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(f"the {workflow} runs could not be read from GitHub: {r.stderr.strip()[:150]}")
    return sorted(json.loads(r.stdout), key=lambda x: x["createdAt"], reverse=True)


def check(rev, base="origin/main"):
    """-> (short, reasons). Any error: not short."""
    try:
        import affected_tests as at
        import datetime
        head = git("rev-parse", rev).strip()
        mb = git("merge-base", base, head).strip()
        if mb != git("rev-parse", base).strip():
            return False, [f"{head[:9]} is not built on {base}"]
        line_issues, merge_issues, items = line_of(mb, head)
        runs = {wf: runs_of(wf) for wf in WORKFLOWS}
        verdicts = []
        for what, sha in [("release commit " + head[:9], head)] + [("item " + i[:9], i) for i in items]:
            for wf in WORKFLOWS:
                ok, text = run_verdict(runs[wf], tree_of, tree_of(sha))
                verdicts.append((what, wf, ok, text))
        ok, text = daily_green(daily_runs(), datetime.datetime.now(datetime.timezone.utc))
        return decide(merge_issues, line_issues, blocked(changes(mb, head), at.core_paths()), verdicts,
                      ("ok" if ok else "red", text, []))
    except Exception as e:  # noqa: BLE001 - anything unknown: the release run
        return False, [f"could not be checked: {e}"]


def main(argv):
    short, why = check(argv[0], argv[1] if len(argv) > 1 else "origin/main")
    print(f"SHORT-RELEASE {'yes' if short else 'no'}")
    for w in why:
        print("  " + w)
    return 0 if short else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
