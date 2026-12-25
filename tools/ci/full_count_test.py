#!/usr/bin/env python3
"""Fixtures for tools/ci/full_count.py: the pass and every refusal (must-fail). Prints FULL-COUNT-FIXTURES cases=N ok=K;
exit 1 when any case decides wrongly. The log lines are those Batch boot 51482906489 printed (12-24)."""
import datetime
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import full_count as fc  # noqa: E402

S, T = "a" * 40, "b" * 40
NOW = datetime.datetime(2026, 12, 24, 2, 0, tzinfo=datetime.timezone.utc)
STAMP = "2026-12-24T01:47:30.1234567Z "
RUN = {"id": 9, "path": fc.WORKFLOW, "head_sha": S, "head_commit": {"tree_id": T}, "status": "completed",
       "conclusion": "success", "event": "push", "head_branch": "integ/tools-3-1", "created_at": "2026-12-24T01:29:59Z",
       "run_started_at": "2026-12-24T01:29:59Z", "updated_at": "2026-12-24T01:47:41Z"}
def shard_jobs(ks, at=104):
    return [{"id": at + i, "name": f"integ / shard ({k})", "status": "completed", "conclusion": "success"}
            for i, k in enumerate(ks)]


JOBS = [{"id": 100 + i, "name": n, "status": "completed", "conclusion": "success"} for i, n in enumerate(fc.NEED_JOBS)]
JOBS += shard_jobs(range(1, 7))
JOBS += [{"id": 200, "name": "full", "status": "completed", "conclusion": "skipped"}]
BASE = [j for j in JOBS if not j["name"].startswith("integ / shard")]


def with_shards(ks):
    return BASE + shard_jobs(ks, at=400)
ID = {j["name"]: j["id"] for j in JOBS}
LOGS = {ID["scope"]: STAMP + "SCOPE code=true (main/integ)\n" + STAMP
        + "mode=full (1 core file(s), e.g. tools/ci/base_checks.py: decides which tests run and judges them)",
        ID["rail-gate"]: STAMP + "RAIL-GATE scope=success code=true boot=success mode=full base=success full=skipped "
        "integ=success reuse= reused=success ref=refs/heads/integ/tools-3-1\n" + STAMP + "RAIL-GATE pass",
        ID["integ / report"]: STAMP + "RAN-ONCE parts=6 classes=798 in the source=798 problems=0"}


with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "release-count.yml"),
          encoding="utf-8") as _f:
    WF = _f.read()


def go(runs=None, jobs=None, logs=None, ann=(), now=NOW, sha=S, tree=T):
    j = JOBS if jobs is None else jobs
    lg = LOGS if logs is None else logs
    return fc.judge(sha, tree, [RUN] if runs is None else runs, lambda rid: j, lambda jid: lg.get(jid, ""),
                    lambda rid: list(ann), now)


def run(**kw):
    return [dict(RUN, **kw)]


def state(*a, **kw):
    return go(*a, **kw)[0]


def jobs_with(name, **kw):
    return [dict(j, **kw) if j["name"] == name else j for j in JOBS]


def log_with(name, text):
    return {**LOGS, ID[name]: text}


CASES = [
    ("the full run on exactly this sha, finished and green: success", go(),
     ("success", "full mode: the long run is the count (Batch boot 9, RAN-ONCE 798/798)")),
    ("pending while the newest run goes", state(runs=run(status="in_progress", conclusion=None)), "pending"),
    ("pending: an older green run never stands for a newer one still going",
     state(runs=[RUN, dict(RUN, id=10, created_at="2026-12-24T01:50:00Z", status="queued", conclusion=None)]), "pending"),
    ("must-fail: no Batch boot run", state(runs=[]), "failure"),
    ("must-fail: only another workflow's run", state(runs=run(path=".github/workflows/focused-integ.yml")), "failure"),
    ("must-fail: a run on another sha", state(runs=run(head_sha="c" * 40)), "failure"),
    ("must-fail: a full run of another tree", state(runs=run(head_commit={"tree_id": "d" * 40})), "failure"),
    ("must-fail: a run without its tree", state(runs=run(head_commit=None)), "failure"),
    ("must-fail: a red run, a cancelled one", [state(runs=run(conclusion="failure")), state(runs=run(conclusion="cancelled"))],
     ["failure"] * 2),
    ("must-fail: the newest run red though an older one was green",
     state(runs=[RUN, dict(RUN, id=10, created_at="2026-12-24T01:50:00Z", conclusion="failure")]), "failure"),
    ("must-fail: a pull_request run, a push to an item/ branch",
     [state(runs=run(event="pull_request")), state(runs=run(head_branch="item/tools-3-1"))], ["failure"] * 2),
    ("must-fail: no start time, no end time, an end after now",
     [state(runs=run(run_started_at=None)), state(runs=run(updated_at=None)),
      state(runs=run(updated_at="2026-12-24T02:00:06Z"))], ["failure"] * 3),
    ("an end exactly COUNT_SLACK_S after now passes", state(runs=run(updated_at="2026-12-24T02:00:05Z")), "success"),
    ("must-fail: a short run posing as full: scope says mode=short, mode=affected, two mode lines, none",
     [state(logs=log_with("scope", STAMP + "mode=short (tools only)")), state(logs=log_with("scope", STAMP + "mode=affected")),
      state(logs=log_with("scope", f"{STAMP}mode=full\n{STAMP}mode=short")), state(logs=log_with("scope", STAMP + "SCOPE code=true"))],
     ["failure"] * 4),
    ("must-fail: a short run posing as full: its integ shards skipped, report missing, a shard twice",
     [state(jobs=jobs_with("integ / shard (3)", conclusion="skipped")),
      state(jobs=[j for j in JOBS if j["name"] != "integ / report"]),
      state(jobs=JOBS + [dict(JOBS[5], id=300)])], ["failure"] * 3),
    ("must-fail: rail-gate red, its plan not full, no pass line, two plan lines",
     [state(jobs=jobs_with("rail-gate", conclusion="failure")),
      state(logs=log_with("rail-gate", STAMP + "RAIL-GATE scope=success code=true mode=short\n" + STAMP + "RAIL-GATE pass")),
      state(logs=log_with("rail-gate", STAMP + "RAIL-GATE scope=success code=true mode=full")),
      state(logs=log_with("rail-gate", LOGS[ID["rail-gate"]] + "\n" + STAMP + "RAIL-GATE scope=success mode=full"))],
     ["failure"] * 4),
    ("must-fail: RAN-ONCE with 5 parts, fewer classes than the source, a problem, 0 classes, no line, an echoed line",
     [state(logs=log_with("integ / report", STAMP + "RAN-ONCE parts=5 classes=798 in the source=798 problems=0")),
      state(logs=log_with("integ / report", STAMP + "RAN-ONCE parts=6 classes=797 in the source=798 problems=0")),
      state(logs=log_with("integ / report", STAMP + "RAN-ONCE parts=6 classes=798 in the source=798 problems=1")),
      state(logs=log_with("integ / report", STAMP + "RAN-ONCE parts=6 classes=0 in the source=0 problems=0")),
      state(logs=log_with("integ / report", "")),
      state(logs=log_with("integ / report", STAMP + 'echo "RAN-ONCE parts=6 classes=798 in the source=798 problems=0"'))],
     ["failure"] * 6),
    ("must-fail: one error annotation (12-24: the missing compiled artifact); warnings don't count",
     [state(ann=[{"job": "integ / shard (2)", "level": "failure", "message": "Unable to download artifact(s)"}]),
      state(ann=[{"job": "boot", "level": "warning", "message": "Node 20 is deprecated"}])], ["failure", "success"]),
    # Ten parts, step 1 (12-24): the number of parts is read from the run (its shard jobs), never pinned or passed in.
    ("ten parts: a run of 10 shard jobs whose RAN-ONCE says parts=10 is a green count",
     go(jobs=with_shards(range(1, 11)), logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0")),
     ("success", "full mode: the long run is the count (Batch boot 9, RAN-ONCE 798/798)")),
    ("must-fail: parts=10 declared but 9 shard jobs ran (and 10 ran with parts=6, 6 ran with parts=10)",
     [state(jobs=with_shards(range(1, 10)), logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0")),
      state(jobs=with_shards(range(1, 11))),
      state(logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0"))],
     ["failure"] * 3),
    ("must-fail: parts=7, 7 shard jobs and RAN-ONCE parts=7 (not an allowed number)",
     state(jobs=with_shards(range(1, 8)), logs=log_with("integ / report", STAMP + "RAN-ONCE parts=7 classes=798 in the source=798 problems=0")),
     "failure"),
    ("must-fail: a gap in the shard jobs (1..10 without 4), a shard twice among ten, a shard job by another name",
     [state(jobs=with_shards([k for k in range(1, 11) if k != 4]), logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0")),
      state(jobs=with_shards(list(range(1, 11)) + [7]), logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0")),
      state(jobs=JOBS + [{"id": 500, "name": "integ / shard (07)", "status": "completed", "conclusion": "success"}]),
      state(jobs=JOBS + [{"id": 501, "name": "integ / shard (x)", "status": "completed", "conclusion": "skipped"}])],
     ["failure"] * 4),
    ("must-fail: no shard job at all; a red shard (10) among ten",
     [state(jobs=BASE), state(jobs=[dict(j, conclusion="failure") if j["name"] == "integ / shard (10)" else j
                                    for j in with_shards(range(1, 11))],
                              logs=log_with("integ / report", STAMP + "RAN-ONCE parts=10 classes=798 in the source=798 problems=0"))],
     ["failure"] * 2),
    ("the reasons name what the run showed", [go(jobs=with_shards(range(1, 10)))[1], go(jobs=with_shards(range(1, 8)))[1],
                                              go(jobs=with_shards([1, 2, 3, 5, 6, 7]))[1], go(jobs=with_shards([1, 2, 2, 3, 4, 5, 6]))[1]],
     ["run 9: the run's shard jobs: 9 parts, not one of 6/10", "run 9: the run's shard jobs: 7 parts, not one of 6/10",
      "run 9: shard jobs [1, 2, 3, 5, 6, 7] are not 1..7 (highest 7, 6 ran)",
      "run 9: shard jobs [1, 2, 2, 3, 4, 5, 6] are not 1..6 (highest 6, 7 ran)"]),
    ("shard_count by itself: 1..6 and 1..10 are counted; a gap, a shard twice, a non-ASCII digit and none are refused",
     [fc.shard_count([f"integ / shard ({k})" for k in ks] + ["integ / report"])[0]
      for ks in (range(1, 7), range(1, 11), [1, 2, 3, 5, 6, 7], [1, 2, 2, 3, 4, 5, 6], list(range(1, 10)) + ["1\u0660"], [])],
     [6, 10, None, None, None, None]),
    ("the allowed set is 6 and 10 only", [fc.parts_total(n) is None for n in (5, 6, 7, 9, 10, 11, 0)],
     [False, True, False, False, True, False, False]),
    ("must-fail: the total from an argument instead of the run: main() takes the sha and the tree only (usage)",
     [fc.main([S, T, "10"]), fc.main([S, T, "--parts=10"]), hasattr(fc, "SHARDS")], [2, 2, False]),
    ("main(): a bad argument is usage, nothing asked", fc.main(["short"]), 2),
    ("wiring: release-count.yml asks full_count for mode=full with the sha's tree and posts its state; none stays red",
     all(x in WF for x in ("= mode=full ]", 'main-ci/tools/ci/full_count.py "$SHA" "$tree" > full.txt || rc=$?',
                           'tree=$(git -C release rev-parse "$SHA^{tree}")', 'elif [ "$rc" -eq 3 ]; then state=pending',
                           'post failure "no selection:')), True),
]


def main():
    bad = 0
    for name, got, want in CASES:
        ok = got == want
        bad += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {name}" + ("" if ok else f": got {got!r}, want {want!r}"))
    print(f"FULL-COUNT-FIXTURES cases={len(CASES)} ok={len(CASES) - bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
