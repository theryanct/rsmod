#!/usr/bin/env python3
"""The evidence for release_count.py, collected from GitHub (release-events design, item 4). Reads only: gh api, run logs and
artifact downloads into a work folder.

    python3 -I tools/ci/release_evidence.py <release sha> --out evidence.json --work <dir>
        [--selection affected-tests.txt [--root <checkout>]] [--selection-from-focused]
        [--exception Class=why ...] [--short | --short-from-boot] [--min-units 1805] [--boot-max-s 120]
    --short-from-boot: short exactly when the release run's boot log says SHORT-RELEASE yes (its last such line); no
    such line is a problem. The release-count check uses it, so the count follows the plan CI itself decided.

Rules:
  - runs are matched by tree (the release sha's tree), never by branch name: a run on another commit with the same files
    counts, a run on the same branch with other files does not;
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
import glob
import json
import os
import re
import subprocess
import sys

REPO = "theryanct/rsmod"
WORKFLOWS = {"focused": "focused-integ.yml", "strict": "strict-quests.yml", "boot": "batch-boot.yml",
             "ticket": "ticket-checks.yml"}
PAGES = 5  # newest 500 runs per workflow: far more than a day's
SIGNALS = ("BOOT OK after ", "BOOT-STATIC steps=", "BASE-EVIDENCE ", "op_coverage: ", "SHORT-RELEASE ", "RAIL-GATE scope=",
           "REUSED-BOOT run=", "BUILD FAILED")
LOG_RX = re.compile(r"^[^\t]*\t[^\t]*\t\ufeff?\d{4}-\d\d-\d\dT[\d:.]+Z (.*)$")
TESTS_RX = re.compile(r"--tests \*([A-Za-z0-9_]+)\b")  # the run's patterns are *Class; prose ("--tests only") is not
SUITE_RX = re.compile(r"<testsuite\b[^>]*>")


class GhError(Exception):
    pass


# ---- decisions (no network) ---------------------------------------------------------------------

def newest(runs, kind, problems):
    """The newest run of one kind on the tree; a problem row when there is none or it has not finished."""
    if not runs:
        problems.append(f"no {kind} run on the release's tree")
        return None
    r = sorted(runs, key=lambda x: (x.get("created_at") or "", x.get("id") or 0), reverse=True)[0]
    if r.get("status") != "completed":
        problems.append(f"the newest {kind} run {r.get('id')} has not finished ({r.get('status')})")
    return r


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
        out.append({"check": r.get("check"), "ok": r.get("ok"), "sha": r.get("sha"), "line": r.get("line")})
    return out


# ---- GitHub -------------------------------------------------------------------------------------

class Gh:
    def __init__(self, repo=REPO):
        self.repo = repo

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

    def runs(self, workflow):
        out = []
        for page in range(1, PAGES + 1):
            got = self.api(f"repos/{self.repo}/actions/workflows/{workflow}/runs?per_page=100&page={page}")["workflow_runs"]
            out += [{"id": r["id"], "status": r["status"], "conclusion": r["conclusion"], "created_at": r["created_at"],
                     "head_sha": r["head_sha"], "tree": (r.get("head_commit") or {}).get("tree_id"), "attempt": r["run_attempt"]}
                    for r in got]
            if len(got) < 100:
                break
        return out

    def run(self, run_id):
        r = self.api(f"repos/{self.repo}/actions/runs/{run_id}")
        return {"id": r["id"], "status": r["status"], "conclusion": r["conclusion"], "created_at": r["created_at"],
                "head_sha": r["head_sha"], "tree": (r.get("head_commit") or {}).get("tree_id"), "attempt": r["run_attempt"]}

    def jobs(self, run_id):
        return [{"name": j["name"], "conclusion": j["conclusion"]}
                for j in self.api(f"repos/{self.repo}/actions/runs/{run_id}/jobs?per_page=100")["jobs"]]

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
            limits=None):
    problems = []
    ev = {"sha": sha, "tree": None, "selection": [], "selection_source": None, "exceptions": dict(exceptions or {}),
          "focused": [], "strict": [], "boot": {}, "ticket": [], "short": short,
          "limits": dict(limits or {}), "collect_problems": problems, "runs": {}}
    try:
        tree = gh.tree(sha)
    except (GhError, KeyError, TypeError, ValueError) as e:
        problems.append(f"the tree of {sha[:9]} can't be read: {e}")
        return ev
    ev["tree"] = tree
    picked = {}
    for kind, wf in WORKFLOWS.items():
        try:
            on_tree = [r for r in gh.runs(wf) if r["tree"] == tree]
        except (GhError, KeyError, TypeError, ValueError) as e:
            problems.append(f"the {kind} runs can't be listed: {e}")
            continue
        if kind == "ticket" and not on_tree:
            problems.append("no ticket-checks run on the release's tree")
            continue
        picked[kind] = newest(on_tree, kind, problems)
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
        ev["focused"].append({"run": f["id"], "conclusion": f["conclusion"], "tree": f["tree"], "suites": suites})
        if from_focused:
            focused_log = safe(f"focused {f['id']}: log", gh.log, f["id"])
    s = picked.get("strict")
    if s:
        jobs = safe(f"strict {s['id']}: jobs", gh.jobs, s["id"]) or []
        jobs = [j for j in jobs if j["name"].startswith("strict")]
        ev["strict"].append({"run": s["id"], "conclusion": s["conclusion"], "tree": s["tree"], "jobs": jobs})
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
        ev["boot"] = {"run": b["id"], "conclusion": b["conclusion"], "tree": b["tree"], "lines": lines, "reused": reused,
                      "own_lines": own_lines}
    if short == "boot":  # the plan the release run's own rail-gate decided: its SHORT-RELEASE line, never a guess
        said = [m.group(1) for m in (re.search(r"SHORT-RELEASE (yes|no)\b", x) for x in ev["boot"].get("own_lines", [])) if m]
        ev["short"] = said[-1:] == ["yes"]
        if not said:
            problems.append("short from boot: the release run's boot log has no SHORT-RELEASE line")
    t = picked.get("ticket")
    if t:
        names = [n for n in (safe(f"ticket {t['id']}: artifacts", gh.artifacts, t["id"]) or [])
                 if n.startswith("ticket-checks-")]
        if not names:
            problems.append(f"ticket {t['id']}: no ticket-checks-* artifact")
        for n in names:
            dest = os.path.join(work, f"ticket-{t['id']}", n)
            if not safe(f"ticket {t['id']}: download {n}", gh.download, t["id"], n, dest):
                continue
            recs = ticket_records(read_tree(dest, "*.json"), problems)
            if not recs:
                problems.append(f"ticket {t['id']}: artifact {n} holds no record")
            ev["ticket"] += recs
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
    a = ap.parse_args(argv)
    if not re.fullmatch(r"[0-9a-f]{40}", a.sha):
        print("release_evidence: give the full release sha")
        return 2
    exceptions = dict(x.split("=", 1) for x in a.exception if "=" in x)
    sel = open(a.selection, encoding="utf-8").read() if a.selection else None
    ev = collect(gh or Gh(), a.sha, a.work, sel, module_classes_in(a.root) if a.root else None, a.selection_from_focused,
                 exceptions, "boot" if a.short_from_boot else a.short, {"min_units": a.min_units, "boot_max_s": a.boot_max_s})
    with open(a.out, "w", encoding="utf-8", newline="\n") as f:
        json.dump(ev, f, indent=1)
    print(f"RELEASE-EVIDENCE sha={a.sha[:9]} runs={ev['runs']} problems={len(ev['collect_problems'])}")
    for x in ev["collect_problems"]:
        print("  - " + x)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
