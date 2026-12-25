#!/usr/bin/env python3
"""Prune finished branches on GitHub (owner 12-23: "add a github action step that prunes ... so you arent remembering").
Run by .github/workflows/branch-prune.yml; tools/ci/branch_prune_test.py pins every rule.

  merged <head sha> <base sha> [--dry-run]
                                  after a merged PR: every branch whose tip is the PR's head or an ancestor of it
                                  (contained, no name guessing) and not of its base, at once, whatever its age: its work
                                  is in the merge (a release's own integ/ and item/ branches, 12-23).
  daily [--dry-run]               probe/*, early/*, integ/* and item/*-red<digits> branches whose newest workflow run finished
                                  (updated_at) over 24 h ago, or that have no run and a tip older than 2 days; never a
                                  tip pushed in the last 6 h. Any other
                                  item/* goes only after a merge.

Never, checked first and in this order: the keep file (branch_prune_keep.txt, main's copy; unreadable = red, nothing
deleted), a hard-coded deny list (main, bundle/*, parked/*, wip/*), the default branch,
protected branches, the head or base of any open PR, a branch a workflow run is still using (queued or running).
Nothing is lost: a branch whose tip is not an ancestor of origin/main gets a tag archive/<branch>-<short sha> on that
tip before its name is deleted; one main contains needs none. Each action is one line: PRUNE <branch> <sha> <rule>
archived|contained. At most MAX_DELETIONS per run: more stops red and lists them all. A failed GitHub call stops red.
Right before each deletion the branch's sha is read again: a branch that moved since the list was made is skipped.
--dry-run prints the same list and changes nothing. Git runs in a checkout with every branch fetched as origin/*.
"""
import datetime
import fnmatch
import json
import os
import re
import subprocess
import sys
import urllib.parse

REPO = "theryanct/rsmod"
DENY = ("main", "bundle/*", "parked/*", "wip/*")
DAILY = ("probe/*", "early/*", "integ/*")
# item/<name>-red, -red2, -red-3, -red2-1: a red copy's name ends in -red and digits only (not item/ui-redesign).
RED = re.compile(r"item/.+-red\d*(-\d+)*")
MAX_DELETIONS = 30
UNFINISHED = ("queued", "in_progress", "waiting", "requested", "pending")  # every status GitHub has for a run not done
RUN_AGE = datetime.timedelta(hours=24)
NO_RUN_AGE = datetime.timedelta(days=2)
RECENT = datetime.timedelta(hours=6)
# More never-globs, read from main's checkout beside this script: one glob per line, # comments.
KEEP_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "branch_prune_keep.txt")


def read_keep(path=KEEP_FILE):
    try:
        with open(path, encoding="utf-8") as f:
            globs = [l.split("#", 1)[0].strip() for l in f]
    except OSError as e:
        raise Stop(f"keep file {path} unreadable: {e}")
    globs = [g for g in globs if g]
    if not globs:
        raise Stop(f"keep file {path} names nothing")
    return globs


class Stop(Exception):
    """A reason to end the run red."""


def denied(name, default, protected, open_heads, running):
    """Why this branch may never be pruned, or None."""
    if any(fnmatch.fnmatchcase(name, p) for p in DENY):
        return "deny list"
    if name == default:
        return "default branch"
    if name in protected:
        return "protected"
    if name in open_heads:
        return "open PR"
    if name in running:
        return "a run is using it"
    return None


def iso(t):
    return datetime.datetime.fromisoformat(t.replace("Z", "+00:00"))


def daily_due(name, newest_run, tip_time, now):
    """newest_run: {status, updated_at} or None; tip_time: the tip commit's time (aware). -> due?"""
    if not (any(fnmatch.fnmatchcase(name, p) for p in DAILY) or RED.fullmatch(name)):
        return False
    if now - tip_time < RECENT:  # a fresh tip outweighs an old run
        return False
    if newest_run is None:
        return now - tip_time > NO_RUN_AGE
    return newest_run["status"] == "completed" and now - iso(newest_run["updated_at"]) > RUN_AGE


def recent(newest_run, tip_time, now):
    """Pushed, or run, in the last RECENT: a branch maybe still waiting on its ticket."""
    return now - tip_time < RECENT or (newest_run is not None and now - iso(newest_run["updated_at"]) < RECENT)


def plan(branches, ctx, rule, now, head=None, base=None):
    """branches: {name: sha}. ctx: keep (globs), default, protected, open_heads, running (sets), is_ancestor(a, b),
    on_main(sha), newest_run(name), tip_time(sha). -> ([(name, sha, rule, archived)], [(name, why kept)])."""
    out, kept = [], []
    for name in sorted(branches):
        sha = branches[name]
        if any(fnmatch.fnmatchcase(name, p) for p in ctx["keep"]):
            kept.append((name, "keep file"))
            continue
        why = denied(name, ctx["default"], ctx["protected"], ctx["open_heads"], ctx["running"])
        if why:
            kept.append((name, why))
            continue
        if rule == "merged":
            # The PR's head itself, or contained in it, but not already in its base (a branch made at main's tip before
            # its first commit). No age rule here: a release's own integ/ and item/ branches were pushed and run minutes
            # before the merge, and kept by one they turned the next ticket's tidy red (12-23). A branch with any commit
            # beyond the head is not contained and stays; open PRs and running runs stay by the never list above.
            due = (sha == head or ctx["is_ancestor"](sha, head)) and not ctx["is_ancestor"](sha, base)
        else:
            due = daily_due(name, ctx["newest_run"](name), ctx["tip_time"](sha), now)
        if due:
            out.append((name, sha, rule, not ctx["on_main"](sha)))
    if len(out) > MAX_DELETIONS:
        raise Stop(f"{len(out)} branches to prune, over {MAX_DELETIONS}: " + ", ".join(n for n, *_ in out))
    return out, kept


def gh(args, run=subprocess.run):
    r = run(["gh", "api", *args], capture_output=True, text=True)
    if r.returncode != 0:
        raise Stop(f"GitHub said: gh api {' '.join(args[:3])}: {r.stderr.strip()[:200]}")
    return json.loads(r.stdout) if r.stdout.strip() else None


def git(*args, run=subprocess.run):
    return run(["git", *args], capture_output=True, text=True)


def pages(api, path):
    """Every item of a paged list (the REST answer is a list)."""
    out, n = [], 1
    while True:
        got = api([f"{path}{'&' if '?' in path else '?'}per_page=100&page={n}"])
        out += got
        if len(got) < 100:
            return out
        n += 1


def context(api=gh, g=git):
    info = api([f"repos/{REPO}"])
    branches = {b["name"]: b["commit"]["sha"] for b in pages(api, f"repos/{REPO}/branches")}
    protected = {b["name"] for b in pages(api, f"repos/{REPO}/branches?protected=true")}
    # Both ends of every open PR: its head (from this repo) and the branch it would merge into.
    open_heads = set()
    for p in pages(api, f"repos/{REPO}/pulls?state=open"):
        open_heads.add(p["base"]["ref"])
        if p["head"]["repo"] and p["head"]["repo"]["full_name"] == REPO:
            open_heads.add(p["head"]["ref"])
    # Every unfinished run, from the list itself: each status, every page, to a short page (3.2, 12-24). total_count is
    # not read. The old stop ("count > listed: red") was meant to keep a branch whose run sat on a page never read; the
    # pages read to the end cover that. Right after a merge GitHub's count runs ahead of the list it gives the Actions
    # token (3.1's merge, run 51487712482, twice), so that stop made every merge red. A failed page, or a run without a
    # head_branch, is red with nothing deleted.
    running = set()
    for status in UNFINISHED:
        page = 1
        while True:
            got = api([f"repos/{REPO}/actions/runs?status={status}&per_page=100&page={page}"])
            runs = got.get("workflow_runs") if isinstance(got, dict) else None
            if not isinstance(runs, list) or not all(isinstance(w, dict) and isinstance(w.get("head_branch"), str)
                                                     for w in runs):
                raise Stop(f"runs {status} page {page}: not a list of runs with a branch")
            running |= {w["head_branch"] for w in runs}
            if len(runs) < 100:
                break
            page += 1

    def is_ancestor(a, b):
        r = g("merge-base", "--is-ancestor", a, b)
        if r.returncode not in (0, 1):
            raise Stop(f"git merge-base {a[:9]} {b[:9]}: {r.stderr.strip()[:200]}")
        return r.returncode == 0

    def newest_run(name):
        got = api([f"repos/{REPO}/actions/runs?branch={urllib.parse.quote(name, safe='')}&per_page=1"])
        return got["workflow_runs"][0] if got["workflow_runs"] else None

    def tip_time(sha):
        r = g("show", "-s", "--format=%cI", sha)
        if r.returncode:
            raise Stop(f"git show {sha[:9]}: {r.stderr.strip()[:200]}")
        return iso(r.stdout.strip())

    ctx = {"default": info["default_branch"], "protected": protected, "open_heads": open_heads, "running": running,
           "is_ancestor": is_ancestor, "on_main": lambda sha: is_ancestor(sha, "origin/main"),
           "newest_run": newest_run, "tip_time": tip_time}
    return branches, ctx


# 3.2c's merge (12-24): GitHub's own delete-on-merge can remove a branch between our list and our delete. That branch is
# gone, which is what the prune wanted; only these two exact answers say so. Any other error stays red.
READ_GONE = ("(HTTP 404)",)
DELETE_GONE = ("Reference does not exist", "(HTTP 422)")


def gone(err, marks):
    """True when the Stop from gh says every one of [marks]: the branch is no longer there."""
    return all(m in str(err) for m in marks)


def apply(actions, api=gh, dry_run=True, out=sys.stdout):
    """Archive (when needed) and delete each, re-reading its sha first. -> number deleted."""
    done = 0
    for name, sha, rule, archived in actions:
        what = "archived" if archived else "contained"
        if dry_run:
            print(f"PRUNE {name} {sha[:12]} {rule} {what} (dry run)", file=out)
            continue
        try:
            now_sha = api([f"repos/{REPO}/git/ref/heads/{urllib.parse.quote(name)}"])["object"]["sha"]
        except Stop as e:
            if not gone(e, READ_GONE):
                raise
            print(f"GONE {name}: deleted since the list (the re-read said Not Found)", file=out)
            continue
        if now_sha != sha:
            print(f"SKIP {name}: moved {sha[:12]} -> {now_sha[:12]} since the list", file=out)
            continue
        if archived:
            tag = f"archive/{name}-{sha[:9]}"
            try:
                api(["-X", "POST", f"repos/{REPO}/git/refs", "-f", f"ref=refs/tags/{tag}", "-f", f"sha={sha}"])
            except Stop as e:
                if "already exists" not in str(e):
                    raise
                # The tag is there from an earlier run: on this very sha it already keeps the tip; on another, skip.
                has = api([f"repos/{REPO}/git/ref/tags/{urllib.parse.quote(tag)}"])["object"]["sha"]
                if has != sha:
                    print(f"SKIP {name}: tag {tag} exists on {has[:12]}, not {sha[:12]}", file=out)
                    continue
        try:
            api(["-X", "DELETE", f"repos/{REPO}/git/refs/heads/{urllib.parse.quote(name)}"])
        except Stop as e:
            if not gone(e, DELETE_GONE):
                raise
            print(f"GONE {name}: deleted since the re-read (the delete said Reference does not exist)", file=out)
            continue
        print(f"PRUNE {name} {sha[:12]} {rule} {what}", file=out)
        done += 1
    return done


def main(argv, api=gh, g=git, now=None, out=sys.stdout, keep_file=KEEP_FILE):
    dry = "--dry-run" in argv
    args = [a for a in argv if a != "--dry-run"]
    if not ((len(args) == 3 and args[0] == "merged") or args == ["daily"]):
        print(__doc__, file=out)
        return 2
    try:
        keep = read_keep(keep_file)
        branches, ctx = context(api, g)
        ctx["keep"] = keep
        actions, kept = plan(branches, ctx, args[0], now or datetime.datetime.now(datetime.timezone.utc),
                             *(args[1:3] if args[0] == "merged" else ()))
        for name, why in kept:
            if why not in ("deny list", "keep file"):
                print(f"KEEP {name}: {why}", file=out)
        n = apply(actions, api, dry, out)
    except Stop as e:
        print(f"::error::branch prune: {e}", file=out)
        return 1
    print(f"BRANCH-PRUNE rule={args[0]} candidates={len(actions)} deleted={n}{' dry-run' if dry else ''}", file=out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
