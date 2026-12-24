#!/usr/bin/env python3
"""Cases for ticket_rows.py (route A): python3 -I tools/ci/ticket_rows_test.py. The trace reading on made-up strace
text everywhere; on Linux with strace, real rows on a made-up release (a planted tool that looks outside is caught)."""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ticket_rows as t  # noqa: E402

ok = bad = 0


def want(name, cond):
    global ok, bad
    if cond:
        ok += 1
        print(f"ok   {name}")
    else:
        bad += 1
        print(f"FAIL {name}")


# The hook's commands (full_run_gate.py CHECKS etc.), pinned: the hook takes a record only when `cmd` is its own.
want("rows: exactly the hook's commands, argument for argument", t.ROWS == {
    "qh_static": ["tools/quest-check/qh_semantic.py", "--out", "qh-static.tsv"],
    "qh_semantic": ["tools/quest-check/qh_semantic.py", "--trace", "XML", "--out", "qh.tsv"],
    "stage_invisible": ["tools/ci/stage_invisible.py", "XML"],
    "step_invisible": ["tools/ci/step_invisible.py", "XML"],
    "textshots": ["tools/ci/textshots.py", "XML", "--out", "textshots-out"],
    "part_tests": ["tools/ci/part_tests.py", "origin/main"],
    "batch": ["tools/ci/affected_tests.py", "origin/main"]})
want("rows: integ_shape stays on the laptop (bundle_shape reads ~/.claude/hooks: strace probe 51540427956)",
     "integ_shape" not in t.ROWS)

REL, XMLD, OUT, HOME = "/w/release", "/tmp2/xml", "/tmp2/out", "/home/runner"
ROOTS = [REL, XMLD, OUT]
PATHS = {"/usr/bin", "/home/runner/.cargo/bin"}


def tr(*body, rc=0, pid="100"):
    others = sorted({x.split()[0] for x in body if x.split() and x.split()[0].isdigit()} - {pid}, key=int)
    lines = [f'{pid} execve("/usr/bin/python3", ["python3", "-I"], 0x0 /* 3 vars */) = 0', *body,
             *[f"{p} +++ exited with 0 +++" for p in others], f"{pid} +++ exited with {rc} +++"]  # every pid ends (A1 B1 e)
    return t.read_trace("\n".join(lines), REL, ROOTS, HOME, PATHS, rc)


want("trace: reads inside the release, the XML and system folders: whole, nothing outside",
     tr('100 openat(AT_FDCWD, "/w/release/tools/ci/x.py", O_RDONLY) = 3', '100 openat(AT_FDCWD, "tools/ci/y.tsv", O_RDONLY) = 3',
        '100 newfstatat(AT_FDCWD, "/tmp2/xml/a/TEST-x.xml", {}, 0) = 0', '100 openat(AT_FDCWD, "/usr/lib/python3.12/os.py", O_RDONLY) = 3',
        '100 openat(AT_FDCWD, "/etc/ld.so.cache", O_RDONLY) = 3') == (True, []))
want("must fail: the planted read (a stat of ~/code/rsmod/.data/symbols/varp.sym, as in the probe) is outside",
     tr('100 newfstatat(AT_FDCWD, "/home/runner/code/rsmod/.data/symbols/varp.sym", 0x7ffd, 0) = -1 ENOENT (No such file)')
     == (True, ["/home/runner/code/rsmod/.data/symbols/varp.sym"]))
want("must fail: ~/.claude/hooks looked at (bundle_shape's path) is outside",
     tr('101 openat(AT_FDCWD, "/home/runner/.claude/hooks", O_RDONLY|O_DIRECTORY) = -1 ENOENT')[1] == ["/home/runner/.claude/hooks"])
want("must fail: the Wiki cache (speclint's) is outside", tr('100 stat("/home/runner/code/wiki-cache", 0x1) = -1 ENOENT')[1]
     == ["/home/runner/code/wiki-cache"])
want("trace: git's own settings (~/.config/git/config, ~/.gitconfig, /etc/gitconfig) are allowed",
     tr('102 access("/home/runner/.config/git/config", R_OK) = -1 ENOENT', '102 openat(AT_FDCWD, "/home/runner/.gitconfig", O_RDONLY) = -1',
        '102 openat(AT_FDCWD, "/etc/gitconfig", O_RDONLY) = -1 ENOENT') == (True, []))
want("must fail: another file in home beside git's settings is outside (~/.config/git/credentials)",
     tr('102 openat(AT_FDCWD, "/home/runner/.config/git/credentials", O_RDONLY) = 3')[1] == ["/home/runner/.config/git/credentials"])
want("trace: git looked for along PATH and not there (~/.cargo/bin/git) is allowed",
     tr('103 execve("/home/runner/.cargo/bin/git", ["git", "rev-parse"], 0x0) = -1 ENOENT (No such file or directory)',
        '103 execve("/usr/bin/git", ["git", "rev-parse"], 0x0) = 0') == (True, []))
def traced_already():
    """Whether this test itself runs under a tracer (ticket-checks runs content_steps under strace -f): a process has one
    tracer, so the real-row cases' own strace could not attach, and a file this test plants outside its temp folder
    would show in that trace as outside. Then those cases are skipped, named (12-24 A2 review B2; live c, c2)."""
    try:
        with open("/proc/self/status", encoding="ascii", errors="replace") as f:
            return any(x.startswith("TracerPid:") and x.split()[1] != "0" for x in f)
    except OSError:
        return False


if os.name == "posix" and traced_already():
    print("note: under a tracer the PATH-folder case (a real file it plants in /var/tmp) runs in Batch boot")
elif os.name == "posix":  # a real file in a PATH folder (posix paths only)
    EXISTING = tempfile.mkdtemp(prefix="trp-", dir="/var/tmp" if os.path.isdir("/var/tmp") else None)
    open(os.path.join(EXISTING, "tool"), "w").close()
    want("must fail: a program in a PATH folder outside the system folders that IS there (it ran) is outside",
         t.read_trace("\n".join(['100 execve("/usr/bin/python3", [], 0x0) = 0', f'100 execve("{EXISTING}/tool", [], 0x0) = 0',
                                 "100 +++ exited with 0 +++"]), REL, ROOTS, HOME, {EXISTING}, 0)[1] == [f"{EXISTING}/tool"])
    shutil.rmtree(EXISTING, ignore_errors=True)
want("must fail: a chdir to / (relative paths would then be placed wrongly) is outside", tr('104 chdir("/") = 0')[1] == ["/"])
want("trace: a chdir inside the release or into /tmp is allowed",
     tr('104 chdir("/w/release/tools") = 0', '104 chdir("/tmp/x") = 0') == (True, []))
want("trace: an ancestor of the release looked at while a path is resolved (stat /w, /tmp2) is allowed",
     tr('100 newfstatat(AT_FDCWD, "/tmp2", {}, 0) = 0', '100 lstat("/w", {}) = 0') == (True, []))
want("must fail: a stat of a folder that is no ancestor of a root (/home here) is outside",
     tr('100 newfstatat(AT_FDCWD, "/home", {}, 0) = 0')[1] == ["/home"])
want("must fail: an ancestor of the release opened (a listing of /home/runner) is outside",
     tr('100 openat(AT_FDCWD, "/home/runner", O_RDONLY|O_DIRECTORY) = 3')[1] == ["/home/runner"])
want("must fail: a chdir out of the release is outside", tr('104 chdir("/home/runner/code/rsmod") = 0')[1] == ["/home/runner/code/rsmod"])
want("must fail: a relative path with `..` can't be placed: not whole",
     tr('100 openat(AT_FDCWD, "../../../home/runner/x", O_RDONLY) = 3')[0] is False)
want("must fail: an fchdir makes relative paths unplaceable: not whole", tr("100 fchdir(3) = 0")[0] is False)
want("must fail: a cut trace (no exit line of the first process) is not whole",
     t.read_trace('100 execve("/usr/bin/python3", [], 0x0) = 0\n100 openat(AT_FDCWD, "/w/release/a", O_RDONLY) = 3',
                  REL, ROOTS, HOME, PATHS, 0)[0] is False)
want("must fail: an exit line with another code than the row's is not whole", tr(rc=0)[0] and not t.read_trace(
    '100 execve("/usr/bin/python3", [], 0x0) = 0\n100 +++ exited with 1 +++', REL, ROOTS, HOME, PATHS, 0)[0])
want("must fail: only a CHILD's exit line, not the row's own process: not whole", not t.read_trace(
    '100 execve("/usr/bin/python3", [], 0x0) = 0\n200 +++ exited with 0 +++', REL, ROOTS, HOME, PATHS, 0)[0])
want("must fail: an empty trace is not whole", t.read_trace("", REL, ROOTS, HOME, PATHS, 0)[0] is False)
want("trace: a resumed line repeats no path; its unfinished half is read",
     tr('105 openat(AT_FDCWD, "/home/runner/secret", O_RDONLY <unfinished ...>', "105 <... openat resumed>) = 3")[1]
     == ["/home/runner/secret"])
want("must fail: a release folder's look-alike prefix (/w/release2) is not the release",
     tr('100 openat(AT_FDCWD, "/w/release2/x", O_RDONLY) = 3')[1] == ["/w/release2/x"])
# 12-24: one reader. The rows are judged by file_trace's rule (the ticket's checks' own), not a copy of it.
import file_trace  # noqa: E402
seen = []
orig, file_trace.read_trace = file_trace.read_trace, lambda *a: (seen.append(a), (True, ["/x"]))[1]
try:
    want("one reader: ticket_rows.read_trace is file_trace.read_trace's answer, with the same arguments",
         t.read_trace("T", REL, ROOTS, HOME, PATHS, 0) == (True, ["/x"]) and seen == [("T", REL, ROOTS, HOME, PATHS, 0)])
finally:
    file_trace.read_trace = orig
# A1's row env and record fields: each row runs with no home site-packages and a job summary of its own; the record
# carries every outside path with its first trace line.
got_env, popen_kw = [], []


class FakePopen:  # what ticket_checks._run starts: the row's env and its own session are read here
    def __init__(self, args, **k):
        got_env.append(k.get("env") or {})
        popen_kw.append(k)
        self.args, self.returncode, self.pid = args, 0, 1

    def communicate(self, input=None, timeout=None):
        return "fine\n", ""

    def __enter__(self):  # so a plain subprocess.run with this Popen still runs, and the case, not a crash, says no
        return self

    def __exit__(self, *a):
        return False

    def poll(self):
        return self.returncode

    def wait(self, timeout=None):
        return self.returncode

    def kill(self):
        pass


popen0 = t.ticket_checks.subprocess.Popen
t.ticket_checks.subprocess.Popen = FakePopen
os.environ["GIT_DIR"] = "/elsewhere/.git"
try:
    rec = t.run_row("part_tests", "/w/release", "/tmp2/xml", tempfile.mkdtemp(prefix="rows-"), None, False)
finally:
    t.ticket_checks.subprocess.Popen = popen0
    del os.environ["GIT_DIR"]
e = got_env[0] if got_env else {}
want("B3: a row runs through ticket_checks._run, in its own session (a timeout kills its whole process group)",
     bool(popen_kw) and popen_kw[0].get("start_new_session") is (os.name != "nt"))
want("row env must fail: a GIT_ variable of the job never reaches the row (ticket_checks._run drops them, as the hook's)",
     bool(got_env) and "GIT_DIR" not in e and e.get("PYTHONNOUSERSITE") == "1")


def timed_out(args, **k):
    raise subprocess.TimeoutExpired(args, k.get("timeout"))


outd3 = tempfile.mkdtemp(prefix="rows-")
open(os.path.join(outd3, "part_tests.trace"), "w").close()
rto = t.run_row("part_tests", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False, run=timed_out)
want("B3: a timed-out row: rc none, trace none", rto["rc"] is None and rto["trace"] == "none")
limits = []


def wrote(a, out="", **k):
    """A row that ran: its tracer wrote the trace file named after -o; the timeout it was given is kept."""
    limits.append(k.get("timeout"))
    if "-o" in a:
        open(a[a.index("-o") + 1], "w").close()
    return subprocess.CompletedProcess(a, 0, out, "")


rt1, t.read_trace = t.read_trace, lambda *a: (True, [])
try:
    ok_after = t.run_row("part_tests", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False, after="qh_static", run=wrote)
    ok_alone = t.run_row("part_tests", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False, run=wrote)
    ok_link = t.run_row("part_tests", "/w/release", "/x/xml", outd3, "/usr/bin/strace", True, run=wrote)
    # S2: a trace left in --out by an earlier run is removed first, so a row whose tracer wrote none has no trace.
    open(os.path.join(outd3, "qh_static.trace"), "w").write('1 openat(AT_FDCWD, "/w/release/x", O_RDONLY) = 3\n')
    stale = t.run_row("qh_static", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False,
                      run=lambda a, **k: subprocess.CompletedProcess(a, 0, "", ""))
    # S1: what a row printed beyond KEEP is cut from the front, and the record says so.
    long_out = t.run_row("batch", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False,
                         run=lambda a, **k: wrote(a, out="mode=short\n" + "y" * (t.KEEP + 5)))
    short_out = t.run_row("batch", "/w/release", "/x/xml", outd3, "/usr/bin/strace", False, run=lambda a, **k: wrote(a, out="ok\n"))
    # S3: each row's timeout is its LIMITS value, or less when less of the budget is left.
    del limits[:]
    for n, left in (("batch", None), ("qh_semantic", None), ("qh_semantic", 50), ("batch", 1000)):
        t.run_row(n, "/w/release", "/x/xml", outd3, "/usr/bin/strace", False, run=wrote, timeout=left)
finally:
    t.read_trace = rt1
want("S2 must fail: a stale <row>.trace in --out is never read as this run's (no trace written = trace none)",
     stale["trace"] == "none" and stale["outside"] == ["(no trace)"]
     and not os.path.exists(os.path.join(outd3, "qh_static.trace")))
want("S1 must fail: a row that printed more than KEEP says cut, with its full lengths; a short one is not cut",
     long_out["cut"] is True and long_out["stdout_chars"] == t.KEEP + 16 and len(long_out["stdout"]) == t.KEEP
     and short_out["cut"] is False and short_out["stdout_chars"] == 3 and short_out["stderr_chars"] == 0)
want("S3 must fail: each row runs with the hook's limit for it (batch 120 s, qh 300 s), less when the budget is short",
     limits == [120, 300, 50, 120])
want("S3: the limits are the hook's (check_qh / check_tool 300 s, check_batch 120 s), one per row, and the budget "
     "leaves the 20 minute job its setup", t.LIMITS == {"qh_static": 300, "qh_semantic": 300, "stage_invisible": 300,
                                                       "step_invisible": 300, "textshots": 300, "part_tests": 300,
                                                       "batch": 120} and set(t.LIMITS) == set(t.ROWS)
     and t.BUDGET <= 15 * 60)
want("links must fail: a release holding a symbolic link is never whole, even with a clean trace",
     ok_link["trace"] == "none" and ok_link["outside"] == ["(the release holds a symbolic link: what it points at can differ)"])
want("B3 must fail: a whole-traced row after a row that timed out is recorded trace none, the timed-out row named",
     ok_after["trace"] == "none" and ok_after["outside"] == ["(the qh_static row before it timed out)"]
     and ok_alone["trace"] == "whole")
# main(): every row after the first timeout is told so (and the rows before it are not).
calls = []


def fake_row(n, release, xml, out, strace, links, after=None, run=None, timeout=None):
    calls.append((n, after))
    return {"check": n, "rc": None if n == "qh_semantic" else 0, "stdout": "", "stderr": "", "seconds": 0.0,
            "trace": "none" if after or n == "qh_semantic" else "whole", "outside": []}


tmp3 = tempfile.mkdtemp(prefix="trt-")
for d in ("release", "xml/f", "out"):
    os.makedirs(os.path.join(tmp3, d))
open(os.path.join(tmp3, "xml", "f", "TEST-a.B.xml"), "w").write("<testsuite/>")
rr0, t.run_row = t.run_row, fake_row
try:
    import contextlib
    import io
    with contextlib.redirect_stdout(io.StringIO()):
        t.main(["run", "--release", os.path.join(tmp3, "release"), "--xml", os.path.join(tmp3, "xml"), "--out",
                os.path.join(tmp3, "out"), "--rows", "qh_static,qh_semantic,stage_invisible,batch"])
finally:
    t.run_row = rr0
    shutil.rmtree(tmp3, ignore_errors=True)
want("B3: main tells every row after the first timeout which row timed out, and no row before it",
     calls == [("qh_static", None), ("qh_semantic", None), ("stage_invisible", "qh_semantic"), ("batch", "qh_semantic")])
# S4 (review): the interruption record is written BEFORE any row (any release tool) runs: what the hook judges for it is
# the XML as this driver read it, before a tool of the release could change a file there.
tmp5 = tempfile.mkdtemp(prefix="trt-")
for d in ("release", "xml/f", "out"):
    os.makedirs(os.path.join(tmp5, d))
open(os.path.join(tmp5, "xml", "f", "TEST-a.B.xml"), "w").write("<testsuite/>")
open(os.path.join(tmp5, "xml", "f", "TEST-q.InterruptionTest.xml"), "w").write("<testsuite name='before'/>")
seen_first = []


def tampering_row(n, release, xml, out, strace, links, after=None, run=None, timeout=None):
    """A row whose tool rewrites the XML: the record must already hold what was there before it ran."""
    path = os.path.join(out, "interruption.json")
    seen_first.append(os.path.isfile(path) and json.load(open(path, encoding="utf-8"))["reports"])
    open(os.path.join(xml, "f", "TEST-q.InterruptionTest.xml"), "w").write("<testsuite name='after'/>")
    return fake_row(n, release, xml, out, strace, links, after=after)


rr0, t.run_row = t.run_row, tampering_row
try:
    with contextlib.redirect_stdout(io.StringIO()):
        t.main(["run", "--release", os.path.join(tmp5, "release"), "--xml", os.path.join(tmp5, "xml"), "--out",
                os.path.join(tmp5, "out"), "--rows", "qh_static,batch"])
    ipath = os.path.join(tmp5, "out", "interruption.json")
    final = json.load(open(ipath, encoding="utf-8"))["reports"] if os.path.isfile(ipath) else None
finally:
    t.run_row = rr0
    shutil.rmtree(tmp5, ignore_errors=True)
want("S4 must fail: interruption.json is written before the first row runs, and holds the XML as it was before any tool",
     seen_first[:1] == [["<testsuite name='before'/>"]] and final == ["<testsuite name='before'/>"])
# S4 (review, the rest): a row named twice, an unknown row or none refused before anything runs or is written; the
# record's run and attempt are the job's own (GITHUB_RUN_ID / GITHUB_RUN_ATTEMPT), which the hook compares with its run.
tmp6 = tempfile.mkdtemp(prefix="trt-")
for d in ("release", "xml/f"):
    os.makedirs(os.path.join(tmp6, d))
open(os.path.join(tmp6, "xml", "f", "TEST-a.B.xml"), "w").write("<testsuite/>")
started6, env0 = [], {k: os.environ.get(k) for k in ("GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT")}
rr0, t.run_row = t.run_row, lambda n, *a, **k: (started6.append(n), fake_row(n, *a[:5]))[1]
try:
    refused6 = []
    for rows in ("qh_static,qh_static", "qh_static,nonsense", ","):
        out6 = os.path.join(tmp6, "out-" + str(len(refused6)))
        with contextlib.redirect_stdout(io.StringIO()):
            rc6 = t.main(["run", "--release", os.path.join(tmp6, "release"), "--xml", os.path.join(tmp6, "xml"),
                          "--out", out6, "--rows", rows])
        refused6.append((rc6, os.path.exists(out6)))
    refused_started = list(started6)
    os.environ["GITHUB_RUN_ID"], os.environ["GITHUB_RUN_ATTEMPT"] = "51552376582", "3"
    with contextlib.redirect_stdout(io.StringIO()):
        t.main(["run", "--release", os.path.join(tmp6, "release"), "--xml", os.path.join(tmp6, "xml"), "--out",
                os.path.join(tmp6, "out"), "--rows", "batch"])
    runat = [(r.get("run"), r.get("attempt")) for r in (
        json.load(open(p, encoding="utf-8")) if os.path.isfile(p) else {}  # a missing record fails the case, no crash
        for p in (os.path.join(tmp6, "out", f) for f in ("interruption.json", "batch.json")))]
finally:
    t.run_row = rr0
    for k, v in env0.items():
        if v is None:
            os.environ.pop(k, None)
        else:
            os.environ[k] = v
    shutil.rmtree(tmp6, ignore_errors=True)
want("S4 must fail: a row named twice, an unknown row or no row is refused (exit 2), nothing run, no --out written",
     refused6 == [(2, False)] * 3 and refused_started == [])
want("S4 must fail: every record carries the job's own run id and attempt, from the environment",
     runat == [(51552376582, 3)] * 2)
# S3: with the budget spent no row starts, and each still gets a record saying so (trace none: the laptop runs it).
tmp4 = tempfile.mkdtemp(prefix="trt-")
for d in ("release", "xml/f", "out"):
    os.makedirs(os.path.join(tmp4, d))
open(os.path.join(tmp4, "xml", "f", "TEST-a.B.xml"), "w").write("<testsuite/>")
del calls[:]
rr0, b0, t.run_row, t.BUDGET = t.run_row, t.BUDGET, fake_row, t.MIN_ROW - 1
try:
    with contextlib.redirect_stdout(io.StringIO()):
        t.main(["run", "--release", os.path.join(tmp4, "release"), "--xml", os.path.join(tmp4, "xml"), "--out",
                os.path.join(tmp4, "out"), "--rows", "qh_static,batch"])
    spent = [json.load(open(os.path.join(tmp4, "out", f"{n}.json"), encoding="utf-8")) for n in ("qh_static", "batch")]
finally:
    t.run_row, t.BUDGET = rr0, b0
    shutil.rmtree(tmp4, ignore_errors=True)
want("S3 must fail: rows past the budget are not started, and each is recorded not run (rc none, trace none)",
     calls == [] and all(r["rc"] is None and r["trace"] == "none" and r["outside"][0].startswith("(not run: the rows' time")
                         for r in spent))
want("row env: no GIT_ variable reaches the row (as the hook's _run)", got_env and not any(k.startswith("GIT_") for k in e))
want("row env: PYTHONNOUSERSITE=1 and GITHUB_STEP_SUMMARY a file of its own under the temp folder",
     e.get("PYTHONNOUSERSITE") == "1" and e.get("GITHUB_STEP_SUMMARY", "").startswith(tempfile.gettempdir())
     and not e.get("GITHUB_STEP_SUMMARY", "").startswith(os.environ.get("RUNNER_TEMP") or "/nonexistent-runner-temp"))
want("record: no strace = not whole, the reason listed with its count and a (blank) first line",
     rec.get("trace") == "none" and rec.get("outside") == ["(no strace on this runner)"] and rec.get("outside_count") == 1
     and rec.get("outside_lines") == [""] and rec.get("rc") == 0 and rec.get("stdout") == "fine\n")
# The trace is judged with the release, the XML and the out folder as its roots (the XML is read in place).
outd, judged, started = tempfile.mkdtemp(prefix="rows-"), [], []
rt0, t.read_trace = t.read_trace, lambda *a: (judged.append(a), (True, []))[1]
try:
    t.run_row("part_tests", "/w/release", "/x/xml", outd, "/usr/bin/strace", False,
              run=lambda cmd, **k: (started.append(list(cmd)), wrote(cmd))[1])
finally:
    t.read_trace = rt0
want("trace roots: the release, the XML folder and the out folder", bool(judged) and judged[0][1] == "/w/release"
     and judged[0][2] == ["/w/release", "/x/xml", outd])
want("tracer: started with exactly file_trace.STRACE_ARGS (-y: the reader places dirfd names and judges real answers)",
     bool(started) and started[0][:1 + len(t.file_trace.STRACE_ARGS)] == ["/usr/bin/strace", *t.file_trace.STRACE_ARGS])
src = open(os.path.join(HERE, "ticket_rows.py"), encoding="utf-8").read()
want("one reader: ticket_rows.py keeps no trace rule of its own (no allowed(), no EXIT or LINE pattern)",
     "def allowed(" not in src and "EXIT = " not in src and "LINE = " not in src and "SYSTEM = " not in src)
want("trace: a process's own chdir places its '..' paths (file_trace's rule): the test's own /tmp sibling is no outside",
     tr('106 chdir("/tmp/t/repo") = 0', '106 newfstatat(AT_FDCWD, "../x/heavy.py", {st_mode=S_IFREG|0644}, 0) = 0') == (True, []))

# The workflow job: read-only, main's driver, records outside the release, no status and no secret.
HERE = os.path.dirname(os.path.abspath(__file__))
WF = open(os.path.join(HERE, "..", "..", ".github", "workflows", "focused-integ.yml"), encoding="utf-8").read().replace("\r\n", "\n")
JOB = WF.split("\n  ticket-rows:\n", 1)[1] if "\n  ticket-rows:\n" in WF else ""
want("workflow: a ticket-rows job after the parts and the merge, only on a green run",
     JOB.split("    needs:", 1)[-1].startswith(" [split, focused, merge]\n    if: always() && needs.split.result == 'success' && "
                    "needs.focused.result == 'success' && (needs.merge.result == 'success' || needs.split.outputs.count == '1')\n"))
want("workflow: its token reads contents only (no statuses, no actions, nothing written)",
     JOB.split("    permissions:\n", 1)[1].split("    steps:", 1)[0] == "      contents: read\n")
want("workflow: no secret and no expression of the PR or the commit text in the job",
     "secrets." not in JOB and "github.event" not in JOB and "inputs." not in JOB)
want("workflow: the driver is main's copy, moved out of the workspace before any tool of the release runs",
     "          ref: main\n          path: main-ci\n          sparse-checkout: tools/ci\n          persist-credentials: false\n" in JOB
     and 'mv main-ci "$RUNNER_TEMP/main-ci"' in JOB
     and '\n          python3 -I "$RUNNER_TEMP/main-ci/tools/ci/ticket_rows.py" run --release release --xml "$RUNNER_TEMP/xml" --out "$RUNNER_TEMP/ticket-rows"\n' in JOB
     and len(re.findall(r"python3 -I", JOB)) == 1)
# B1 (12-24 A2 review): before main holds the driver the job stands down green, named, with no record; never R's copy.
STEP = JOB.split("      - name: Ticket rows\n", 1)[-1].split("      - name: Upload ticket rows\n", 1)[0]
UP = JOB.split("      - name: Upload ticket rows\n", 1)[-1]
want("B1: no driver on main: a named line, no record, the step ends green before any python runs",
     STEP.startswith("        id: rows\n        run: |\n"
                     '          if [ ! -f "$RUNNER_TEMP/main-ci/tools/ci/ticket_rows.py" ]; then\n'
                     '            echo "TICKET-ROWS skipped: main has no tools/ci/ticket_rows.py yet; no record, the laptop runs every row"\n'
                     '            echo "skipped=true" >> "$GITHUB_OUTPUT"\n            exit 0\n          fi\n          python3 -I '))
want("B1: the upload runs only when the rows ran (a skipped job uploads nothing), and never on failure",
     UP.startswith("        if: steps.rows.outputs.skipped != 'true'\n        uses: actions/upload-artifact@v4\n")
     and re.findall(r"^ *if:.*$", UP, re.M) == ["        if: steps.rows.outputs.skipped != 'true'"])
want("B1 must fail: the release's own driver is never run (only main's copy path appears)",
     "release/tools/ci/ticket_rows.py" not in JOB
     and re.findall(r"\S*tools/ci/ticket_rows\.py\b", JOB.split("    steps:", 1)[1].replace('"', ""))
     == ["$RUNNER_TEMP/main-ci/tools/ci/ticket_rows.py", "tools/ci/ticket_rows.py", "$RUNNER_TEMP/main-ci/tools/ci/ticket_rows.py"])
want("workflow: the release is checked out without credentials and exported as the laptop does (CRLF, autocrlf off)",
     "          path: release\n          fetch-depth: 0\n          persist-credentials: false\n" in JOB
     and JOB.index("config core.autocrlf true") < JOB.index("rm -q --cached -r .") < JOB.index("reset -q --hard")
     < JOB.index("config core.autocrlf false") < JOB.index("ticket_rows.py\" run"))
want("workflow: the XML of every attempt of this run, each in its own folder (the laptop's download)",
     "          pattern: focused-xml-${{ github.sha }}-*\n          path: ${{ runner.temp }}/xml\n" in JOB and "merge-multiple" not in JOB)
want("workflow: the records are uploaded under the job's own attempt, an empty upload is red",
     "          name: ticket-rows-${{ github.sha }}-${{ github.run_attempt }}\n          path: ${{ runner.temp }}/ticket-rows/*.json\n"
     in JOB and "if-no-files-found: error" in JOB)
want("workflow: only GitHub's own actions in the job",
     sorted(set(re.findall(r"uses: (\S+)", JOB))) == ["actions/checkout@v4", "actions/download-artifact@v4", "actions/upload-artifact@v4"])


# main(): refusals before anything runs.
def main_out(*args):
    import contextlib
    import io
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        rc = t.main(list(args))
    return rc, buf.getvalue()


tmp = tempfile.mkdtemp(prefix="trt-")
rel, xmld, out = (os.path.join(tmp, n) for n in ("release", "xml", "out"))
os.makedirs(rel)
os.makedirs(xmld)
rc, o = main_out("run", "--release", rel, "--xml", os.path.join(rel, "xml"), "--out", out, "--rows", "part_tests")
want("must fail: an XML folder inside the release is refused", rc == 2 and "overlap" in o)
rc, o = main_out("run", "--release", rel, "--xml", xmld, "--out", os.path.join(rel, "o"), "--rows", "part_tests")
want("must fail: records inside the release are refused", rc == 2 and "overlap" in o)
rc, o = main_out("run", "--release", rel, "--xml", xmld, "--out", out, "--rows", "integ_shape")
want("must fail: a row it does not know is refused", rc == 2 and "refused: rows" in o)
rc, o = main_out("run", "--release", rel, "--xml", xmld, "--out", out, "--rows", "stage_invisible")
want("must fail: an XML row with no TEST-*.xml is refused", rc == 2 and "no TEST-*.xml" in o)
shutil.rmtree(tmp, ignore_errors=True)

# Real rows on a made-up release, on Linux with strace (the runner): a clean tool is whole and inside; the planted tool
# that looks at ~/code/rsmod is caught; a release with a symbolic link is never "whole".

if traced_already():
    print("note: this test runs under a tracer (ticket-checks' content_steps); the real-row cases run in Batch boot")
elif sys.platform.startswith("linux") and shutil.which("strace"):
    env = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t",
               GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
    tmp = tempfile.mkdtemp(prefix="trt-")
    rel, xmld, out = (os.path.join(tmp, n) for n in ("release", "xml", "out"))

    def g(*a):
        subprocess.run(["git", "-C", rel, *a], check=True, capture_output=True, env=env)

    def put(path, text):
        os.makedirs(os.path.dirname(os.path.join(rel, path)), exist_ok=True)
        with open(os.path.join(rel, path), "w", encoding="utf-8") as f:
            f.write(text)

    os.makedirs(rel)
    os.makedirs(os.path.join(xmld, "focused-xml-x-1", "deep"))
    open(os.path.join(xmld, "focused-xml-x-1", "TEST-a.B.xml"), "w").write("<testsuite/>")
    open(os.path.join(xmld, "focused-xml-x-1", "deep", "TEST-org.x.InterruptionTest.xml"), "w").write("<testsuite i='1'/>")
    g("init", "-q", "-b", "main")
    put("tools/ci/part_tests.py", "import subprocess\nsubprocess.run(['git','rev-parse','HEAD'],capture_output=True)\n"
                                  "print(open('tools/ci/data.tsv').read().strip())\n")
    put("tools/ci/data.tsv", "PART-TESTS fine\n")
    put("tools/ci/stage_invisible.py", "import os, sys\nos.path.exists(os.path.expanduser('~/code/rsmod/.data/symbols/varp.sym'))\n"
                                       "print('STAGE planted', len(os.listdir(sys.argv[1])))\n")
    g("add", "-A")
    g("commit", "-q", "-m", "m")
    g("update-ref", "refs/remotes/origin/main", "HEAD")
    rc, o = main_out("run", "--release", rel, "--xml", xmld, "--out", out, "--rows", "part_tests,stage_invisible")
    recs = {n: json.load(open(os.path.join(out, f"{n}.json"))) for n in ("part_tests", "stage_invisible")}
    want("real: a clean row (git inside, a data file inside) is whole with nothing outside, its output and code kept",
         rc == 0 and recs["part_tests"]["trace"] == "whole" and recs["part_tests"]["outside"] == []
         and recs["part_tests"]["rc"] == 0 and "PART-TESTS fine" in recs["part_tests"]["stdout"])
    want("must fail (planted): the tool that looks at ~/code/rsmod is caught, by name",
         recs["stage_invisible"]["outside"] == [os.path.expanduser("~/code/rsmod/.data/symbols/varp.sym")])
    want("real: the record carries sha, tree, main, the driver's blob and its command as the hook writes it",
         recs["part_tests"]["sha"] and recs["part_tests"]["main"] == recs["part_tests"]["sha"]
         and recs["part_tests"]["driver"] == t.blob(t.__file__) and recs["part_tests"]["cmd"] == ["python", "-I", "tools/ci/part_tests.py", "origin/main"])
    want("real: the record carries the blob of each reader beside the driver (file_trace.py, ticket_checks.py)",
         recs["part_tests"].get("readers") == {f"tools/ci/{n}": t.blob(os.path.join(HERE, n)) for n in ("file_trace.py", "ticket_checks.py")})
    ip = os.path.join(out, "interruption.json")
    intr = json.load(open(ip, encoding="utf-8")) if os.path.isfile(ip) else {}  # missing: the case fails, no crash
    want("real: the interruption record holds every InterruptionTest report of the XML (the hook's own check reads them)",
         intr.get("reports") == ["<testsuite i='1'/>"] and intr.get("xml_folders") == ["focused-xml-x-1"]
         and intr.get("sha") == recs["part_tests"]["sha"])
    os.symlink("tools/ci/data.tsv", os.path.join(rel, "link"))
    g("add", "link")
    g("commit", "-q", "-m", "link")
    shutil.rmtree(out)
    rc, o = main_out("run", "--release", rel, "--xml", xmld, "--out", out, "--rows", "part_tests")
    want("must fail: a release holding a symbolic link is never whole",
         json.load(open(os.path.join(out, "part_tests.json")))["trace"] == "none")
    shutil.rmtree(tmp, ignore_errors=True)
else:
    print("note: no Linux strace here; the real-row cases run on the runner")

print(f"TICKET-ROWS-FIXTURES cases={ok + bad} passed={ok}")
sys.exit(1 if bad else 0)
