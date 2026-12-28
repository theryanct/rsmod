#!/usr/bin/env python3
"""The evidence for release_count.py, collected from GitHub (release-events design, item 4). Reads only: gh api, run logs and
artifact downloads into a work folder.

    python3 -I tools/ci/release_evidence.py <release sha> --out evidence.json --work <dir>
        [--selection affected-tests.txt [--root <checkout>]] [--selection-from-focused]
        [--exception Class=why ...] [--short | --short-from-boot] [--min-units 1805] [--boot-max-s 120]
        [--laptop-ticket ~/.claude/checks/full-run-gate/tickets/<sha>.json]
    --short-from-boot: short exactly when the release run's boot log says SHORT-RELEASE yes (its last such line). A
    run whose RAIL-GATE line says mode=short must have that line; a full or affected run has none and needs none.
    The release-count check uses it, so the count follows the plan CI itself decided.

Rules:
  - runs are matched by tree (the release sha's tree), never by branch name: a run on another commit with the same files
    counts, a run on the same branch with other files does not;
  - main's own Batch boot (after the merge, same tree, mode=main) is not a release run and is never picked;
  - of each kind (focused, strict, Batch boot, ticket checks) the NEWEST run on the tree decides. A newer run that is red
    or not finished is never passed over: it is the one counted, so the count goes red;
  - a Batch boot that reused an early boot (REUSED-BOOT run=<id>) brings that run's boot lines, from its own log, and
    that run must have the same tree;
  - a missing run, artifact, log or record, or a failed download, is a problem row in `collect_problems`, never an
    empty list. release_count turns each into a red row.
The selection is the release's own (tools/ci/affected_tests.py writes .data/ci/affected-tests.txt). --selection-from-focused
takes the focused run's own filter instead and says so in `selection_source`: a stand-in for a dry check, not a count.
"""
import argparse
import base64
import glob
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402
import reuse_lines as rl  # noqa: E402

REPO = "theryanct/rsmod"
from ticket_checks import TRUSTED as TICKET_TRUSTED  # noqa: E402  (the copy beside this script: main's in CI)
BOOT_CHECKS = rl.BOOT_CHECKS
RAW_RX = re.compile(r"^([^\t]*)\t[^\t]*\t(.*)$")  # gh run view --log: job, step, then the stamped line
WORKFLOWS = {"focused": "focused-integ.yml", "strict": "strict-quests.yml", "boot": "batch-boot.yml",
             "ticket": "ticket-checks.yml"}
PAGES = 5  # newest 500 runs per workflow: far more than a day's
SIGNALS = ("BOOT OK after ", "BOOT-STATIC steps=", "BASE-EVIDENCE ", "op_coverage: ", "SHORT-RELEASE ", "RAIL-GATE scope=",
           "REUSED-BOOT run=", "BUILD FAILED", "RAN-ONCE ",
           # 3.2 review S4: kept so the count's "REUSED line without evidence" guard can fire
           "REUSED-STATIC ", "REUSED-BOOTSTATIC ", "REUSED-UNIT ", "REUSE-TWIN ")
LOG_RX = re.compile(r"^[^\t]*\t[^\t]*\t\ufeff?\d{4}-\d\d-\d\dT[\d:.]+Z (.*)$")
TESTS_RX = re.compile(r"--tests \*([A-Za-z0-9_]+)\b")  # the run's patterns are *Class; prose ("--tests only") is not
SUITE_RX = re.compile(r"<testsuite\b[^>]*>")


class GhError(Exception):
    pass


# ---- decisions (no network) ---------------------------------------------------------------------

def newest(runs, kind, problems, required=True):
    """The newest run of one kind on the tree; a problem row when there is none (if required) or it has not finished.
    strict and ticket-checks are not required here: whether the release needs them is release_count's call (its form)."""
    if not runs:
        if required:
            problems.append(f"no {kind} run on the release's tree")
        return None
    r = sorted(runs, key=lambda x: (x.get("created_at") or "", x.get("id") or 0), reverse=True)[0]
    if r.get("status") != "completed":
        problems.append(f"the newest {kind} run {r.get('id')} has not finished ({r.get('status')})")
    return r


MODE_RX = re.compile(r"RAIL-GATE scope=\S+ .*\bmode=(\S+)")  # release_count.MODE_RX: the same plan line, read the same way


def affected_mode(own_lines):
    """Is the release run's own plan mode=affected? The first RAIL-GATE line decides, as in release_count.count_all."""
    m = MODE_RX.search("\n".join(own_lines or []))
    return bool(m) and m.group(1) == "affected"


def signal_lines(log_text):
    """The log's signal lines, message only, and only where the message STARTS with a signal (a fixture's 'ok ...' line
    that mentions one is not a signal)."""
    out = []
    for raw in (log_text or "").splitlines():
        m = LOG_RX.match(raw)
        msg = m.group(1) if m else raw
        if msg.startswith(SIGNALS):
            out.append(msg.strip())
    return out


def reuse_log_lines(log_text):
    """[(job, line)] of the log's REUSED-* / REUSE-TWIN lines, each as reuse_lines reads it (contract 1: the job's
    name kept, so a line from any job but `reused` is red there; an env block or an echo never matches)."""
    out = []
    for raw in (log_text or "").splitlines():
        m = RAW_RX.match(raw)
        if not m:
            continue
        t = rl.whole(m.group(2))
        if rl.START_RX.match(t) or t.startswith("REUSE-TWIN "):
            out.append((m.group(1), t))
    return out


def boot_skipped_steps(raw_jobs):
    """True when the run's job boot skipped any step (then whether it stood down its static steps is asked)."""
    return any(s.get("conclusion") == "skipped" for j in raw_jobs or [] if j.get("name") == rl.BOOT_JOB
               for s in j.get("steps") or [])


def reuse_evidence(gh, b, rlines, raw_jobs, safe):
    """boot.reuse for release_count (twins contract 4): job `reused`'s lines, the latest attempt's jobs, the run's tree,
    Real-Run: from the run's head commit, each named twin looked up on GitHub, and job boot's steps against the head's
    boot_checks.txt with main's (the head's first parent) UNION the head's (contract 2, 2b). Anything unread is left
    out, so the reader is red on it, never green."""
    head = b.get("head_sha")
    c = safe(f"boot {b['id']}: head commit {str(head)[:9]}", gh.commit, head) or {}
    parent = (c.get("parents") or [None])[0]
    listed = rl.step_names(safe(f"boot {b['id']}: {BOOT_CHECKS} at {str(head)[:9]}", gh.file_at, head, BOOT_CHECKS))
    main_list = rl.step_names(safe(f"boot {b['id']}: {BOOT_CHECKS} at {str(parent)[:9]}", gh.file_at, parent, BOOT_CHECKS)
                              if parent else None)
    look = rl.gh_lookup(lambda p: gh.api(f"repos/{REPO}/{p}"), gh.job_log)
    lookup = {}
    for _, t in rlines:
        m = rl.LINE_RX.fullmatch(t)
        if not m:
            continue
        run, job = int(m.group(2)), int(m.group(3))
        key = f"{run}/{job}"
        if key not in lookup:
            got = safe(f"twin run {run} job {job}", look, run, job)
            if got:
                lookup[key] = got
    return {"lines": [list(x) for x in rlines], "jobs": [[j.get("name"), j.get("conclusion")] for j in raw_jobs or []],
            "tree": b.get("tree"), "real_run": any(x.startswith("Real-Run:") for x in (c.get("message") or "").splitlines()),
            "lookup": lookup, "boot": rl.boot_of(raw_jobs, listed, rl.union_of(main_list, listed))}


def reused_run(lines):
    for x in lines:
        m = re.match(r"REUSED-BOOT run=(\d+)", x)
        if m:
            return int(m.group(1))
    return None


def suites_from_xml(texts):
    """[{name, tests, skipped, failures, errors, timestamp}] from JUnit files' first <testsuite> tag."""
    out = []
    for t in texts:
        m = SUITE_RX.search(t or "")
        if not m:
            continue
        a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(0)))
        out.append({k: (int(a.get(k, 0) or 0) if k in ("tests", "skipped", "failures", "errors") else a.get(k))
                    for k in ("name", "tests", "skipped", "failures", "errors", "timestamp")})
    return out


def selection_from_file(text, module_classes):
    """affected-tests.txt (one Gradle task per line, then its --tests patterns) -> classes. A line without --tests is a
    whole module: module_classes(task) gives its *Test classes (None: it can't be read, a problem)."""
    want, problems = set(), []
    for line in (text or "").splitlines():
        p = line.split()
        if not p:
            continue
        cl = [c.split(".")[-1].lstrip("*") for i, c in enumerate(p) if i and p[i - 1] == "--tests"]
        if not cl:
            got = module_classes(p[0])
            if got is None:
                problems.append(f"the classes of whole module {p[0]} can't be read")
                continue
            cl = got
        want.update(cl)
    return sorted(want), problems


def selection_from_focused(log_text):
    return sorted(set(TESTS_RX.findall(log_text or "")))


def ticket_records(jsons, problems):
    out = []
    for name, text in jsons:
        try:
            r = json.loads(text)
        except ValueError:
            problems.append(f"ticket record {name} is not JSON")
            continue
        out.append({"check": r.get("check"), "ok": r.get("ok"), "sha": r.get("sha"), "line": r.get("line"), "source": "ci",
                    "rec_run": r.get("run"), "rec_attempt": r.get("attempt"),
                    # 12-24 A1: what a tooling release's count needs to take the record (release_count.traced_problem)
                    **{k: r.get(k) for k in ("tree", "trace", "outside", "closure", "checkers", "workflow_ref", "event")}})
    return out


def laptop_ticket_rows(text, problems):
    """The ticket hook's record on R (~/.claude/checks/full-run-gate/tickets/<sha>.json) -> op_new and content_steps rows.
    Its `checks` values read "ok <why>" or "RED <why>"."""
    try:
        t = json.loads(text)
    except ValueError:
        problems.append("the laptop ticket record is not JSON")
        return []
    out = []
    for c in ("op_new", "content_steps"):
        v = (t.get("checks") or {}).get(c)
        if v is None:
            continue  # release_count: "no <c> record from the laptop ticket"
        out.append({"check": c, "ok": str(v).startswith("ok ") and t.get("ok") is True, "sha": t.get("sha"),
                    "line": str(v) if t.get("ok") is True else f"the ticket itself is BLOCKED; {v}", "source": "laptop"})
    return out


# ---- GitHub -------------------------------------------------------------------------------------

class Gh:
    def __init__(self, repo=REPO, root=None):
        self.repo, self.root = repo, root

    def _run(self, *args, binary=False):
        p = subprocess.run(["gh", *args], capture_output=True, text=not binary)
        if p.returncode:
            err = p.stderr.decode("utf-8", "replace") if binary else p.stderr
            raise GhError(f"gh {' '.join(args[:3])}: {err.strip()[:300]}")
        return p.stdout

    def api(self, path):
        return json.loads(self._run("api", path) or "null")

    def tree(self, sha):
        return self.api(f"repos/{self.repo}/commits/{sha}")["commit"]["tree"]["sha"]

    def files(self, sha):
        """The release's changed files: merge-base(origin/main, R)..R in the release checkout (12-23 review: any PR head,
        not only main + one merge; no file cap). Without a checkout, GitHub's compare of main...R, red when it could
        have been cut at its 300-file limit."""
        if self.root:
            def git(*a):
                p = subprocess.run(["git", "-C", self.root, *a], capture_output=True, text=True)
                if p.returncode:
                    raise GhError(f"git {' '.join(a[:2])}: {p.stderr.strip()[:200]}")
                return p.stdout
            base = git("merge-base", "origin/main", sha).strip()
            return [x for x in git("diff", "--name-only", "--no-renames", base, sha).splitlines() if x]
        got = self.api(f"repos/{self.repo}/compare/main...{sha}")
        listed = got.get("files") or []
        if len(listed) >= 300:
            raise GhError(f"compare main...{sha[:9]} lists {len(listed)} files: GitHub cuts it at 300, give --root")
        # a rename comes as both names, like git diff --no-renames (12-24: the tools-only rule must see the old path too)
        return [n for f in listed for n in (f.get("previous_filename"), f["filename"]) if n]

    def blobs(self, sha, paths):
        """{path: {"main": blob, "release": blob}} for the ticket count's trusted files (12-24 A1), from the release
        checkout: origin/main's and R's. "" = no such file. Without a checkout: GhError (no CI source, fails closed)."""
        if not self.root:
            raise GhError("no release checkout (--root): the blobs of the ticket checkers can't be read")
        out = {}
        for p in paths:
            got = {}
            for k, ref in (("main", "origin/main"), ("release", sha)):
                r = subprocess.run(["git", "-C", self.root, "rev-parse", "-q", "--verify", f"{ref}:{p}"],
                                   capture_output=True, text=True)
                got[k] = r.stdout.strip() if r.returncode == 0 else ""
            out[p] = got
        return out

    def pr_heads(self, sha):
        """The head branches of the open pull requests into main whose head is exactly R, from this repo only (a fork's
        like-named branch is not the release's branch, A1 review 7)."""
        got = self.api(f"repos/{self.repo}/commits/{sha}/pulls")
        if not isinstance(got, list):
            raise GhError("the pull requests of R can't be read")
        return sorted({p["head"]["ref"] for p in got if p.get("state") == "open" and p.get("base", {}).get("ref") == "main"
                       and p.get("head", {}).get("sha") == sha
                       and ((p.get("head") or {}).get("repo") or {}).get("full_name") == self.repo})

    def runs(self, workflow):
        out = []
        for page in range(1, PAGES + 1):
            got = self.api(f"repos/{self.repo}/actions/workflows/{workflow}/runs?per_page=100&page={page}")["workflow_runs"]
            out += [{"id": r["id"], "status": r["status"], "conclusion": r["conclusion"], "created_at": r["created_at"],
                     "head_sha": r["head_sha"], "tree": (r.get("head_commit") or {}).get("tree_id"), "attempt": r["run_attempt"], "event": r.get("event"),
                     "branch": r.get("head_branch")}
                    for r in got]
            if len(got) < 100:
                break
        return out

    def run(self, run_id):
        r = self.api(f"repos/{self.repo}/actions/runs/{run_id}")
        return {"id": r["id"], "status": r["status"], "conclusion": r["conclusion"], "created_at": r["created_at"],
                "head_sha": r["head_sha"], "tree": (r.get("head_commit") or {}).get("tree_id"), "attempt": r["run_attempt"], "event": r.get("event"),
                     "branch": r.get("head_branch")}

    def jobs(self, run_id):
        return [{"name": j["name"], "conclusion": j["conclusion"]}
                for j in self.api(f"repos/{self.repo}/actions/runs/{run_id}/jobs?per_page=100")["jobs"]]

    def raw_jobs(self, run_id):
        """The latest attempt's jobs as GitHub gives them, steps included (job boot's steps: twins contract 2)."""
        return self.api(f"repos/{self.repo}/actions/runs/{run_id}/jobs?per_page=100")["jobs"]

    def commit(self, sha):
        """{message, parents [sha]} of one commit."""
        c = self.api(f"repos/{self.repo}/commits/{sha}")
        return {"message": c["commit"]["message"], "parents": [p["sha"] for p in c.get("parents") or []]}

    def file_at(self, sha, path):
        """One file's text at a commit; raises when it can't be read."""
        got = self.api(f"repos/{self.repo}/contents/{path}?ref={sha}")
        return base64.b64decode(got["content"]).decode("utf-8")

    def job_log(self, job_id):
        """One job's log through gh_logs (the one reader of job logs: gh_logs_test pins it)."""
        try:
            return gh_logs.job_log(self.repo, job_id)
        except gh_logs.GhLogError as e:
            raise GhError(str(e)) from None

    def annotations(self, run_id):
        """Every check-run annotation of the run's jobs (the API, never a log grep: an echoed `::error::` in script text
        is not one) -> [{job, level, message}]. Any API error raises: unread is red, never an empty list."""
        out = []
        jobs, page = [], 1
        while True:  # every page: a run with more than 100 jobs must not hide one
            got = self.api(f"repos/{self.repo}/actions/runs/{run_id}/jobs?per_page=100&page={page}")["jobs"]
            jobs += got
            if len(got) < 100:
                break
            page += 1
        for j in jobs:
            page = 1
            while True:  # every page: an error must not hide behind 100 warnings
                got = self.api(f"repos/{self.repo}/check-runs/{j['id']}/annotations?per_page=100&page={page}")
                out += [{"job": j["name"], "level": a.get("annotation_level"), "message": a.get("message") or ""} for a in got]
                if len(got) < 100:
                    break
                page += 1
        return out

    def log(self, run_id):
        return self._run("run", "view", str(run_id), "-R", self.repo, "--log", binary=True).decode("utf-8", "replace")

    def artifacts(self, run_id):
        return [a["name"] for a in self.api(f"repos/{self.repo}/actions/runs/{run_id}/artifacts?per_page=100")["artifacts"]
                if not a.get("expired")]

    def download(self, run_id, name, dest):
        self._run("run", "download", str(run_id), "-R", self.repo, "-n", name, "-D", dest)
        return True


def read_tree(folder, pattern):
    out = []
    for f in sorted(glob.glob(os.path.join(folder, "**", pattern), recursive=True)):
        p = os.path.abspath(f)
        if os.name == "nt" and not p.startswith("\\\\?\\"):
            p = "\\\\?\\" + p  # JUnit paths in an artifact pass Windows' 260-character limit (a laptop dry run)
        with open(p, encoding="utf-8", errors="replace") as h:
            out.append((f, h.read()))
    return out


# ---- collect ------------------------------------------------------------------------------------

def collect(gh, sha, work, selection_text=None, module_classes=None, from_focused=False, exceptions=None, short=False,
            limits=None, laptop_ticket=None):
    problems = []
    ev = {"sha": sha, "tree": None, "selection": [], "selection_source": None, "exceptions": dict(exceptions or {}),
          "focused": [], "strict": [], "boot": {}, "ticket": [], "short": short, "files": None, "integ": {},
          "limits": dict(limits or {}), "collect_problems": problems, "runs": {}}
    try:
        tree = gh.tree(sha)
    except (GhError, KeyError, TypeError, ValueError) as e:
        problems.append(f"the tree of {sha[:9]} can't be read: {e}")
        return ev
    ev["tree"] = tree
    try:
        ev["files"] = gh.files(sha)  # None stays None when unreadable: release_count calls the form unknown (red)
    except (GhError, KeyError, TypeError, ValueError, IndexError) as e:
        problems.append(f"the release's changed files can't be read: {e}")
    picked = {}
    for kind, wf in WORKFLOWS.items():
        try:
            on_tree = [r for r in gh.runs(wf) if r["tree"] == tree]
        except (GhError, KeyError, TypeError, ValueError) as e:
            problems.append(f"the {kind} runs can't be listed: {e}")
            continue
        if kind == "boot":
            # main's own push run after the merge has the release's tree, but it is mode=main: no units, no whole suite.
            # It never stands in for the release run (12-23: it came in 3 min after tooling-one's merge).
            on_tree = [r for r in on_tree if r.get("branch") != "main"]
        picked[kind] = newest(on_tree, kind, problems, required=kind in ("focused", "boot"))
        if picked[kind]:
            ev["runs"][kind] = picked[kind]["id"]

    def safe(what, fn, *a):
        try:
            return fn(*a)
        except (GhError, KeyError, TypeError, ValueError, OSError) as e:
            problems.append(f"{what}: {e}")
            return None

    f = picked.get("focused")
    focused_log = None
    if f:
        names = safe(f"focused {f['id']}: artifacts", gh.artifacts, f["id"]) or []
        whole = [n for n in names if n.startswith("focused-xml-")]
        parts = [n for n in names if n.startswith("focused-part-xml-")]
        use = whole or parts
        if not use:
            problems.append(f"focused {f['id']}: no JUnit artifact (focused-xml-* or focused-part-xml-*)")
        suites = []
        for n in use:
            dest = os.path.join(work, f"focused-{f['id']}", n)
            if not safe(f"focused {f['id']}: download {n}", gh.download, f["id"], n, dest):
                continue
            got = suites_from_xml(t for _, t in read_tree(dest, "TEST-*.xml"))
            if not got:
                problems.append(f"focused {f['id']}: artifact {n} holds no JUnit suite")
            suites += got
        ev["focused"].append({"run": f["id"], "conclusion": f["conclusion"], "tree": f["tree"], "suites": suites,
                              "annotations": safe(f"focused {f['id']}: annotations", gh.annotations, f["id"])})
        if from_focused:
            focused_log = safe(f"focused {f['id']}: log", gh.log, f["id"])
    s = picked.get("strict")
    if s:
        jobs = safe(f"strict {s['id']}: jobs", gh.jobs, s["id"]) or []
        jobs = [j for j in jobs if j["name"].startswith("strict")]
        ev["strict"].append({"run": s["id"], "conclusion": s["conclusion"], "tree": s["tree"], "jobs": jobs,
                             "annotations": safe(f"strict {s['id']}: annotations", gh.annotations, s["id"])})
    b = picked.get("boot")
    if b:
        text = safe(f"boot {b['id']}: log", gh.log, b["id"])
        if text is None:
            problems.append(f"boot {b['id']}: no log")
        lines = signal_lines(text)
        own_lines = list(lines)  # the release run's own: a reused early run's lines never decide its plan
        reused = reused_run(lines)
        if reused:
            early = safe(f"reused early run {reused}", gh.run, reused)
            if early and early.get("tree") != tree:
                problems.append(f"the reused early run {reused} is on tree {str(early.get('tree'))[:9]}, not the release's")
            etext = safe(f"reused early run {reused}: log", gh.log, reused)
            lines += signal_lines(etext)
        ann = safe(f"boot {b['id']}: annotations", gh.annotations, b["id"])
        if reused and ann is not None:  # the early run whose boot and base stand in for this run's: its annotations count
            more = safe(f"reused early run {reused}: annotations", gh.annotations, reused)
            ann = None if more is None else ann + more
        ev["boot"] = {"run": b["id"], "conclusion": b["conclusion"], "tree": b["tree"], "lines": lines, "reused": reused,
                      "own_lines": own_lines, "annotations": ann}
        # Twins (contract 4): the release run's own job `reused` lines, or job boot standing its steps down, are judged
        # by reuse_lines.check at the count; boot.reuse is what it reads.
        rlines = reuse_log_lines(text)
        raw = safe(f"boot {b['id']}: jobs and steps", gh.raw_jobs, b["id"]) or []
        if rlines or boot_skipped_steps(raw):
            ev["boot"]["reuse"] = reuse_evidence(gh, b, rlines, raw, safe)
        # The whole suite, when the run had one (mode=full): its integ / * jobs and its merged JUnit.
        jobs = safe(f"boot {b['id']}: jobs", gh.jobs, b["id"]) or []
        integ_jobs = [j for j in jobs if j["name"].startswith("integ / ")]
        ev["integ"] = {"jobs": integ_jobs, "suites": []}
        if any(j["conclusion"] not in ("skipped", None) for j in integ_jobs):
            names = [n for n in (safe(f"boot {b['id']}: artifacts", gh.artifacts, b["id"]) or [])
                     if n.startswith("junit-xml-")]
            if not names:
                problems.append(f"boot {b['id']}: the whole suite ran, but there is no junit-xml-* artifact")
            for n in names:
                dest = os.path.join(work, f"integ-{b['id']}", n)
                if safe(f"boot {b['id']}: download {n}", gh.download, b["id"], n, dest):
                    ev["integ"]["suites"] += suites_from_xml(t for _, t in read_tree(dest, "TEST-*.xml"))
        # 12-28 (small-game, release-count 52255051422): an affected release run's own picked classes, from the artifact
        # verify reads (base.yml: junit-affected-<sha>-<run id>), of THIS counted run only: never a reused or other run's.
        # Only for mode=affected, so the evidence of every other plan is exactly as before.
        if affected_mode(own_lines):
            want = f"junit-affected-{sha}-{b['id']}"
            ev["affected"] = {"run": b["id"], "conclusion": b["conclusion"], "tree": b["tree"], "suites": []}
            names = [n for n in (safe(f"boot {b['id']}: artifacts", gh.artifacts, b["id"]) or []) if n == want]
            if not names:
                problems.append(f"boot {b['id']}: mode=affected, but there is no {want} artifact")
            for n in names:
                dest = os.path.join(work, f"affected-{b['id']}", n)
                if not safe(f"boot {b['id']}: download {n}", gh.download, b["id"], n, dest):
                    continue
                got = suites_from_xml(t for _, t in read_tree(dest, "TEST-*.xml"))
                if not got:
                    problems.append(f"boot {b['id']}: artifact {n} holds no JUnit suite")
                ev["affected"]["suites"] += got
    if short == "boot":  # the plan the release run's own rail-gate decided, never a guess
        own = ev["boot"].get("own_lines", [])
        modes = [m.group(1) for m in (re.search(r"RAIL-GATE scope=\S+ .*\bmode=(\S+)", x) for x in own) if m]
        said = [m.group(1) for m in (re.search(r"SHORT-RELEASE (yes|no)\b", x) for x in own) if m]
        ev["short"] = said[-1:] == ["yes"]
        # Only a short plan prints SHORT-RELEASE (rail-gate's "Short release, checked again"); a full or affected run
        # has none (12-23: the tooling-one full run), and its mode line says so. No RAIL-GATE line at all: release_count's
        # form is unknown, red.
        if modes[-1:] == ["short"] or (not modes and not said):
            if not said:
                problems.append("short from boot: the release run's boot log has no SHORT-RELEASE line")
            elif said[-1] != "yes":
                problems.append("short from boot: mode=short, but the release run's boot log says SHORT-RELEASE no")
        elif said[-1:] == ["yes"]:
            problems.append(f"short from boot: SHORT-RELEASE yes, but the rail-gate's plan is mode={modes[-1]}")
    t = picked.get("ticket")
    if t:
        # 12-24 A1: only the run's NEWEST attempt's artifact (its name carries the attempt): an older attempt's records
        # are never read, so no "listed last" decides between two.
        want_name = f"ticket-checks-{sha}-{t.get('attempt')}"
        names = [n for n in (safe(f"ticket {t['id']}: artifacts", gh.artifacts, t["id"]) or []) if n == want_name]
        if not names:
            problems.append(f"ticket {t['id']}: no {want_name} artifact (the run's newest attempt)")
        ev["ticket_blobs"] = safe("ticket: the checkers' blobs", gh.blobs, sha, TICKET_TRUSTED)
        ev["pr_heads"] = safe("ticket: the release's pull requests", gh.pr_heads, sha)
        for n in names:
            dest = os.path.join(work, f"ticket-{t['id']}", n)
            if not safe(f"ticket {t['id']}: download {n}", gh.download, t["id"], n, dest):
                continue
            recs = ticket_records(read_tree(dest, "*.json"), problems)
            if not recs:
                problems.append(f"ticket {t['id']}: artifact {n} holds no record")
            for r in recs:  # the run they came from, judged by release_count as the hook's from_ci does (12-23 review)
                r.update(run=t["id"], attempt=t.get("attempt"), run_event=t.get("event"),
                         run_conclusion=t.get("conclusion"), run_status=t.get("status"), run_sha=t.get("head_sha"),
                         run_branch=t.get("branch"), run_tree=t.get("tree"))
            ev["ticket"] += recs
    if laptop_ticket is not None:
        ev["ticket"] += laptop_ticket_rows(laptop_ticket, problems)
    if selection_text is not None:
        ev["selection"], more = selection_from_file(selection_text, module_classes or (lambda task: None))
        ev["selection_source"] = "affected-tests.txt"
        problems += more
    elif from_focused and focused_log:
        ev["selection"] = selection_from_focused(focused_log)
        ev["selection_source"] = "the focused run's own filter (a stand-in: not the recomputed selection)"
    else:
        problems.append("no selection given (affected-tests.txt)")
    return ev


def module_classes_in(root):
    def get(task):
        parts = task.strip(":").split(":")
        if parts[-1] != "integration":
            return None
        d = os.path.join(root, *parts[:-1], "src", "integration")
        if not os.path.isdir(d):
            return None
        return sorted(fn[:-3] for _, _, fs in os.walk(d) for fn in fs if fn.endswith("Test.kt"))
    return get


def main(argv, gh=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("sha")
    ap.add_argument("--out", required=True)
    ap.add_argument("--work", required=True)
    ap.add_argument("--selection")
    ap.add_argument("--root")
    ap.add_argument("--selection-from-focused", action="store_true")
    ap.add_argument("--exception", action="append", default=[])
    ap.add_argument("--short", action="store_true")
    ap.add_argument("--short-from-boot", action="store_true")
    ap.add_argument("--min-units", type=int, default=1805)
    ap.add_argument("--boot-max-s", type=int, default=120)
    ap.add_argument("--laptop-ticket", help="the ticket hook's record on R (a tooling release's op_new and content_steps)")
    a = ap.parse_args(argv)
    if not re.fullmatch(r"[0-9a-f]{40}", a.sha):
        print("release_evidence: give the full release sha")
        return 2
    exceptions = dict(x.split("=", 1) for x in a.exception if "=" in x)
    sel = open(a.selection, encoding="utf-8").read() if a.selection else None
    ev = collect(gh or Gh(root=a.root), a.sha, a.work, sel, module_classes_in(a.root) if a.root else None, a.selection_from_focused,
                 exceptions, "boot" if a.short_from_boot else a.short, {"min_units": a.min_units, "boot_max_s": a.boot_max_s},
                 open(a.laptop_ticket, encoding="utf-8").read() if a.laptop_ticket else None)
    with open(a.out, "w", encoding="utf-8", newline="\n") as f:
        json.dump(ev, f, indent=1)
    print(f"RELEASE-EVIDENCE sha={a.sha[:9]} runs={ev['runs']} problems={len(ev['collect_problems'])}")
    for x in ev["collect_problems"]:
        print("  - " + x)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
