#!/usr/bin/env python3
"""Check record for one commit (trust pyramid #8, 2026-12-10; R1 gate evidence, 2026-12-11).

    python3 tools/ci/verify.py [sha] [--ship <review file>]   (default HEAD; base origin/main)

Worker heads also get the rail rows (tools/ci/rail_rows.py): ratchet-guard, ci-rail, diff-requires,
scenario-test (v8 V3: a new non-quest content file or module brings an integration test that ran).
They read the review's SHIP file given with --ship (write the review first, then verify, then record
it); without --ship they decide as if the SHIP file named nothing. Its sha256 goes in the record.

Run it from a clean checkout OF that sha (affected_tests.py reads the working tree).

Maps the diff to feature rows (tools/ci/features.toml + generated rows) and decides each row from CI
evidence for THIS sha, never from exit codes alone. One source for every worker head: the sha's
Batch boot push run (a dispatched run does not attach to the PR, so it never counts).
  test-mode   the mode Batch boot computed (boot log `mode=...`) equals the one recomputed here
  ci-run      the run concluded success, the row's jobs succeeded, every signal line is in their log
  junit       every test class of the row ran (>= 1 testcase) with 0 failures, in this run's XML
Per mode (worker branches):
  full        integration + quest-spawns read the run's `full / *` jobs, both signals from their log,
              and the run's junit-xml-<sha>-<run id> artifact (every integration test file ran).
  affected    selected-tests (+ quest-spawns if touched) read boot's junit-affected-<sha>-<run id>;
              no integration row (the full suite did not run, so its signals are not claimed).
  none        no test rows; the record carries mode=none and the file list.
  docs        (tools/ci/verify_modes.py) worker head whose --no-renames diff is all *.md / docs/**
              and boot did not run: the only row is `docs-only` (scope said code=false, rail-gate
              success). Scope saying code=false while the diff has code fails that row.
A sha with any integ/** push run is verified as that bundle, whatever branch was pushed last.
A short release run whose `reused` job names an early run (tools/ci/early_boot.py, 12-23) is read with that run's boot
and base jobs and their logs in place of its own skipped ones; the early run must be a push run of the same sha on early/**.
A bundle whose plan was `short` (no in-game tests, Ryan 2026-12-20) gets two rows CI can't decide: `short-release`
(tools/ci/short_release.py again, now: a red run since CI decided wins) and `ticket` (the laptop's full_run_gate.py
ticket passed for this very sha), with the bundle row; no integration row. Its run has no JUnit XML, so the bundle
row finds the constituents' scenario classes in the ticket's green focused runs on this sha or its tree (#371).
Release 3.6 (route `early`): a sha with no integ/** run but a push run on early/** is verified on that early run, when
the gate_eval installed beside the merge hook declares EARLY_ROUTE equal to verify_logic.EARLY_ROUTE (read with ast) and
the diff touches nothing under tools/ or .github/. Rows: bundle (the early run read as a short one, mode=early), short-release,
ticket, release-count and `early-run` (the early run is the gate's pick, judged on GitHub's main, its early-short mark on
that main, behind_by 0, the judge files clean); the record gets an `early` part (EARLY_FIELDS, the judge files' blob ids)
that gate_eval.early_problems reads again from GitHub itself. Otherwise the route stays shut (EARLY-ROUTE shut: why).
Bundles (integ/**, R0b) whose plan was `affected` get test-mode and selected-tests like a worker head,
with the bundle row below. The others: integration + quest-spawns read the run's `integ / *` jobs the same way, and
the `bundle` row (tools/ci/bundle_check.py, option B) requires every constituent to carry a SHIP
recorded by tools/ci/record_ship.py, recomputes its rail rows from git against that SHIP text, finds
its scenario classes in this run's XML, and needs this head's push run green (integ, boot + C1,
rail-gate) and every merge on the line clean (or its own SHIP).
Writes evidence files (~/.claude/checks/evidence/theryanct_rsmod/<sha12>/<row>.log) plus the `checks`
section of ~/.claude/checks/theryanct_rsmod/<sha>.json (check_record.write_section), which the merge
gate reads. Exit 1 when any row fails. Read-only on the repo; downloads CI artifacts only.
"""
import datetime
import fnmatch
import glob
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import tomllib
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from contextlib import redirect_stdout

REPO = "theryanct/rsmod"
LOG_WORKERS = 6  # 12-23 (C): job logs downloaded side by side; 11 serial downloads took 16.9 s on run 51461344084
BB = "batch-boot.yml"
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(os.path.expanduser("~"), ".claude", "hooks"))
import affected_tests as at  # noqa: E402
import bundle_check  # noqa: E402
import verify_modes as vm  # noqa: E402
import verify_logic as vl  # noqa: E402
import rail_rows as rr  # noqa: E402
import gh_logs  # noqa: E402
import list_keys  # noqa: E402
import short_release  # noqa: E402
import check_record  # noqa: E402
import integ_evidence  # noqa: E402
import release_evidence  # noqa: E402
import reuse_lines as rl  # noqa: E402
import judge_files  # noqa: E402

MODE_RX = re.compile(r"^mode=(full|affected|none)\b")
# The release run's own mode, as its boot job prints it: a short release (no in-game shards) as well.
RUN_MODE_RX = re.compile(r"^mode=(full|affected|none|short)\b")
FULL_JOB = vl.FULL_JOB


def sh(*a, check=True):
    r = subprocess.run(a, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"{' '.join(a[:4])}: {r.stderr.strip()[:300]}")
    return r.stdout


def soft_log(job_id):
    """A job's log, '' when it can't be read: as the check=False reads before (12-24), the readers then find no line
    and judge red."""
    try:
        return read_log(REPO, job_id)
    except gh_logs.GhLogError:
        return ""


read_log = gh_logs.job_log  # the fixtures put their fake here


def latest_run(sha, workflow, event=None):
    args = ["gh", "run", "list", "-R", REPO, "--commit", sha, "--workflow", workflow, "-L", "1",
            "--json", "databaseId,conclusion,status,event,headBranch"]
    if event:
        args += ["--event", event]
    runs = json.loads(sh(*args) or "[]")
    return runs[0] if runs else None


def push_runs(sha, workflow=BB, limit=100):
    """The sha's push runs of `workflow`, newest first (Q5: the strictest mode across them)."""
    out = sh("gh", "run", "list", "-R", REPO, "--commit", sha, "--workflow", workflow, "--event", "push",
             "-L", str(limit), "--json", "databaseId,conclusion,status,event,headBranch")
    return json.loads(out or "[]")


def tree_of(sha):
    """A commit's tree, from GitHub."""
    return json.loads(sh("gh", "api", f"repos/{REPO}/git/commits/{sha}"))["tree"]["sha"]


class Run:
    """One workflow run: its jobs and its log, parsed as (job, text) with the timestamp cut. A run that reused an early
    run's boot and base (job `reused`) answers with those jobs and their log lines in place of its own skipped ones."""

    def __init__(self, info):
        self.info, self.id = info, info["databaseId"]
        self._jobs = self._log = self._raw = None
        self._early = False
        self._reuse = False  # False: not asked yet; None: nothing reused

    def early(self):
        """The early run this run's `reused` job names, a push run of the same commit on early/**; None when it reused none."""
        if self._early is False:
            self._early = None
            rid = vl.reused_from(self.own_log())
            if rid is not None:
                mine = json.loads(sh("gh", "run", "view", str(self.id), "-R", REPO, "--json", "headSha"))["headSha"]
                info = json.loads(sh("gh", "run", "view", str(rid), "-R", REPO, "--json",
                                     "databaseId,conclusion,status,event,headBranch,headSha"))
                if info.get("headSha") != mine or info.get("event") != "push" or not str(info.get("headBranch")).startswith("early/"):
                    raise RuntimeError(f"run {self.id} reused run {rid}, which is not an early run of {mine[:9]}")
                self._early = Run(info)
            tree = vl.reused_tree_from(self.own_log()) if rid is None else None
            if tree is not None:
                # Main reused the release run of its very tree (tree_reuse.py, 12-23): a push run on integ/** whose
                # commit has this commit's tree, and the sha it printed is that run's. Anything else is red, never a pass.
                tid, tsha = tree
                mine = json.loads(sh("gh", "run", "view", str(self.id), "-R", REPO, "--json", "headSha"))["headSha"]
                info = json.loads(sh("gh", "run", "view", str(tid), "-R", REPO, "--json",
                                     "databaseId,conclusion,status,event,headBranch,headSha"))
                if (info.get("headSha") != tsha or info.get("event") != "push"
                        or not str(info.get("headBranch")).startswith("integ/") or tree_of(tsha) != tree_of(mine)):
                    raise RuntimeError(f"run {self.id} reused run {tid}, which is not a release run of {mine[:9]}'s tree")
                self._early = Run(info)
        return self._early

    def jobs(self):
        e = self.early()
        jobs = vl.with_reused(self.own_jobs(), e.jobs() if e else None)
        state = self.reuse(jobs)
        if state is None:
            return jobs
        ok, _, twins, _ = state
        # (E) 12-24: a check skipped because a twin on this tree proved it reads as success, but only when every
        # REUSED line passed reuse_lines.check; otherwise the skipped jobs stay skipped and the reused-checks row is red.
        return rl.as_success(jobs, twins) if ok else jobs

    def reuse(self, jobs=None):
        """reuse_lines.check on this run, or None when it has no REUSED-*/REUSE-TWIN line and skipped none of the
        checks a twin may stand for. -> (ok, problems, twins, said)."""
        if self._reuse is False:
            if jobs is None:
                e = self.early()
                jobs = vl.with_reused(self.own_jobs(), e.jobs() if e else None)
            own = [n for n, c in jobs if c == "skipped"]
            docs = any(j == "scope" and t.startswith("SCOPE code=false") for j, t in self.own_log())  # nothing ran
            said = rl.lines_of(self.own_log())
            # Only this run's own job boot can stand its steps down; a skipped (or reused) boot has no steps to read.
            boot_ran = any(n == rl.BOOT_JOB and c != "skipped" for n, c in self.own_jobs())
            boot_skips = boot_ran and any(s.get("conclusion") == "skipped" for j in self.raw_jobs()
                                          if j.get("name") == rl.BOOT_JOB for s in j.get("steps") or [])
            info = boot = None
            if said or boot_skips:
                info, boot = self.boot_for_reuse()
            if docs and not said:
                self._reuse = None
            elif not said and not any(k[0] in own for k in rl.KINDS.values()) and not rl.boot_stood_down(boot):
                self._reuse = None  # nothing claimed, no check skipped, job boot ran its static steps
            else:
                if info is None:
                    info, boot = self.boot_for_reuse()
                msg = sh("git", "log", "-1", "--format=%B", info["head_sha"], check=False)
                real = any(x.startswith("Real-Run:") for x in msg.splitlines())
                look = rl.gh_lookup(lambda p: json.loads(sh("gh", "api", f"repos/{REPO}/{p}")),
                                    lambda j: soft_log(j) or None)
                self._reuse = rl.check(self.own_log(), jobs, (info.get("head_commit") or {}).get("tree_id"), real, look,
                                       boot=boot)
        return self._reuse

    def boot_for_reuse(self):
        """(run info, boot for reuse_lines.check). BOOTSTATIC (contract 2, 2b): job boot's steps against the head's own
        boot_checks.txt, the source asked again for main's list (the head's first parent) UNION the head's. A list that
        can't be read is empty, and an empty list is red, never a pass."""
        info = json.loads(sh("gh", "api", f"repos/{REPO}/actions/runs/{self.id}"))
        head = info["head_sha"]
        listed = rl.step_names(sh("git", "show", f"{head}:{rl.BOOT_CHECKS}", check=False))
        main_list = rl.step_names(sh("git", "show", f"{head}^1:{rl.BOOT_CHECKS}", check=False))
        return info, rl.boot_of(self.raw_jobs(), listed, rl.union_of(main_list, listed))

    def log(self):
        e = self.early()
        return vl.with_reused_log(self.own_log(), e.log() if e else None)

    @property
    def done(self):
        return self.info["status"] == "completed"

    def raw_jobs(self):
        # One job list per run, shared by own_jobs and own_log (12-23 (C): it was fetched twice).
        if self._raw is None:
            self._raw = json.loads(sh("gh", "run", "view", str(self.id), "-R", REPO, "--json", "jobs"))["jobs"]
        return self._raw

    def own_jobs(self):
        if self._jobs is None:
            self._jobs = [(j["name"], j["conclusion"]) for j in self.raw_jobs()]
        return self._jobs

    def own_log(self):
        # Per job (latest attempt's job list): `gh run view --log` fails outright on a rerun run
        # ("log not found" for a job carried over from attempt 1), and rerun is the remedy for a bump.
        # 12-23 (C): the job logs download side by side (LOG_WORKERS), kept in the job list's order; the same reads.
        if self._log is None:
            want = [j for j in self.raw_jobs() if j["conclusion"] != "skipped"]
            with ThreadPoolExecutor(max_workers=LOG_WORKERS) as ex:
                texts = list(ex.map(lambda j: soft_log(j["databaseId"]), want))
            log = []
            for j, text in zip(want, texts):
                for line in text.splitlines():
                    line = line.lstrip("﻿")
                    log.append((j["name"], line.split("Z ", 1)[1] if "Z " in line[:40] else line))
            self._log = log
        return self._log

    def mode(self):
        hits = [m.group(1) for j, t in self.own_log() if j in ("boot", "reused") for m in [RUN_MODE_RX.match(t)] if m]
        return hits[-1] if hits else None

    def signals(self, signals, job=None):
        found = {s: next((t for j, t in self.log() if (job is None or j.startswith(job)) and vm.signal_hit(s, t)), None)
                 for s in signals}
        if job == rl.BOOT_JOB and any(v is None for v in found.values()) and self.mode() == "short":
            # A short release's boot steps stood down on a BOOTSTATIC twin: their signal lines are in the twin's log.
            state = self.reuse()
            twin = (state[2] or {}).get("BOOTSTATIC") if state and state[0] is True else None
            log = Run({"databaseId": int(twin["run"]), "status": "completed"}).own_log() if twin else None
            found = vl.short_twin_signals(found, "short", state, log, vm.signal_hit,
                                          [(j, t) for j, t in self.log() if j == rl.BOOT_JOB])
        return found

    def xml(self, names, tmp):
        """First artifact of `names` that downloads with >= 1 TEST-*.xml -> (dir, name)."""
        for n in names:
            # Short dir names: module-path XML under a long one passes Windows' 260-char limit.
            d = os.path.join(tmp, f"x{abs(hash((self.id, n))) % 10**6}")
            if not os.path.isdir(d):
                sh("gh", "run", "download", str(self.id), "-R", REPO, "-n", n, "-D", d, check=False)
            if glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
                return d, n
        return None, None


class Blobs:
    """Files at one revision through one `git cat-file --batch` process (the gate walk reads ~100)."""

    def __init__(self, rev):
        self.rev = rev
        # -z: raw paths (no C-quoting of non-ASCII, quotes, tabs), the same form the -z diffs give.
        self.tree = [p for p in sh("git", "ls-tree", "-r", "-z", "--name-only", rev).split("\0") if p]
        self.p = subprocess.Popen(["git", "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def read(self, path):
        self.p.stdin.write(f"{self.rev}:{path}\n".encode())
        self.p.stdin.flush()
        head = self.p.stdout.readline().split()
        if len(head) < 3 or head[1] != b"blob":
            return None
        data = self.p.stdout.read(int(head[2]))
        self.p.stdout.read(1)
        return data.decode("utf-8", errors="replace")

    def close(self):
        self.p.stdin.close()
        self.p.wait()


def rail_inputs(base, sha, run, ship_text):
    """Everything the three rail rows decide on, plus evidence lines."""
    ship = rr.parse_ship(ship_text)
    # --text: a .gitattributes `binary` / `-diff` line must not turn list growth into "-" (+0).
    counts = rr.numstat_z(git_diff("--numstat", "-z", "--text", "--no-renames", base, sha))
    guarded = sorted(p for p, n in counts.items() if rr.rows_read(p) and n > 0)
    # The rows themselves, so ratchet-guard can ask that the SHIP names each one (a changed row is a new one). Each
    # list read has its entry, [] when it gained comments or blanks only: a missing entry means "rows not read".
    rows = {p: [] for p in guarded}
    if guarded:
        rows.update(list_keys.added_rows(git_diff_raw("-U0", "--text", "--no-renames", "--no-color", "--src-prefix=a/", "--dst-prefix=b/", base, sha, "--", *guarded)))
    added = rr.AddedLines(counts, rows)
    head_features = sh("git", "show", f"{sha}:{rr.FEATURES}", check=False)
    base_features = sh("git", "show", f"{base}:{rr.FEATURES}", check=False)
    features_added = rr.table_growth(base_features, head_features)
    exempt_added = rr.exemption_growth(sh("git", "show", f"{base}:{rr.RATCHET}", check=False),
                                       sh("git", "show", f"{sha}:{rr.RATCHET}", check=False))
    gates, unhandled, head_texts, head_gates = set(), [], {}, set()
    for rev in (base, sha):
        b = Blobs(rev)
        try:
            g, u = rr.gate_set(b.tree, b.read)
            if rev == sha:  # head files that could still call a deleted gate
                head_gates = set(g)
                head_texts = {p: b.read(p) or "" for p in sorted(g) if p.startswith(".github/") or p.endswith(rr.CODE_EXT)}
                head_texts.update({p: b.read(p) or "" for p in b.tree if p.startswith(".github/")})
        finally:
            b.close()
        gates |= g
        unhandled += [f"{rev[:9]}: {x}" for x in u]
    cfg = tomllib.loads(head_features)
    gmap, fixtures = cfg.get("gates", {}), cfg.get("fixtures", {})
    try:
        base_gmap = tomllib.loads(base_features or "").get("gates", {})
    except tomllib.TOMLDecodeError:
        base_gmap = {}
    found = {s: v is not None for s, v in run.signals(sorted(set(fixtures.values())), "boot").items()}
    messages = sh("git", "log", "--format=%B%x00", f"{base}..{sha}").split("\0")
    kept = names("--no-renames", "--diff-filter=d", base, sha)
    deleted = set(names("--no-renames", "--diff-filter=D", base, sha))
    added_paths = names("--no-renames", "--diff-filter=A", base, sha)  # a rename into src/main is an add
    renames = rr.renames_z(git_diff("--name-status", "-z", "-M", "--diff-filter=R", base, sha))
    dels = {"deleted": deleted, "renames": renames, "base_gmap": base_gmap, "deletes": rr.ship_deletes(ship_text),
            "invoked": {p: rr.still_invoked(p, head_texts) for p in deleted},
            "invoked_path": {p: rr.still_invoked(p, head_texts, by_name=False) for p in renames},
            "head_gates": head_gates}
    return dict(ship=ship, added=added, features_added=features_added, exempt_added=exempt_added, gates=gates, unhandled=unhandled,
                gmap=gmap, fixtures=fixtures, found=found, messages=messages, kept=kept, dels=dels,
                added_paths=added_paths)


def git_diff(*args):
    """git diff with unquoted paths: under core.quotePath a non-ASCII path comes back as "tools/\\303..",
    which fails every startswith("tools/") / (".github/") test (review #293 r2 item 12). Listing callers
    also pass -z, which drops quoting for `"`, `\\`, tab and newline too (review #295 item 6)."""
    return sh("git", "-c", "core.quotePath=false", "diff", *args)


def git_diff_raw(*args):
    """git_diff as git wrote it: bytes decoded, no newline translation (a lone carriage return stays one: list_keys)."""
    r = subprocess.run(["git", "-c", "core.quotePath=false", "diff", *args], capture_output=True)
    if r.returncode != 0:
        raise RuntimeError(f"git diff: {r.stderr.decode('utf-8', 'replace').strip()[:300]}")
    return r.stdout.decode("utf-8", "replace")


def names(*args):
    return [p for p in git_diff("--name-only", "-z", *args).split("\0") if p]


PKG_LINE = re.compile(r"^\s*package\s+([\w.]+)", re.M)


def xml_counts(d, qualified=False):
    """{class: (tests that ran, failures+errors)}; qualified=True keys on the full name (scenario-test).
    JUnit's `tests` also counts the switched-off ones."""
    counts = {}
    for p in glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
        try:
            s = ET.parse(p).getroot()
        except ET.ParseError:
            continue
        cls = s.get("name", "") if qualified else s.get("name", "").split(".")[-1]
        t, f = counts.get(cls, (0, 0))
        counts[cls] = (t + int(s.get("tests", 0)) - int(s.get("skipped", 0)), f + int(s.get("failures", 0)) + int(s.get("errors", 0)))
    return counts


def focused_counts(run_ids, tmp):
    """The JUnit counts of green focused runs together (a twin run with the same files has its own sha in the name).
    -> ({class: (ran, red)}, [artifact names])."""
    counts, names = {}, []
    for rid in run_ids:
        info = json.loads(sh("gh", "run", "view", str(rid), "-R", REPO, "--json",
                             "databaseId,status,conclusion,headSha,attempt"))
        if info.get("conclusion") != "success":
            continue
        want = vl.focused_artifact(info["headSha"], info.get("attempt"))  # its own attempt's XML (W3, #371)
        d, an = Run(info).xml([want], tmp) if want else (None, None)
        if d:
            names.append(an)
            for c, (t, r) in xml_counts(d).items():
                t0, r0 = counts.get(c, (0, 0))
                counts[c] = (t0 + t, r0 + r)
    return counts, names


def full_suite(run, sha, signals, tmp, prefix=FULL_JOB):
    """I/O for verify_logic.suite: the prefix jobs' signals, the junit-xml artifact, integ_evidence."""
    found = run.signals(signals, prefix)
    d, name = run.xml([f"junit-xml-{sha}-{run.id}"], tmp)
    counts, ev_rc, summary = {}, 0, []
    if d:
        counts = xml_counts(d)
        buf = io.StringIO()
        with redirect_stdout(buf):
            ev_rc = integ_evidence.main([d, "--out", os.path.join(tmp, "evidence.tsv")])
        summary = [l for l in buf.getvalue().splitlines() if l.startswith("integ-evidence:") or "MISSING" in l or "EMPTY" in l]
    ok, lines, detail = vl.suite(run.id, run.info["event"], run.info["conclusion"], prefix, run.jobs(),
                                 found, name if d else None, counts, ev_rc, summary)
    return ok, lines, detail, d, name


def constituent_rail(item, ship_text, run, base, head):
    """bundle_check (ii)+(iii) for one constituent: git inputs for base..head, what the item's merge
    added to the bundle line (base = the merge's first parent, head = the merge; see
    bundle_check.check), with ci-rail's fixture signals from the bundle run's boot log, decided by
    rail_rows.constituent_rows against the item's SHIP text. -> (problems, classes)."""
    rail = rail_inputs(base, head, run, ship_text)
    paths_nr = sorted(names("--no-renames", base, head))
    pkgs = {}
    for t in rail["kept"]:
        if "/src/integration/kotlin/" in t and t.endswith(".kt"):
            pm = PKG_LINE.search(sh("git", "show", f"{head}:{t}", check=False) or "")
            if pm:
                pkgs[t] = pm.group(1)
    return rr.constituent_rows(rail, paths_nr, pkgs)


def ticket_record(sha):
    """The laptop's ticket for exactly this sha (full_run_gate.py ticket), or None."""
    tp = os.path.join(os.path.expanduser("~"), ".claude", "checks", "full-run-gate", "tickets", sha + ".json")
    return json.load(open(tp, encoding="utf-8")) if os.path.exists(tp) else None


def short_scenario_counts(sha, tmp):
    """A short release ran no in-game tests, so its run has no JUnit XML: its constituents' scenario classes come
    from the passed ticket's focused runs (verify_logic.short_focused decides which count; #371).
    -> ({qualified class: (ran, red)} or None, lines). None makes the bundle row fail as before."""
    rec = ticket_record(sha)
    runs = {}
    for x in (rec or {}).get("focused") or []:
        if not str(x).isdigit():
            continue  # short_focused names the bad entry and fails the row
        i = int(x)
        out = sh("gh", "run", "view", str(i), "-R", REPO, "--json", "databaseId,status,conclusion,headSha,attempt",
                 check=False)
        try:
            info = json.loads(out)
        except json.JSONDecodeError:
            continue
        info["tree"] = sh("git", "rev-parse", "--verify", "-q", info["headSha"] + "^{tree}", check=False).strip()
        runs[i] = info
    sha_tree = sh("git", "rev-parse", "--verify", "-q", sha + "^{tree}", check=False).strip()
    ids, lines = vl.short_focused(rec, sha, sha_tree, runs)
    lines = ["short release: scenario classes from the ticket's focused runs"] + lines
    if ids is None:
        return None, lines
    results = []
    for i in ids:
        info = runs[i]
        want = vl.focused_artifact(info["headSha"], info.get("attempt"))  # its own attempt's XML, not attempt 1's
        d, an = Run(info).xml([want], tmp) if want else (None, None)
        results.append((i, an if d else None, xml_counts(d, qualified=True) if d else {}))
    counts, more = vl.merge_focused(results)
    return counts, lines + more


# 3.6 writer: the gate_eval the owner installed beside the merge hook; verify writes the early route only for its version.
GATE_EVAL = os.path.join(os.path.expanduser("~"), ".claude", "hooks", "gate_eval.py")


def installed_early_version(path=GATE_EVAL):
    """EARLY_ROUTE of the installed gate_eval.py, read with ast (never imported); None: none installed, or unreadable."""
    try:
        with open(path, encoding="utf-8") as f:
            return vl.early_version(f.read())
    except (OSError, UnicodeDecodeError):
        return None


def gh_json(path):
    return json.loads(sh("gh", "api", path))


def early_facts_here(sha, run_id, api=gh_json):
    """What the `early-run` row decides on, read from GitHub now as the gate reads it: GitHub's main, the early run the
    gate would pick (early_boot.decide on every push run of the sha on early/**), how many there are (the gate reads at most
    EARLY_MAX_RUNS), the main that run was judged on, its short mark for this main from rail-gate's newest attempt, and how
    many of main's commits the sha lacks. A list GitHub cut short (total_count above what it gave), or any failed read:
    {"error": why}, and the row fails (3.6 review (3))."""
    import early_boot  # noqa: PLC0415 (only the early route reads it)
    try:
        main = api(f"repos/{REPO}/branches/main")["commit"]["sha"]
        runs = early_boot.runs_of(sha, api)
        pick, why = early_boot.decide(runs, main)
        arts = api(f"repos/{REPO}/actions/runs/{run_id}/artifacts?per_page=100")
        js = api(f"repos/{REPO}/actions/runs/{run_id}/jobs?filter=latest&per_page=100")
        for what, got in (("artifacts", arts), ("jobs", js)):
            if got.get("total_count", 0) > len(got.get(what, [])):
                raise RuntimeError(f"over {len(got.get(what, []))} {what} of run {run_id}: not all read")
        behind = api(f"repos/{REPO}/compare/{main}...{sha}").get("behind_by")
        mine = next((r for r in runs if r["id"] == run_id), {})
        names = [a["name"] for a in arts.get("artifacts", [])]
        short = vl.early_short_mark(names, sha, main, vl.rail_attempt(js.get("jobs", [])))
    except (RuntimeError, ValueError, KeyError, TypeError, AttributeError) as e:
        return {"error": f"{type(e).__name__}: {e}"}
    return {"main": main, "pick": pick, "why": why, "early_main": mine.get("main"), "count": len(runs),
            "short": short, "behind": behind}


def early_run_row(sha, run_id, branch, read):
    """The `early-run` row (3.6 writer), its reads passed in so each of its lines has cases (3.6 review: verify.main()'s
    early lines had none). read() -> (judge files not clean, judge blobs, early_facts_here's facts, the ticket record).
    -> (ok, detail, lines, the record's `early` part or None). A read that fails or facts with an error: a failed row,
    no part; judge files not clean: a failed row (the part is still made, as the gate refuses it anyway)."""
    try:
        unclean, blobs, ef, ticket = read()
    except (RuntimeError, ValueError, KeyError, OSError) as e:
        return False, f"the early facts could not be read: {e}", [str(e)], None
    if not isinstance(ef, dict) or "error" in ef:
        err = ef.get("error") if isinstance(ef, dict) else f"no facts ({type(ef).__name__})"
        return False, f"the early facts could not be read: {err}", [str(err)], None
    ok, detail = vl.early_row(run_id, ef.get("pick"), ef.get("why"), ef.get("early_main"), ef.get("main"),
                              ef.get("short"), ef.get("behind"), ef.get("count"))
    if unclean:
        ok, detail = False, "judge files not clean in this checkout: " + ", ".join(unclean[:5])
    rec = vl.early_record(sha, ef.get("main"), run_id, ef.get("early_main"), ticket, blobs, vl.EARLY_ROUTE)
    lines = [f"early run {run_id} branch={branch}", f"facts: {json.dumps(ef, sort_keys=True)}",
             f"judge blobs: {len(blobs)} files"]
    return ok, detail, lines, rec


def early_recompute_row(local_mode, rc):
    """The `recompute` row (3.6 review (1)): -> (ok, detail, lines); affected_tests.py failing here fails the route."""
    ok, detail = vl.early_recompute(local_mode)
    return ok, detail, [f"recomputed mode={local_mode} (affected_tests.py rc={rc})"]


def choose_route(runs, paths_nr, gate_version):
    """The route-opening glue (3.6 review (5)): -> (info, bundle_sha, early_shut, said). info: the run the record stands
    on; early_shut: None when the early route is open, else why not; said: the line to print, or None. An integ/** run
    always wins; the early route opens only with an early/** run, the installed gate's version and an open diff."""
    info, bundle_sha = vm.pick_run(runs)
    early_info = None if bundle_sha else vm.pick_early(runs)
    early_shut = vm.early_open(paths_nr, gate_version, vl.EARLY_ROUTE) if early_info else "no early run"
    if early_info and early_shut is None:
        return early_info, bundle_sha, None, None
    return info, bundle_sha, early_shut, (f"EARLY-ROUTE shut: {early_shut}" if early_info else None)


def round_row(sha, quests):
    """The `round` row (12-28): the focused, ticket-checks and strict runs on this sha's TREE (the sha itself, or an item
    commit with the same files, as the ticket and release-count take them), created in the last COUNT_LOOKBACK_H hours,
    read from GitHub now with the conclusions of each run's earlier attempts; judged by verify_logic.round_done."""
    runs, tree = [], tree_of(sha)
    since = (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(hours=vl.COUNT_LOOKBACK_H)).strftime(
        "%Y-%m-%dT%H:%M:%SZ")
    if not tree:
        return False, [], f"no tree for {sha[:9]}"
    for wf in vl.ROUND_WORKFLOWS:
        pages = json.loads(sh("gh", "api", "--paginate", "--slurp",
                              f"repos/{REPO}/actions/workflows/{wf}/runs?per_page=100&created=%3E%3D{since}"))
        for r in (r for page in pages for r in page["workflow_runs"]
                  if (r.get("head_commit") or {}).get("tree_id") == tree and r.get("head_branch") != "main"):
            earlier = []
            for a in range(1, int(r.get("run_attempt") or 1)):
                earlier.append(json.loads(sh("gh", "api", f"repos/{REPO}/actions/runs/{r['id']}/attempts/{a}")).get("conclusion"))
            runs.append({"workflow": wf, "id": r["id"], "status": r.get("status"), "conclusion": r.get("conclusion"),
                         "created_at": r.get("created_at"), "updated_at": r.get("updated_at"), "earlier": earlier})
    ok, detail = vl.round_done(sha, runs, quests)
    return ok, [f"{x['workflow']} {x['id']} {x['status']}/{x['conclusion']} earlier={x['earlier']}" for x in runs], detail


def release_count_row(sha):
    """The release-count status of sha, the runs it counts and the run that posted it, read from GitHub now."""
    statuses = json.loads(sh("gh", "api", "--paginate", "--slurp", f"repos/{REPO}/commits/{sha}/statuses?per_page=100"))
    statuses = [s for page in statuses for s in page]
    mine = vl.count_statuses(statuses)  # the same order release_count reads, so the target is the one it judges
    target, runs = None, []
    m = mine and re.search(r"/actions/runs/(\d+)$", mine[-1].get("target_url") or "")
    if m:
        t = json.loads(sh("gh", "api", f"repos/{REPO}/actions/runs/{m.group(1)}"))
        target = {k: t.get(k) for k in ("path", "event", "head_branch", "status", "conclusion", "run_started_at",
                                        "updated_at")}
        target["log"] = "\n".join(x for _, x in Run({"databaseId": int(m.group(1)), "status": t.get("status")}).own_log())
    if mine:
        # The runs the count reads are matched by TREE (release_evidence.py), not sha: the focused and strict runs are
        # often on the item's tip with R's tree. Every run of each counted workflow created from COUNT_LOOKBACK_H before
        # the count on (a run started earlier ended long before it); main's own push run is not a release run.
        at = datetime.datetime.strptime(mine[-1]["created_at"], "%Y-%m-%dT%H:%M:%SZ")
        since = (at - datetime.timedelta(hours=vl.COUNT_LOOKBACK_H)).strftime("%Y-%m-%dT%H:%M:%SZ")
        tree = tree_of(sha)
        for wf in release_evidence.WORKFLOWS.values():
            pages = json.loads(sh("gh", "api", "--paginate", "--slurp",
                                  f"repos/{REPO}/actions/workflows/{wf}/runs?per_page=100&created=%3E%3D{since}"))
            runs += [{"id": r["id"], "name": r["name"], "status": r["status"], "updated_at": r["updated_at"]}
                     for page in pages for r in page["workflow_runs"]
                     if (r.get("head_commit") or {}).get("tree_id") == tree and r.get("head_branch") != "main"]
    return vl.release_count(sha, statuses, runs, target)


def bundle_boot(run):
    """The boot lines bundle_check reads. A run that reused an early run has that run's boot lines, whose `mode=early`
    is not this run's plan: the release run's own `mode=` line (job `reused`) goes after them, and the last one counts."""
    boot = [t for j, t in run.log() if j == "boot"]
    if run.early():
        boot += [t for j, t in run.own_log() if j == "reused" and t.startswith("mode=")]
    return boot


def bundle_row(root, sha, run, tmp, early=False):
    """The `bundle` row: bundle_check.check with this head's run, its JUnit XML (a short release: the ticket's
    focused runs' XML) and the rail. early (3.6 writer): the run is the release's early/** run, read as a short one."""
    if run is None:
        return bundle_check.check(root, sha, lambda s: check_record.load(REPO, s), run=None,
                                  rail=None, counts=None, early=early)
    boot = bundle_boot(run) if run.done else []
    mode = ("early" if early else run.mode()) if run.done else None
    pre = []
    if run.done and vl.bundle_counts_source(mode) == "focused":
        counts, pre = short_scenario_counts(sha, tmp)
    else:
        wanted = f"junit-affected-{sha}-{run.id}" if mode == "affected" else f"junit-xml-{sha}-{run.id}"
        d, _ = run.xml([wanted], tmp) if run.done else (None, None)
        counts = xml_counts(d, qualified=True) if d else None
    ok, lines, detail = bundle_check.check(root, sha, lambda s: check_record.load(REPO, s),
                                           run=(run.info, run.jobs() if run.done else [], boot),
                                           rail=lambda i, t, b, h: constituent_rail(i, t, run, b, h), counts=counts,
                                           early=early)
    return ok, pre + lines, detail


def main(argv):
    ship_file = None
    if "--ship" in argv:  # the review's SHIP file: ratchet-guard / ci-rail / no-test reasons
        i = argv.index("--ship")
        if i + 1 >= len(argv):
            print("verify.py: --ship needs a file")
            return 2
        ship_file = os.path.abspath(argv[i + 1])
        argv = argv[:i] + argv[i + 2:]
    ship_bytes = open(ship_file, "rb").read() if ship_file else b""
    ship_text = ship_bytes.decode("utf-8-sig", errors="replace")  # a BOM must not hide the first key
    root = sh("git", "rev-parse", "--show-toplevel").strip()
    os.chdir(root)
    sha = sh("git", "rev-parse", argv[0] if argv else "HEAD").strip()
    if sha != sh("git", "rev-parse", "HEAD").strip() or sh("git", "status", "--porcelain", "--untracked-files=no").strip():
        print(f"verify.py: check out {sha[:9]} cleanly first (the mode is recomputed from the working tree)")
        return 2
    base = sh("git", "merge-base", "origin/main", sha).strip()
    # Two lists: `paths` (renames detected) is what the merge hook compares with `gh pr diff
    # --name-only`, which lists only a renamed file's new path (probe PR #284). Classification uses
    # `paths_nr` (--no-renames: a file moved into docs/ still counts as a code change).
    paths = sorted(names("-M", base, sha))
    paths_nr = sorted(names("--no-renames", base, sha))
    fmap = tomllib.load(open(os.path.join(HERE, "features.toml"), "rb"))["feature"]
    rows = {n: dict(f) for n, f in fmap.items() if any(fnmatch.fnmatch(p, g) for p in paths_nr for g in f["paths"])}
    # Same selection Batch boot runs (one map): narrowed QuestList/spawn changes, closure and name-hit
    # classes. mode=full selects nothing here: the integration row (the whole suite) covers it.
    if os.path.exists(at.OUT):  # an older list must not stand in for this one
        os.remove(at.OUT)
    sel = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base], capture_output=True, text=True)
    m = MODE_RX.match((sel.stdout.splitlines() or [""])[0])
    local_mode = vl.recomputed(sel.returncode, m and m.group(1), os.path.exists(at.OUT))
    tests = set()
    if local_mode == "affected" and os.path.exists(at.OUT):
        for line in open(at.OUT, encoding="utf-8"):
            parts = line.split()
            tests.update(parts[k + 1].strip("*").split(".")[-1] for k, w in enumerate(parts[:-1]) if w == "--tests")
    if tests:
        rows["selected-tests"] = {"check": "junit", "tests": sorted(tests)}

    # 3.6 writer: no integ/** run, an early/** run, and the installed gate_eval reads this record format: the early run
    # stands for the release (route "early"). Anything else is judged as before; the line says why the route stayed shut.
    info, bundle_sha, early_shut, said = choose_route(push_runs(sha), paths_nr, installed_early_version())
    if said:
        print(said)
    run = Run(info) if info else None
    branch = info["headBranch"] if info else ""
    ci_mode = run.mode() if run and run.done else None
    jobs = dict(run.jobs()) if run and run.done else {}
    scope_said_docs = bool(run and run.done and any(
        j == "scope" and t.startswith("SCOPE code=false") for j, t in run.log()))
    route = vm.plan(branch, bundle_sha, paths_nr, boot_ran=jobs.get("boot") not in (None, "skipped"),
                    scope_said_docs=scope_said_docs, early=early_shut is None)
    early_rec = None
    mode, suite, rows = vl.plan_rows(rows, fmap, route, branch, ci_mode, local_mode, vm.row_signals)
    if run and run.done and run.reuse() is not None:  # (E) 12-24: a check the run skipped stands on a named twin
        rows["reused-checks"] = {"check": "reused-checks"}

    evdir = os.path.join(os.path.expanduser("~"), ".claude", "checks", "evidence", REPO.replace("/", "_"), sha[:12])
    os.makedirs(evdir, exist_ok=True)
    tmp = tempfile.mkdtemp(prefix="v-")
    results, full_cache, rail = [], None, None
    try:
        for name, f in rows.items():
            t0, ev = time.time(), os.path.join(evdir, f"{name.replace(':', '_')}.log")
            lines, ok, detail = [], False, ""
            gate = vl.run_gate(run and run.id, run and run.info["status"], sha)
            kind = vl.dispatch(name, f.get("check"), mode)
            if gate:
                detail = gate
            elif kind == "test-mode":
                ok, detail = vl.test_mode(ci_mode, local_mode)
                lines = [f"run {run.id} branch={branch}", f"ci mode={ci_mode}", f"recomputed mode={local_mode}",
                         f"files ({len(paths)}):"] + [f"  {p}" for p in paths]
            elif kind == "docs-only":
                ok, detail = vm.docs_row(paths_nr, run.done, run.info["conclusion"] == "success",
                                         jobs.get("scope") == "success", scope_said_docs,
                                         jobs.get("rail-gate") == "success")
                lines = [f"run {run.id} branch={branch}", f"jobs: {jobs}",
                         f"scope said code=false: {scope_said_docs}",
                         f"files ({len(paths_nr)}, --no-renames):"] + [f"  {p}" for p in paths_nr]
            elif kind == "non-empty-diff":
                ok, detail = False, f"empty diff {base[:9]}..{sha[:9]}: nothing for this record to vouch for"
                lines = [f"branch={branch} base={base} sha={sha}", "git diff --no-renames: no files"]
            elif kind in vl.RAIL_ROWS:
                rail = rail or rail_inputs(base, sha, run, ship_text)
                lines = [f"SHIP file: {ship_file or '(none given: --ship)'}", f"SHIP keys: {rail['ship']}"]
                if kind == "ratchet-guard":
                    ok, detail = rr.ratchet_guard(rail["added"], rail["ship"], rail["features_added"], rail["exempt_added"])
                    lines += [f"added {p}: +{n}" for p, n in sorted(rail["added"].items()) if rr.is_guarded(p)]
                    lines += [f"features.toml [gates]/[fixtures] new or changed entries: {rail['features_added']}"]
                elif kind == "ci-rail":
                    ok, detail = rr.ci_rail(paths_nr, rail["ship"], rail["gates"], rail["gmap"], rail["fixtures"],
                                            rail["found"], rail["unhandled"], rail["dels"])
                    lines += [f"gate set (base | head): {len(rail['gates'])} files", f"unhandled: {rail['unhandled']}",
                              f"fixture signals in boot: {rail['found']}"]
                    lines += [f"touched gate: {p}" for p in paths_nr if p in rail["gates"]]
                elif kind == "scenario-test":
                    pkgs = {}
                    for t in rail["kept"]:
                        if "/src/integration/kotlin/" in t and t.endswith(".kt"):
                            pm = PKG_LINE.search(sh("git", "show", f"{sha}:{t}", check=False) or "")
                            if pm:
                                pkgs[t] = pm.group(1)
                    ok, detail, classes = rr.scenario_test(rail["added_paths"], rail["kept"], rail["ship"], pkgs)
                    lines += [f"added non-quest content: {p}" for p in rail["added_paths"] if rr.scenario_module(p)]
                    if ok and classes:  # the scenario classes must have run in this run's JUnit XML
                        src, arg = vl.junit_source(mode, sha, run.id, run.info["conclusion"])
                        d = an = None
                        if src == "fail":
                            ok, detail = False, arg
                        elif src == "suite":
                            full_cache = full_cache or full_suite(run, sha, fmap["integration"]["signals"], tmp, suite)
                            d, an = full_cache[3:]
                        else:
                            d, an = run.xml([arg], tmp)
                        if src != "fail":
                            if not d:
                                ok, detail = False, f"no JUnit XML on run {run.id} for the scenario classes"
                            else:
                                ok, jl, detail = rr.scenario_junit(classes, xml_counts(d, qualified=True))
                                lines += [f"artifact {an}"] + jl
                else:
                    ok, detail = rr.diff_requires(rail["messages"], rail["kept"], rail["ship"])
                    lines += [f"ledger ids: {sorted({m for x in rail['messages'] for m in rr.ESC_RX.findall(x)})}"]
                    lines += [f"kept path: {p}" for p in rail["kept"] if rr.is_test_path(p)]
            elif kind == "bundle":
                ok, lines, detail = bundle_row(root, sha, run, tmp, early=route == "early")
            elif kind == "early-run":  # 3.6 writer: what the gate reads again itself, said no to here first
                ok, detail, lines, early_rec = early_run_row(
                    sha, run.id, branch, lambda: (judge_files.dirty(root), judge_files.blobs(root, "HEAD"),
                                                  early_facts_here(sha, run.id), ticket_record(sha)))
            elif kind == "recompute":  # 3.6 review (1): affected_tests.py failing here fails the early route
                ok, detail, lines = early_recompute_row(local_mode, sel.returncode)
            elif kind == "short-release":  # again at the merge: a red run since CI decided wins
                ok, lines = short_release.check(sha, "origin/main")
                detail = "short runs all green, every merge clean, daily run green" if ok else lines[0]
            elif kind == "reused-checks":
                ok, problems, twins, lines = run.reuse()
                detail = ("checks reused from green twins on this tree: " + (", ".join(
                    f"{k} run {t['run']} ({t['source']})" for k, t in sorted(twins.items())) or "none")
                          if ok else "; ".join(problems)[:600])
            elif kind == "release-count":  # (D) 12-23: the release-count status on exactly this sha, read now
                ok, lines, detail = release_count_row(sha)
            elif kind == "round":  # 12-28: the long-run release's own round, finished and green, read now
                ok, lines, detail = round_row(sha, any(p.startswith("content/quests/") for p in paths_nr))
            elif kind == "ticket":
                tp = os.path.join(os.path.expanduser("~"), ".claude", "checks", "full-run-gate", "tickets", sha + ".json")
                ok, detail = vl.ticket(json.load(open(tp, encoding="utf-8")) if os.path.exists(tp) else None, sha)
                lines = [f"ticket record: {tp}"]
            elif kind == "suite":
                full_cache = full_cache or full_suite(run, sha, f["signals"], tmp, suite)
                ok, lines, detail = full_cache[:3]
            elif kind == "ci-run":
                ok, lines, detail = vl.ci_run(run.id, run.info["event"], run.info["conclusion"],
                                              run.signals(f["signals"], f.get("job")))
            elif kind == "junit":
                tp = os.path.join(os.path.expanduser("~"), ".claude", "checks", "full-run-gate", "tickets", sha + ".json")
                src, arg = vl.junit_source(mode, sha, run.id, run.info["conclusion"],
                                           json.load(open(tp, encoding="utf-8")) if os.path.exists(tp) else None)
                d = an = None
                if src == "fail":
                    detail = arg
                elif src == "focused":
                    counts, artifacts = focused_counts(arg, tmp)
                    if counts:
                        ok, lines, detail = vl.junit(f["tests"], counts, ", ".join(artifacts))
                    else:
                        detail = f"no focused-xml artifact on the ticket's focused run(s) {arg}"
                elif src == "suite":
                    full_cache = full_cache or full_suite(run, sha, fmap["integration"]["signals"], tmp, suite)
                    d, an = full_cache[3:]
                    detail = "" if d else f"no junit-xml artifact on run {run.id}"
                else:
                    d, an = run.xml([arg], tmp)
                    detail = "" if d else f"no junit-affected artifact on run {run.id}"
                if d:
                    ok, lines, detail = vl.junit(f["tests"], xml_counts(d), an)
            else:
                detail = f"no rule decides row {name} (check={f.get('check')}, mode={mode})"
            status = "pass" if ok else "fail"
            open(ev, "w", encoding="utf-8").write("\n".join(lines + [f"status={status} {detail}"]) + "\n")
            results.append({"feature": name, "status": status, "detail": detail,
                            "evidence": [ev], "seconds": round(time.time() - t0, 1)})
            print(f"{status.upper():4} {name}: {detail}")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    section = {
        "touched": sorted(rows), "results": results, "mode": "diff", "test_mode": mode,
        "ci_mode": ci_mode, "local_mode": local_mode, "run": run and run.id, "branch": branch,
        "base": base, "paths": paths, "paths_no_renames": paths_nr, "route": route,
        "ship_file": ship_file, "ship_sha256": ship_file and hashlib.sha256(ship_bytes).hexdigest()}
    if route == "early":  # gate_eval.early_problems reads it; an early record without it is refused there
        section["early"] = early_rec
    rec = check_record.write_section(REPO, sha, "checks", section)
    print(f"mode={mode} run={run and run.id} record: {rec}")
    return 0 if all(r["status"] == "pass" for r in results) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
