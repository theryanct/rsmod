#!/usr/bin/env python3
"""The boot job's signal lines as a small artifact (release 3, for verify.py; 12-23).

verify.py reads Batch boot's `boot` log for its signals (features.toml), its `mode=` line and its `op_coverage: ` lines. That
log is about 10 MB, a 15-40 s download at every merge. Batch boot's `signals` job reads it once on GitHub and keeps only
those lines: verify downloads this file, and the whole log only when the file is missing. It decides nothing: a line left
out here makes verify's row red (a missing signal), never green.

Kept, in log order, the text after GitHub's timestamp: every line that holds any signal string of this commit's
features.toml (each `signals` list of a [feature.*] and every [fixtures] value, "a|b" split), `mode=` or `op_coverage: `.
echo lines are kept too: verify drops them itself. The first line is `SIGNALS sha=<40> run=<id> job=<id>`.

  signals.py <run id> <sha> <out file>     (GH_TOKEN; reads tools/ci/features.toml of the checkout)
"""
import os
import re
import sys
import tomllib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import tree_reuse  # noqa: E402  (gh_json, REPO)

JOB = "boot"
ALWAYS = ("mode=", "op_coverage: ")
STAMP = re.compile(r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z ")


def strings(features):
    """Every substring a signal of [features] (features.toml, parsed) can match, plus ALWAYS."""
    out = set(ALWAYS)
    for row in (features.get("feature") or {}).values():
        for s in row.get("signals") or []:
            out |= {x for x in s.split("|") if x}
    for s in (features.get("fixtures") or {}).values():
        out |= {x for x in str(s).split("|") if x}
    return out


def keep(log, want):
    """The lines of [log] (timestamp cut) that hold any of [want], in order."""
    out = []
    for line in log.splitlines():
        text = STAMP.sub("", line, count=1)
        if any(w in text for w in want):
            out.append(text)
    return out


def main(argv, api=tree_reuse.gh_json, root="."):
    if len(argv) != 3 or not argv[0].isdigit() or not re.fullmatch(r"[0-9a-f]{40}", argv[1]):
        print(__doc__)
        return 2
    run, sha, path = argv
    with open(os.path.join(root, "tools", "ci", "features.toml"), "rb") as f:
        want = strings(tomllib.load(f))
    jobs = [j for j in api(f"repos/{tree_reuse.REPO}/actions/runs/{run}/jobs?per_page=100").get("jobs", []) if j.get("name") == JOB]
    if len(jobs) != 1:
        print(f"SIGNALS none: {len(jobs)} jobs named {JOB} in run {run}")
        return 1
    lines = keep(api(f"repos/{tree_reuse.REPO}/actions/jobs/{jobs[0]['id']}/logs", raw=True), want)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(f"SIGNALS sha={sha} run={run} job={jobs[0]['id']}\n")
        f.writelines(x + "\n" for x in lines)
    print(f"SIGNALS kept {len(lines)} line(s) of job {jobs[0]['id']} ({len(want)} signal strings)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
