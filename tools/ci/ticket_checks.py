#!/usr/bin/env python3
"""The ticket's checks on GitHub (the owner, 12-23: "its own github action ... runs first, then the regular action runs").

Runs checks of the laptop ticket (full_run_gate.py v27) unchanged, in a checkout of the commit (cwd), and writes one
result per check, with the commit sha, for the laptop to read:
  ticket-checks/<check>.json  {"check", "sha", "ok", "line", "seconds"}
The checkers are the same files as the ticket's (op_new.py, content_steps.py, copied unchanged); only the place they
run moved. ticket-checks.yml runs THIS file and the checkers from a separate checkout of main, pointed at the commit's
tree (cwd), with no build code of the commit before them. Each record carries the git blob of every checker that ran,
the merge base op_new judged against, origin/main's sha, and the run id and attempt; the laptop takes a record only
when all of them match its own, for exactly the release commit.
What stays on the laptop is reading these results on exactly the release sha. Exit 1 if any check is red.

THE TRACE (12-24, A1: a tooling release's count takes these records only when traced): on a machine with strace, each
check runs in a child of its own (`--one <check>`) under `strace` with file_trace.STRACE_ARGS (-f -y, %file,%process);
its verdict is the child's last stdout line, read here, and its trace is read (file_trace.py) as soon as it ends, before
the next check runs. The record says `trace` (whole or none) and `outside`: every path the check touched outside the
release checkout, the check's pinned CLOSURE in main's checkout (read only), the runner's system folders and git's
settings. Records are written only after every check ran, and only after the checker files are hashed a second time:
a checker file that changed while the checks ran = trace none for every record. Fails closed: no strace, an out folder a
check may write (under /tmp or the release), a symbolic link in the commit, a cut trace, a process that did not end in
the trace, or a timeout (every check of the run: they run side by side) = trace none.
WHAT THE TRACE IS, FOR THE SECURITY REVIEWER (A1 review, 12-24): a DIFFERENCE DETECTOR for honest code, not a
containment. content_steps and op_new run the release's own tools, as the same user, as the laptop's checkers do: such
a tool decides what its own check prints, so a release that means to be green can print green, here and on the laptop
alike. The trace finds a check that, honestly, depends on something only the laptop has (its home, a live checkout, the
Wiki cache, the hooks): then the laptop runs that row itself. It does NOT bound a tool that hides on purpose; NOT
BOUNDED, the same as on the laptop: connect() to a socket (/var/run/docker.sock), io_uring, fd passing, detaching or
killing strace, a process left to rewrite this job's files after its own check ended, and what differs without a file
(os.name, the environment, the CPU count, the network; the contents of /etc, /usr, /proc, /sys and the tool cache).
file_trace.py lists what an honest step could do by accident and how each is closed. The job holds a read-only token
and no secret.

  python3 -I tools/ci/ticket_checks.py <check>... [--out DIR]     checks: op_new, content_steps (also writes cache_lints)
"""
import json
import os
import re
import subprocess
import sys
import tarfile
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
CACHE_ENRICHED = os.path.join(".data", "cache", "enriched")
CONTENT_TIMEOUT = 1800


def _run(args, cwd=None, timeout=120, extra=None):
    """subprocess.run, with a timeout that kills the process group (as the ticket's own _run kills the tree)."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(extra or {})
    pr = subprocess.Popen(args, cwd=cwd, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, text=True, encoding="utf-8", errors="replace",
                          start_new_session=os.name != "nt")
    try:
        out, err = pr.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        if os.name != "nt":
            os.killpg(pr.pid, 9)
        pr.kill()
        raise
    return subprocess.CompletedProcess(args, pr.returncode, out, err)


def head_sha(root="."):
    r = _run(["git", "rev-parse", "HEAD"], cwd=root)
    return r.stdout.strip() if r.returncode == 0 else ""


def export(sha, dest, root="."):
    """The sources of exactly this sha, from git (git archive): nothing local, no links."""
    tar = os.path.join(dest, "src.tar")
    r = _run(["git", "archive", "--format=tar", "-o", tar, sha], cwd=root, timeout=180)
    if r.returncode:
        raise RuntimeError("git archive: " + r.stderr.strip()[:200])
    src = os.path.join(dest, "src")
    os.makedirs(src)
    with tarfile.open(tar) as tf:
        tf.extractall(src, filter="data")
    os.remove(tar)
    return src


def check_op_new(root="."):
    """As the ticket's check_op_new: the static scan of origin/main's merge base and of this commit; what it adds is RED."""
    import op_new
    b = _run(["git", "merge-base", "origin/main", "HEAD"], cwd=root)
    if b.returncode:
        return {"op_new": (False, "did not run: " + (b.stderr.strip() or "no common commit with main")[-200:])}
    cache = os.path.abspath(os.path.join(root, CACHE_ENRICHED))
    if not os.path.isdir(cache):
        return {"op_new": (False, f"did not run: no enriched game cache at {CACHE_ENRICHED}")}
    work = tempfile.mkdtemp(prefix="op-new-")
    try:
        return {"op_new": op_new.run(export(b.stdout.strip(), work, root), os.path.abspath(root), cache, work, _run)}
    except subprocess.TimeoutExpired as e:
        return {"op_new": (False, f"op_new timed out after {int(e.timeout or 0)} s, nothing was judged")}


# 12-24 (A1): one answer on a runner and the laptop. quest_speclint's Wiki checks (wiki_page, no_silent_talk, the
# dump.npc names) read ~/code/wiki-cache by default: absent here, so they were skipped without a word, and the run
# looked up laptop-only paths. Here they never run: WIKI_CACHE cleared, QUEST_DUMPS a path that is not there. They are
# the laptop ticket's own row (today the hook's v27c `speclint` row whenever it takes content_steps from CI; after the
# owner's install, quest_speclint.py --wiki-only when main's tools/ci/speclint_wiki_paths.txt says touched). Set by this
# caller, not in content_steps.py: that file must stay byte-identical to the ticket hook's own copy (BESIDE_SELF), or
# every content ticket loses its CI record until the install. PYTHONNOUSERSITE: no python reads a home site-packages.
NO_WIKI = {"WIKI_CACHE": "", "PYTHONNOUSERSITE": "1"}


def no_wiki():
    return dict(NO_WIKI, QUEST_DUMPS=os.path.join(tempfile.mkdtemp(prefix="ticket-nowiki-"), "no-dumps"))


def check_content_steps(root="."):
    """As the ticket's content_run: content_steps.py once in this checkout; it answers content_steps and cache_lints.
    The cache is the runner's own .data/cache/vanilla (content_steps refuses a link or an incomplete one)."""
    here = os.path.join(HERE, "content_steps.py")
    try:
        r = _run([sys.executable, "-I", here], cwd=root, timeout=CONTENT_TIMEOUT, extra=no_wiki())
        last = (r.stdout.strip().splitlines() or [""])[-1]
        d = json.loads(last) if last.startswith("{") else None
    except subprocess.TimeoutExpired:
        d, r = None, None
    if not d:
        why = ("timed out after %d s" % CONTENT_TIMEOUT) if r is None else \
            "did not run: " + (r.stderr or r.stdout).strip()[-200:]
        return {"content_steps": (False, why), "cache_lints": (False, why)}
    return {"content_steps": tuple(d["content_steps"]), "cache_lints": tuple(d["cache_lints"])}


CHECKS = {"op_new": check_op_new, "content_steps": check_content_steps}


CHECKERS = ("ticket_checks.py", "op_new.py", "content_steps.py", "file_trace.py")  # the files that judge, run from HERE
# The pinned closure of each check (12-24, A1): the only files of main's checkout (HERE) its traced run may touch; every
# other file there read = the record is no count source. The checkers import nothing else of main's: op_new imports the
# release's own tools/quest-check, content_steps the release's own tools/ci (the laptop's judge, in the release's tree).
CLOSURE = {"op_new": ("tools/ci/ticket_checks.py", "tools/ci/op_new.py"),
           "content_steps": ("tools/ci/ticket_checks.py", "tools/ci/content_steps.py")}
# What a tooling release's count compares with main before it takes a ticket-checks record (release_count, 12-24 A1):
# the workflow that ran, and every checker file. A release that changes one of them is judged by the laptop.
TRUSTED = (".github/workflows/ticket-checks.yml", *("tools/ci/" + n for n in CHECKERS))
ROWS_OF = {"op_new": ("op_new",), "content_steps": ("content_steps", "cache_lints")}  # the records one check writes
ONE = "TICKET-ONE "  # the traced child's last stdout line: its result
STRACE = "/usr/bin/strace"
QUOTED = re.compile(r'"((?:[^"\\]|\\.)*)"')
ANGLED = re.compile(r'<((?:[^>\\]|\\.)*)>')
ROW_TIMEOUT = CONTENT_TIMEOUT + 300


def closure_files(check, here=HERE):
    """Absolute paths a check's traced run may touch in main's checkout: its closure, and each file's bytecode cache."""
    top = os.path.dirname(os.path.dirname(here))
    tag = sys.implementation.cache_tag
    out = []
    for rel in CLOSURE[check]:
        p = os.path.join(top, *rel.split("/")).replace(os.sep, "/")
        d, n = p.rsplit("/", 1)
        out += [p, f"{d}/__pycache__/{n[:-3]}.{tag}.pyc", f"{d}/__pycache__"]
    return tuple(out)


def has_links(root):
    r = _run(["git", "ls-tree", "-r", "HEAD"], cwd=root)
    return r.returncode != 0 or any(x.startswith("120000 ") for x in r.stdout.splitlines())


def traced_env():
    """The traced child's two named changes (12-24 A1): no python reads a home site-packages (PYTHONNOUSERSITE), and
    a step that appends to the job summary appends to a file of its own under /tmp, not the runner's _temp folder
    (writes only: what it holds can't change a verdict; the laptop has no summary file at all)."""
    summary = os.path.join(tempfile.mkdtemp(prefix="ticket-summary-"), "step_summary.md")
    return {"PYTHONNOUSERSITE": "1", "GITHUB_STEP_SUMMARY": summary}


def traced(name, root, trace_dir, strace=STRACE, here=HERE):
    """Runs one check in a child of its own under strace -> (results {row: (ok, line)}, trace fields). The verdict is the
    child's last stdout line, read here; the trace is read right after the child ends, before any other check runs."""
    import file_trace
    me = os.path.join(here, "ticket_checks.py")
    trace = os.path.join(trace_dir, f"{name}.trace")
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    cmd = [strace, *file_trace.STRACE_ARGS, "-o", trace, sys.executable, "-I", "-B", me, "--one", name]
    t_run = time.time()
    try:
        r = _run(cmd, cwd=root, timeout=ROW_TIMEOUT, extra=traced_env())
    except subprocess.TimeoutExpired:
        why = f"timed out after {ROW_TIMEOUT} s"
        return {n: (False, why) for n in ROWS_OF[name]}, {"trace": "none", "outside": ["(timed out)"], "stop": True}
    last = (r.stdout.strip().splitlines() or [""])[-1]
    try:
        got = json.loads(last[len(ONE):]) if last.startswith(ONE) else None
        res = {n: (bool(got[n][0]), str(got[n][1])) for n in ROWS_OF[name]}
    except (ValueError, KeyError, TypeError, IndexError):
        res = {n: (False, "the traced run gave no verdict: " + (r.stderr or r.stdout).strip()[-200:]) for n in ROWS_OF[name]}
    if not os.path.isfile(trace):
        return res, {"trace": "none", "outside": ["(no trace)"]}
    t0 = time.time()
    with open(trace, encoding="utf-8", errors="replace") as f:
        text = f.read()
    path_dirs = {os.path.normpath(d) for d in env.get("PATH", "").split(os.pathsep) if d}
    whole, outside = file_trace.read_trace(text, os.path.abspath(root), [os.path.abspath(root)],
                                           os.path.expanduser("~"), path_dirs, r.returncode, closure_files(name, here))
    fields = trace_fields(text, whole, outside)
    # where a traced row's time goes (12-24): the run under strace, and the reading of its trace
    print(f"TRACE-TIME {name} run={round(t0 - t_run, 1)} s read={round(time.time() - t0, 1)} s "
          f"size={round(len(text) / 1e6)} MB lines={text.count(chr(10))}", flush=True)
    return res, fields


def trace_fields(text, whole, outside):
    """The record's trace fields. Every outside path, no cap (12-24), and for whoever reads a record that is not
    clean the first trace line of each (the call and its answer)."""
    # A note such as "(a relative path with '..': ../x)" is found by the path it names.
    key = {(o.split(": ", 1)[1][:-1] if o.startswith("(") and ": " in o else o): o for o in outside}
    seen = {}
    # Nothing to look up (a clean record): no pass over the trace at all (12-24, speed: it is the size of the trace).
    for x in (text.splitlines() if key else ()):
        if len(seen) == len(key):
            break  # every outside path has its line
        for p in QUOTED.findall(x) + ANGLED.findall(x):  # -y: an open's real path, a dirfd's folder
            o = key.get(p)
            if o is not None and o not in seen:
                seen[o] = x[:240]
    return {"trace": "whole" if whole else "none", "outside": list(outside), "outside_count": len(outside),
            "outside_lines": [seen.get(p, "") for p in outside]}


def trace_refusal(root, out, strace=STRACE):
    """Why this run's checks can't be traced (None = they can): fails closed."""
    if os.name == "nt" or not os.path.isfile(strace):
        return "(no strace on this machine)"
    o, r = os.path.abspath(out).replace(os.sep, "/"), os.path.abspath(root).replace(os.sep, "/")
    if o.startswith("/tmp/") or o == r or o.startswith(r + "/"):
        return "(the out folder is inside a place the checks may write: its trace could be changed)"
    if has_links(root):
        return "(the commit holds a symbolic link: what it points at can differ)"
    return None


def provenance(root="."):
    """What the laptop compares before it takes a result: the merge base op_new judged against, origin/main's sha
    (content_steps reads its local_check_inputs.tsv), and the git blob of each checker file that actually ran."""
    b = _run(["git", "merge-base", "origin/main", "HEAD"], cwd=root)
    m = _run(["git", "rev-parse", "origin/main"], cwd=root)
    blobs = {}
    for n in CHECKERS:
        r = _run(["git", "hash-object", os.path.join(HERE, n)], cwd=root)
        blobs["tools/ci/" + n] = r.stdout.strip() if r.returncode == 0 else ""
    def num(k):
        v = os.environ.get(k, "")
        return int(v) if v.isdigit() else None
    t = _run(["git", "rev-parse", "HEAD^{tree}"], cwd=root)
    # Which workflow file, on which ref and event, made this record (the count takes it only from ticket-checks.yml,
    # dispatched on the release's own branch, 12-24 A1).
    return {"base": b.stdout.strip() if b.returncode == 0 else "", "main": m.stdout.strip() if m.returncode == 0 else "",
            "checkers": blobs, "run": num("GITHUB_RUN_ID"), "attempt": num("GITHUB_RUN_ATTEMPT"),
            "tree": t.stdout.strip() if t.returncode == 0 else "", "workflow_ref": os.environ.get("GITHUB_WORKFLOW_REF", ""),
            "event": os.environ.get("GITHUB_EVENT_NAME", ""), "ref": os.environ.get("GITHUB_REF", ""),
            "python": sys.version.split()[0]}


def changed_checkers(before, after):
    """The checker files whose blob is not the one hashed before the checks ran (an unreadable one counts)."""
    return sorted(k for k in set(before) | set(after) if not before.get(k) or before.get(k) != after.get(k))


def write(out, sha, name, ok, line, secs, prov=None):
    os.makedirs(out, exist_ok=True)
    rec = {"check": name, "sha": sha, "ok": bool(ok), "line": str(line)[:1500], "seconds": round(secs, 1),
           **(prov or {})}
    with open(os.path.join(out, name + ".json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(rec, f)
    return rec


def run_one(name, root):
    """One check in this process; a crash is a red row of its own, never the end of the list."""
    try:
        return CHECKS[name](root)
    except Exception as e:  # noqa: BLE001
        return {name: (False, f"crashed: {type(e).__name__}: {str(e)[:300]}")}


def main(argv, root=".", trace=None):
    """trace: None = trace when this machine can (strace, Linux); False = run in this process, records say trace none."""
    if argv[:1] == ["--one"] and len(argv) == 2 and argv[1] in CHECKS:  # the traced child: its verdict, last on stdout
        res = run_one(argv[1], root)
        crash = next(iter(res.values()))
        print(ONE + json.dumps({n: list(res.get(n, crash)) for n in ROWS_OF[argv[1]]}))
        return 0
    out = "ticket-checks"
    if "--out" in argv:
        i = argv.index("--out")
        out, argv = argv[i + 1], argv[:i] + argv[i + 2:]
    if not argv or any(a not in CHECKS for a in argv):
        print(__doc__)
        return 2
    sha = head_sha(root)
    if len(sha) != 40:
        print("TICKET-CHECKS: not in a git checkout")
        return 2
    refusal = "(not traced: run in this process)" if trace is False else trace_refusal(root, out)
    trace_dir = os.path.join(out, ".trace")
    if refusal is None:
        os.makedirs(trace_dir, exist_ok=True)
    # Every check runs, also after a red one or one that crashed; all red rows are listed together at the end. The
    # records are written only after every check ran: no check runs while another's record lies on disk.
    red, prov, done = [], provenance(root), []
    if refusal is None:
        # The traced checks run side by side (12-24, speed), each in its own child under its own strace, as the laptop
        # ticket runs its rows in slots. A check that timed out may have left processes that touched the others' files:
        # then every record of the run says trace none.
        import concurrent.futures

        def one(name):
            t0 = time.time()
            res, tr = traced(name, root, trace_dir)
            return res, tr, time.time() - t0
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(argv)) as pool:
            got = dict(zip(argv, pool.map(one, argv)))
        stopped = [n for n in argv if got[n][1].pop("stop", False)]
        for name in argv:
            res, tr, secs = got[name]
            if stopped and name not in stopped:
                tr = {"trace": "none", "outside": [f"(the {', '.join(stopped)} check beside it timed out)"]}
            for n, (ok, line) in res.items():
                done.append((n, ok, line, secs, dict(prov, closure=list(CLOSURE[name]), **tr)))
    else:
        for name in argv:
            t0 = time.time()
            res, tr = run_one(name, root), {"trace": "none", "outside": [refusal]}
            secs = time.time() - t0
            for n, (ok, line) in res.items():
                done.append((n, ok, line, secs, dict(prov, closure=list(CLOSURE[name]), **tr)))
    # The checker files a second time (A1 review): one that changed while the checks ran is not main's any more, so no
    # record of this run may stand for main's checkers (each says trace none, and names the file).
    if refusal is None:
        changed = changed_checkers(prov["checkers"], provenance(root)["checkers"])
        if changed:
            note = "(a checker file changed while the checks ran: " + ", ".join(changed) + ")"
            done = [(n, ok, line, secs, dict(p, trace="none", outside=[*p.get("outside", []), note]))
                    for n, ok, line, secs, p in done]
    for n, ok, line, secs, p in done:
        rec = write(out, sha, n, ok, line, secs, p)
        print(f"TICKET-CHECK {n} {'ok' if ok else 'RED'} {rec['seconds']} s {sha[:9]} trace={rec['trace']} "
              f"outside={len(rec['outside'])}: {line}")
        for x in rec["outside"][:5]:
            print(f"  outside: {x[:200]}")
        if not ok:
            red.append(f"{n}: {str(line)[:300]}")
    if red:
        print(f"TICKET-CHECKS RED {len(red)} of the rows:")
        for r in red:
            print("  RED " + r)
    return 1 if red else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
