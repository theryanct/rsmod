#!/usr/bin/env python3
"""The release count of a mode=full release (3.2, 12-24): release-count.yml had no selection to count for one and
posted red, so no tools release could merge. Here the long run is the count: success only when the newest Batch boot
run on exactly this sha is that release's full run, finished and green.

  full_count.py <sha> <tree>     prints FULL-COUNT state=<success|pending|failure> <reason>; exit 0 success, 3 pending,
                                 1 failure. release-count.yml posts that state. Run from main's checkout.

The newest Batch boot run (by created_at, then id) of all those GitHub lists for the sha decides:
  pending   it is still going (a newer push run decides, never an older green one)
  success   every one of these holds:
            - workflow file .github/workflows/batch-boot.yml, head_sha == sha, tree == the sha's tree (read by the
              caller from the release checkout), event push, branch integ/*;
            - completed/success, started (run_started_at), and updated_at no later than now + COUNT_SLACK_S;
            - jobs scope, boot, rail-gate, integ / report and integ / shard (1)..(N): each exactly once, each success,
              N read from the run (the shard jobs present: exactly 1..N, no gap) and one of PARTS_ALLOWED (6, 10);
            - scope's log has exactly one `mode=` line, and it is mode=full (a short or affected run posing as full
              is refused);
            - rail-gate's log has exactly one `RAIL-GATE scope=...` line with mode=full, and a `RAIL-GATE pass` line;
            - integ / report's log has one `RAN-ONCE parts=N classes=C in the source=C problems=0` line, C > 0, its N the
              shard jobs' N;
            - no failure-level check-run annotation in any job (the release count's own rule, 3.2 (a)).
  failure   anything else, including no run, a run on another sha or tree, or anything unreadable (fails closed).
"""
import datetime
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402

REPO = "theryanct/rsmod"
WORKFLOW = ".github/workflows/batch-boot.yml"
COUNT_SLACK_S = 5
# The long run's parts (ten parts, step 1, 12-24): no number is pinned here. The count is read from the run itself, the
# `integ / shard (k)` jobs that ran, and judged strictly: exactly 1..N, each once, N one of PARTS_ALLOWED, and the
# report's RAN-ONCE parts= equal to N. release_count.py and ran_once.py read the same set from here.
PARTS_ALLOWED = (6, 10)
SHARD_PREFIX = "integ / shard"
SHARD_RX = re.compile(r"integ / shard \(([1-9][0-9]*)\)")
NEED_JOBS = ("scope", "boot", "rail-gate", "integ / report")
STAMP_RX = re.compile(r"^\ufeff?(?:\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z )?")
MODE_LINE = re.compile(r"mode=(\S+)(?: .*)?")
GATE_LINE = re.compile(r"RAIL-GATE scope=\S+ .*")
GATE_MODE = re.compile(r"\bmode=(\S+)")
RAN_ONCE = re.compile(r"RAN-ONCE parts=([0-9]+) classes=([0-9]+) in the source=([0-9]+) problems=([0-9]+)\s*")


def parts_total(total):
    """None when total is an allowed number of parts, else why not."""
    return None if total in PARTS_ALLOWED else f"{total} parts, not one of {'/'.join(map(str, PARTS_ALLOWED))}"


def shard_count(names):
    """names: every job name of the run. -> (N, None) when the shard jobs are exactly integ / shard (1)..(N), each once,
    N allowed; else (None, why). A job that starts like a shard job but is not one by its exact name is refused."""
    names = [str(n) for n in names if str(n).startswith(SHARD_PREFIX)]
    odd = sorted(n for n in names if not SHARD_RX.fullmatch(n))
    if odd:
        return None, f"shard jobs with names that are no part's: {odd[:3]}"
    got = sorted(int(SHARD_RX.fullmatch(n).group(1)) for n in names)
    if not got:
        return None, "no integ / shard (k) job"
    n = got[-1]  # a shard twice or a gap makes got differ from 1..n
    if got != list(range(1, n + 1)):
        return None, f"shard jobs {got} are not 1..{n} (highest {n}, {len(got)} ran)"
    why = parts_total(n)
    return (None, f"the run's shard jobs: {why}") if why else (n, None)


def lines(text):
    return [STAMP_RX.sub("", x, count=1) for x in (text or "").splitlines()]


def utc(t):
    return datetime.datetime.fromisoformat(t.replace("Z", "+00:00")) if t else None


def judge(sha, tree, runs, jobs_of, log_of, annotations_of, now):
    """runs: GitHub's run objects for the sha. jobs_of(run id) -> [{id, name, status, conclusion}]; log_of(job id) -> text;
    annotations_of(run id) -> [{job, level, message}]. Any reader may raise: the caller makes that a failure.
    -> (state, reason)."""
    mine = [r for r in runs if r.get("path") == WORKFLOW]
    if not mine:
        return "failure", "no Batch boot run on this sha"
    r = max(mine, key=lambda x: (x.get("created_at") or "", x.get("id") or 0))
    rid = r.get("id")
    if r.get("head_sha") != sha:
        return "failure", f"run {rid} is on {str(r.get('head_sha'))[:9]}, not {sha[:9]}"
    if r.get("status") != "completed":
        return "pending", f"Batch boot {rid} has not finished"
    if r.get("conclusion") != "success":
        return "failure", f"Batch boot {rid} is {r.get('conclusion')}"
    if (r.get("head_commit") or {}).get("tree_id") != tree:
        return "failure", f"run {rid} is of tree {str((r.get('head_commit') or {}).get('tree_id'))[:9]}, not {tree[:9]}"
    if r.get("event") != "push" or not str(r.get("head_branch") or "").startswith("integ/"):
        return "failure", f"run {rid} is a {r.get('event')} run on {r.get('head_branch')}, not a push to integ/*"
    started, updated = utc(r.get("run_started_at")), utc(r.get("updated_at"))
    if started is None or updated is None or updated > now + datetime.timedelta(seconds=COUNT_SLACK_S):
        return "failure", f"run {rid}: start {r.get('run_started_at')} / end {r.get('updated_at')} not readable or after now"
    jobs = jobs_of(rid)
    by = {}
    for j in jobs:
        by.setdefault(j.get("name"), []).append(j)
    for n in NEED_JOBS:
        got = by.get(n, [])
        if len(got) != 1:
            return "failure", f"run {rid} has {len(got)} '{n}' jobs, not one"
        if got[0].get("status") != "completed" or got[0].get("conclusion") != "success":
            return "failure", f"run {rid}: {n} is {got[0].get('status')}/{got[0].get('conclusion')}"
    shards, why = shard_count([j.get("name") for j in jobs])
    if why:
        return "failure", f"run {rid}: {why}"
    for k in range(1, shards + 1):
        j = (by.get(f"integ / shard ({k})") or [{}])[0]
        if j.get("status") != "completed" or j.get("conclusion") != "success":
            return "failure", f"run {rid}: integ / shard ({k}) is {j.get('status')}/{j.get('conclusion')}"
    modes = [m.group(1) for x in lines(log_of(by["scope"][0]["id"])) for m in [MODE_LINE.fullmatch(x)] if m]
    if modes != ["full"]:
        return "failure", f"run {rid}: scope says mode {modes or 'nothing'}, not one mode=full"
    gate = lines(log_of(by["rail-gate"][0]["id"]))
    gl = [x for x in gate if GATE_LINE.fullmatch(x)]
    gm = [m.group(1) for x in gl for m in [GATE_MODE.search(x)] if m]
    if len(gl) != 1 or gm != ["full"] or "RAIL-GATE pass" not in gate:
        return "failure", f"run {rid}: rail-gate does not say one mode=full plan and pass"
    ro = [m.groups() for x in lines(log_of(by["integ / report"][0]["id"])) for m in [RAN_ONCE.fullmatch(x)] if m]
    if len(ro) != 1:
        return "failure", f"run {rid}: integ / report has {len(ro)} RAN-ONCE summary lines, not one"
    parts, classes, source, problems = (int(x) for x in ro[0])
    if parts != shards or classes <= 0 or classes != source or problems:
        return "failure", (f"run {rid}: RAN-ONCE parts={parts} classes={classes} in the source={source} problems={problems}"
                           f" ({shards} shard jobs ran)")
    bad = [a for a in annotations_of(rid) if a.get("level") == "failure"]
    if bad:
        return "failure", f"run {rid}: {len(bad)} error annotation(s), e.g. {bad[0].get('job')}: {str(bad[0].get('message'))[:60]}"
    return "success", f"full mode: the long run is the count (Batch boot {rid}, RAN-ONCE {classes}/{source})"


def gh(path, raw=False):
    p = subprocess.run(["gh", "api", path], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if p.returncode:
        raise RuntimeError(f"gh api {path[:80]}: {p.stderr.strip()[:200]}")
    return p.stdout if raw else json.loads(p.stdout)


def paged(path, key):
    out, page = [], 1
    while True:
        got = gh(f"{path}{'&' if '?' in path else '?'}per_page=100&page={page}")[key]
        out += got
        if len(got) < 100:
            return out
        page += 1


def annotations(run_id):
    out = []
    for j in paged(f"repos/{REPO}/actions/runs/{run_id}/jobs", "jobs"):
        page = 1
        while True:  # every page: an error must not hide behind 100 warnings
            got = gh(f"repos/{REPO}/check-runs/{j['id']}/annotations?per_page=100&page={page}")
            out += [{"job": j["name"], "level": a.get("annotation_level"), "message": a.get("message") or ""} for a in got]
            if len(got) < 100:
                break
            page += 1
    return out


def main(argv, now=None):
    if len(argv) != 2 or not all(re.fullmatch(r"[0-9a-f]{40}", a) for a in argv):
        print(__doc__, file=sys.stderr)
        return 2
    sha, tree = argv
    try:
        state, why = judge(sha, tree, paged(f"repos/{REPO}/actions/workflows/batch-boot.yml/runs?head_sha={sha}", "workflow_runs"),
                           lambda rid: paged(f"repos/{REPO}/actions/runs/{rid}/jobs", "jobs"),
                           lambda jid: gh_logs.job_log(REPO, jid), annotations,
                           now or datetime.datetime.now(datetime.timezone.utc))
    except Exception as e:  # unreadable is red, never green
        state, why = "failure", f"could not read the run: {str(e)[:120]}"
    print(f"FULL-COUNT state={state} {why}")
    return {"success": 0, "pending": 3}.get(state, 1)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
