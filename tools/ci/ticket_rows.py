#!/usr/bin/env python3
"""Ticket rows on a runner (route A, 12-24): the laptop ticket's reading rows, run on GitHub the way the laptop runs
them, so the laptop no longer downloads the focused XML or runs them itself.

    python3 -I <main's copy>/tools/ci/ticket_rows.py run --release DIR --xml DIR --out DIR [--rows a,b,...]

WHO JUDGES: the release's OWN tools in the release's own checkout, the same commands the laptop hook runs
(full_run_gate.py check_qh / check_tool / check_part_tests / check_batch), from the same working directory. That is the
laptop's judge, byte for byte, so nothing changes in how a release is judged. Main's copy could not stand in: these
tools find the tree they judge from their own __file__, so run from main's checkout they would judge main.

WHO RECORDS: this driver, from MAIN's checkout. The hook takes a record only when the driver's blob in it is main's and
focused-integ.yml on the release is main's. Each row's verdict is the exit code and output this driver captured itself;
the records go to --out, outside the release checkout. The hook parses them with its own check functions.

WHAT A HOSTILE CHECKER COULD STILL DO (written down for the security reviewer, 12-24): a release's tool runs in the same
job, as the same user, before the records are uploaded. It could change files this driver reads later (the trace files,
the records already written) and the job's other files. That is the trust the laptop gives the same tools today, where
they run as the owner with more access. The job holds a read-only token and no secret (focused-integ.yml pins that).

THE TRACE: each row runs under `strace -f -e trace=%file,%process`. A path the row touched outside the release checkout,
the XML, the out folder and the runner's system folders (allowed()) means the laptop's run could differ (its home, its
live checkout, its Wiki cache): the record lists it and the hook runs that row on the laptop. Fails closed: no strace, no
trace file, a trace without the row's own exit line, a relative path with `..`, or fchdir = `trace: none`, laptop."""
import argparse
import hashlib
import json
import os
import platform
import posixpath
import re
import shutil
import subprocess
import sys
import time

SELF = "tools/ci/ticket_rows.py"
XML = "XML"  # the placeholder the hook writes too: the folder of the focused run's JUnit XML

# The hook's commands, argument for argument (full_run_gate.py CHECKS, check_qh, check_part_tests, check_batch). The
# hook writes qh's --out into its copy of the release; here that is the release checkout, the same place.
ROWS = {
    "qh_static": ["tools/quest-check/qh_semantic.py", "--out", "qh-static.tsv"],
    "qh_semantic": ["tools/quest-check/qh_semantic.py", "--trace", XML, "--out", "qh.tsv"],
    "stage_invisible": ["tools/ci/stage_invisible.py", XML],
    "step_invisible": ["tools/ci/step_invisible.py", XML],
    "textshots": ["tools/ci/textshots.py", XML, "--out", "textshots-out"],
    "part_tests": ["tools/ci/part_tests.py", "origin/main"],
    "batch": ["tools/ci/affected_tests.py", "origin/main"],
}
NEEDS_XML = sorted(n for n, a in ROWS.items() if XML in a)
TIMEOUT = 900
KEEP = 20000  # characters of stdout and of stderr kept per row (the hook reads the last line and named counts)

# Outside the release, a row may touch only these: the runner's own system, the same for any release.
SYSTEM = ("/usr/", "/lib/", "/lib64/", "/lib32/", "/bin/", "/sbin/", "/etc/", "/proc/", "/sys/", "/dev/", "/tmp/", "/run/",
          "/var/lib/crypto-config/", "/opt/hostedtoolcache/")
# git (the release's tools call it) reads its own settings from these; on the runner they are empty or the image's.
GIT_CONFIG = (".gitconfig", ".config/git/config", ".config/git/attributes", ".config/git/ignore")
LINE = re.compile(r'^(\d+)\s+(?:<\.\.\. )?(\w+)(?: resumed>|\()')
EXIT = re.compile(r'^(\d+)\s+\+\+\+ exited with (\d+) \+\+\+$')
FIRST_STRING = re.compile(r'"((?:[^"\\]|\\.)*)"')
STAT_LIKE = {"stat", "lstat", "newfstatat", "statx", "readlink", "readlinkat", "access", "faccessat", "faccessat2",
             "getcwd", "statfs"}


def argv(name, xml):
    return [xml if a == XML else a for a in ROWS[name]]


def allowed(path, roots, home, call):
    """Whether one path a row touched is the same on the laptop and the runner (True) or could differ (False)."""
    p = posixpath.normpath(path)
    if any(p == r or p.startswith(r + "/") for r in roots):
        return True
    if call == "chdir":  # relative paths are placed under the release: a row may move only inside it, or into /tmp
        return p.startswith("/tmp/")
    if p in ("/", "/usr", "/etc", "/tmp", "/proc", "/dev") or any(p.startswith(s) for s in SYSTEM):
        return True
    if p in {posixpath.join(home, g) for g in GIT_CONFIG} or p == "/etc/gitconfig":
        return True
    # An ancestor of a root, looked at while a path is resolved (realpath, getcwd): no content is read from it.
    if call in STAT_LIKE and any(r.startswith(p.rstrip("/") + "/") for r in roots):
        return True
    return False


def read_trace(text, cwd, roots, home, path_dirs, rc):
    """(whole, [what could differ]) from an `strace -f -o` file. Not whole: no exit line of the first process with
    the row's exit code (cut), a relative path with `..`, or an fchdir (a relative path can't be placed)."""
    lines = text.splitlines()
    if not lines:
        return False, ["(empty trace)"]
    first = lines[0].split(" ", 1)[0]
    if not any((m := EXIT.match(x)) and m.group(1) == first and int(m.group(2)) == rc for x in lines):
        return False, ["(no exit line of the row's own process with its exit code: the trace is cut)"]
    outside = set()
    for line in lines:
        m = LINE.match(line)
        if not m or " resumed>" in line[:60]:
            continue  # a resumed line repeats no path: its unfinished half held it
        call = m.group(2)
        if call == "fchdir":
            return False, ["(fchdir: relative paths can't be placed)"]
        s = FIRST_STRING.search(line[m.end():])
        if not s or not s.group(1):
            continue
        p = s.group(1)
        if call == "execve" and posixpath.dirname(p) in path_dirs and not posixpath.exists(p):
            continue  # a program looked for along PATH and not there: nothing was read or run
        if not p.startswith("/"):
            if ".." in p.split("/"):
                return False, [f"(a relative path with '..': {p[:120]})"]
            if call in ("execve", "execveat") and "/" not in p:
                continue
            p = posixpath.join(cwd, p)  # every chdir target is itself checked below, so the cwd is an allowed folder
        if not allowed(p, roots, home, call):
            outside.add(posixpath.normpath(p))
    return True, sorted(outside)


def blob(path):
    with open(path, "rb") as f:
        data = f.read()
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def git(root, *a):
    r = subprocess.run(["git", *a], cwd=root, capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else ""


def run_row(name, release, xml, out, strace, links):
    """The record of one row: what it printed, its exit code, and whether its run could differ on the laptop."""
    cmd = [sys.executable, "-I", *argv(name, xml)]
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}  # as the hook's _run
    trace = os.path.join(out, f"{name}.trace")
    t0 = time.time()
    try:
        p = subprocess.run([strace, "-f", "-e", "trace=%file,%process", "-o", trace, *cmd] if strace else cmd,
                           cwd=release, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
                           timeout=TIMEOUT, stdin=subprocess.DEVNULL)
        rc, so, se = p.returncode, p.stdout, p.stderr
    except subprocess.TimeoutExpired:
        rc, so, se = None, "", f"timed out after {TIMEOUT} s"
    secs = round(time.time() - t0, 1)
    if links:
        whole, outside = False, ["(the release holds a symbolic link: what it points at can differ)"]
    elif not strace:
        whole, outside = False, ["(no strace on this runner)"]
    elif rc is None or not os.path.isfile(trace):
        whole, outside = False, ["(no trace)"]
    else:
        with open(trace, encoding="utf-8", errors="replace") as f:
            text = f.read()
        path_dirs = {os.path.normpath(d) for d in env.get("PATH", "").split(os.pathsep) if d}
        whole, outside = read_trace(text, release, [release, xml, out], os.path.expanduser("~"), path_dirs, rc)
    return {"check": name, "cmd": ["python", "-I", *ROWS[name]], "rc": rc, "stdout": so[-KEEP:], "stderr": se[-KEEP:],
            "seconds": secs, "trace": "whole" if whole else "none", "outside": outside[:50]}


def main(args):
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["run"])
    ap.add_argument("--release", required=True)
    ap.add_argument("--xml", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--rows", default=",".join(ROWS))
    a = ap.parse_args(args)
    rows = [r for r in a.rows.split(",") if r]
    if not rows or any(r not in ROWS for r in rows) or len(set(rows)) != len(rows):
        print(f"TICKET-ROWS refused: rows {rows} (known: {', '.join(ROWS)})")
        return 2
    release, xml, out = (os.path.normpath(os.path.abspath(x)) for x in (a.release, a.xml, a.out))
    for d in (xml, out):
        if d == release or d.startswith(release + os.sep) or release.startswith(d + os.sep):
            print(f"TICKET-ROWS refused: {d} and the release checkout overlap")
            return 2
    if any(n in NEEDS_XML for n in rows) and not any(f.startswith("TEST-") and f.endswith(".xml")
                                                    for _, _, fs in os.walk(xml) for f in fs):
        print("TICKET-ROWS refused: no TEST-*.xml under --xml")
        return 2
    os.makedirs(out, exist_ok=True)
    tree = subprocess.run(["git", "ls-tree", "-r", "HEAD"], cwd=release, capture_output=True, text=True)
    links = tree.returncode != 0 or any(x.startswith("120000 ") for x in tree.stdout.splitlines())
    common = {"sha": git(release, "rev-parse", "HEAD"), "tree": git(release, "rev-parse", "HEAD^{tree}"),
              "main": git(release, "rev-parse", "origin/main"), "base": git(release, "merge-base", "origin/main", "HEAD"),
              "run": int(os.environ.get("GITHUB_RUN_ID") or 0), "attempt": int(os.environ.get("GITHUB_RUN_ATTEMPT") or 0),
              "driver": blob(os.path.abspath(__file__)), "python": platform.python_version(), "platform": sys.platform}
    common["xml_folders"] = sorted(d for d in os.listdir(xml) if os.path.isdir(os.path.join(xml, d)))
    # The interruption row is the hook's own Python over the XML (check_interruption): its input, read here by this
    # driver before any tool of the release runs, so the hook judges it without downloading the XML itself.
    reports = []
    for dp, _, fns in sorted(os.walk(xml)):
        for fn in sorted(fns):
            if fn.startswith("TEST-") and fn.endswith(".InterruptionTest.xml"):
                with open(os.path.join(dp, fn), encoding="utf-8", errors="replace") as f:
                    reports.append(f.read())
    with open(os.path.join(out, "interruption.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(dict(common, check="interruption", reports=reports, trace="driver", outside=[]), f, indent=1, sort_keys=True)
    strace = shutil.which("strace")
    recs = {}
    for n in rows:
        recs[n] = dict(common, **run_row(n, release, xml, out, strace, links))
        with open(os.path.join(out, f"{n}.json"), "w", encoding="utf-8", newline="\n") as f:
            json.dump(recs[n], f, indent=1, sort_keys=True)
    for n, r in recs.items():
        last = (r["stdout"].strip().splitlines() or [""])[-1][:160]
        print(f"TICKET-ROW {n} rc={r['rc']} {r['seconds']}s trace={r['trace']} outside={len(r['outside'])} {last}")
        for x in r["outside"][:5]:
            print(f"  outside: {x[:200]}")
    ok = sum(r["trace"] == "whole" and not r["outside"] for r in recs.values())
    print(f"TICKET-ROWS rows={len(recs)} same_as_laptop={ok} sha={common['sha'][:9]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
