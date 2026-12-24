#!/usr/bin/env python3
"""Cases for ticket_checks.py, no game cache or network: python3 -I tools/ci/ticket_checks_test.py"""
import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ticket_checks as t  # noqa: E402
HERE = os.path.dirname(os.path.abspath(__file__))

bad = []
cases = []


def want(name, cond, detail=""):
    print(("ok   " if cond else "FAIL ") + name + ("" if cond or not detail else f"  [{detail}]"))
    cases.append(name)
    if not cond:
        bad.append(name)


def git(cwd, *a):
    return subprocess.run(["git", *a], cwd=cwd, capture_output=True, text=True, check=True).stdout.strip()


with tempfile.TemporaryDirectory() as d:
    repo = os.path.join(d, "r")
    os.makedirs(repo)
    git(repo, "init", "-q")
    git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x")
    sha = git(repo, "rev-parse", "HEAD")
    out = os.path.join(d, "out")
    real = dict(t.CHECKS)

    t.CHECKS["op_new"] = lambda root: {"op_new": (True, "fine")}
    rc = t.main(["op_new", "--out", out], root=repo)
    rec = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("green check: exit 0, one record with this sha", rc == 0 and rec["sha"] == sha and rec["ok"] is True
         and rec["check"] == "op_new" and rec["line"] == "fine" and isinstance(rec["seconds"], float))

    t.CHECKS["content_steps"] = lambda root: {"content_steps": (True, "40 steps"), "cache_lints": (False, "RED varbit_width")}
    rc = t.main(["content_steps", "--out", out], root=repo)
    cl = json.load(open(os.path.join(out, "cache_lints.json"), encoding="utf-8"))
    cs = json.load(open(os.path.join(out, "content_steps.json"), encoding="utf-8"))
    want("content_steps writes both rows; a red one gives exit 1", rc == 1 and cs["ok"] is True and cl["ok"] is False
         and "varbit_width" in cl["line"])

    # Two failures (one red row, one crash) in one call: both are recorded and both are in the closing list.
    def crash(root):
        raise RuntimeError("git archive: no such commit")
    t.CHECKS["op_new"] = crash
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        rc = t.main(["op_new", "content_steps", "--out", out], root=repo)
    text = buf.getvalue()
    tail = text[text.find("TICKET-CHECKS RED"):]
    on = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("two failures: exit 1, the crash is a red record, and the closing list names both",
         rc == 1 and on["ok"] is False and "crashed: RuntimeError" in on["line"]
         and "TICKET-CHECKS RED 2 of the rows:" in tail and "RED op_new: crashed" in tail
         and "RED cache_lints: RED varbit_width" in tail
         and json.load(open(os.path.join(out, "content_steps.json"), encoding="utf-8"))["ok"] is True)
    t.CHECKS["op_new"] = lambda root: {"op_new": (True, "fine")}

    git(repo, "update-ref", "refs/remotes/origin/main", sha)
    os.environ.update(GITHUB_RUN_ID="7", GITHUB_RUN_ATTEMPT="2")
    t.main(["op_new", "--out", out], root=repo)
    rec0 = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("a record carries the run id and attempt", rec0["run"] == 7 and rec0["attempt"] == 2)
    del os.environ["GITHUB_RUN_ID"], os.environ["GITHUB_RUN_ATTEMPT"]
    t.main(["op_new", "--out", out], root=repo)
    want("outside a run, run and attempt are empty (the laptop then takes nothing)",
         json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))["run"] is None)
    rec = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    here = os.path.dirname(os.path.abspath(__file__))
    blob = git(repo, "hash-object", os.path.join(here, "op_new.py"))
    want("a record carries the base, main and each checker's blob", rec["base"] == sha and rec["main"] == sha
         and rec["checkers"]["tools/ci/op_new.py"] == blob and set(rec["checkers"]) ==
         {"tools/ci/ticket_checks.py", "tools/ci/op_new.py", "tools/ci/content_steps.py", "tools/ci/file_trace.py"})
    git(repo, "update-ref", "-d", "refs/remotes/origin/main")

    want("an unknown check is refused (exit 2), nothing run", t.main(["nonsense", "--out", out], root=repo) == 2)
    want("no check named is refused", t.main(["--out", out], root=repo) == 2)
    want("outside a git checkout is refused", t.main(["op_new", "--out", out], root=d) == 2)

    t.CHECKS.clear()
    t.CHECKS.update(real)
    res = t.check_op_new(repo)
    want("op_new without origin/main is RED, not skipped", res["op_new"][0] is False and "did not run" in res["op_new"][1])
    git(repo, "update-ref", "refs/remotes/origin/main", sha)
    res = t.check_op_new(repo)
    want("op_new without the enriched cache is RED, not skipped",
         res["op_new"][0] is False and "no enriched game cache" in res["op_new"][1])

    calls = []
    t._run, orig = (lambda *a, **k: (calls.append(a), (_ for _ in ()).throw(subprocess.TimeoutExpired("x", 1800)))[1]), t._run
    res = t.check_content_steps(repo)
    t._run = orig
    want("content_steps timing out is RED in both rows",
         all(res[n][0] is False and "timed out after 1800" in res[n][1] for n in ("content_steps", "cache_lints")))

    t._run = lambda *a, **k: subprocess.CompletedProcess(a, 1, "no json here\n", "boom")
    res = t.check_content_steps(repo)
    t._run = orig
    want("content_steps printing no verdict is RED in both rows",
         all(res[n][0] is False and "did not run" in res[n][1] for n in ("content_steps", "cache_lints")))

    # 12-24 A1: the caller clears the Wiki env, so content_steps.py stays the ticket hook's own copy, byte for byte
    fake_here = os.path.join(d, "fake-here")
    os.makedirs(fake_here)
    with open(os.path.join(fake_here, "content_steps.py"), "w", encoding="utf-8") as fh:
        fh.write("import json, os, site, sys\n"
                 "e = {k: os.environ.get(k) for k in ('WIKI_CACHE', 'QUEST_DUMPS', 'PYTHONNOUSERSITE')}\n"
                 "e['dumps_there'] = os.path.exists(e['QUEST_DUMPS'] or '/')\n"
                 "print(json.dumps({'content_steps': [True, json.dumps(e)], 'cache_lints': [True, 'x']}))\n")
    t.HERE, orig_here = fake_here, t.HERE
    res = t.check_content_steps(repo)
    t.HERE = orig_here
    seen = json.loads(res["content_steps"][1])
    want("A1: content_steps runs with WIKI_CACHE empty, QUEST_DUMPS a path that is not there, PYTHONNOUSERSITE=1",
         seen["WIKI_CACHE"] == "" and seen["QUEST_DUMPS"] and seen["dumps_there"] is False and seen["PYTHONNOUSERSITE"] == "1")
    lint = os.path.join(os.path.dirname(HERE), "quest-check", "quest_speclint.py")
    r = subprocess.run([sys.executable, "-I", lint, "--all", "--wiki-only", "--repo", os.path.dirname(os.path.dirname(HERE))],
                       capture_output=True, text=True, env=dict(os.environ, **t.no_wiki()))
    want("A1: under that env the real quest_speclint finds no Wiki cache (its Wiki checks can't run there)",
         r.returncode == 1 and "no Wiki cache" in r.stdout + r.stderr)
    want("A1: content_steps.py is not where the clear lives (it must stay the hook's copy)",
         "WIKI_CACHE" not in open(os.path.join(HERE, "content_steps.py"), encoding="utf-8").read())

    with open(os.path.join(HERE, "speclint_wiki_paths.txt"), encoding="utf-8") as fh:
        prefixes = [x.strip() for x in fh if x.strip() and not x.lstrip().startswith("#")]
    want("A1: speclint_wiki_paths.txt (the hook's touched list, read from main) holds exactly content/quests/ and "
         "tools/quest-check/", prefixes == ["content/quests/", "tools/quest-check/"])

    long = "x" * 5000
    rec = t.write(out, sha, "op_new", False, long, 1.23)
    want("a long line is cut to 1500 characters", len(rec["line"]) == 1500 and rec["seconds"] == 1.2)

    ex = os.path.join(d, "ex")
    os.makedirs(ex)
    with open(os.path.join(repo, "f.txt"), "w") as f:
        f.write("one\n")
    git(repo, "add", "f.txt")
    git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "y")
    src = t.export(git(repo, "rev-parse", "HEAD"), ex, repo)
    want("export gives exactly the sha's files", open(os.path.join(src, "f.txt")).read() == "one\n")

# ---- A1 (12-24): the trace reader, the closures, the refusals and the traced record ----
import file_trace as ft  # noqa: E402

R, HOME, M = "/w/release", "/home/runner", "/t/main-checkout"
FILES = (f"{M}/tools/ci/ticket_checks.py", f"{M}/tools/ci/op_new.py", f"{M}/tools/ci/__pycache__/op_new.cpython-312.pyc",
         f"{M}/tools/ci/__pycache__")


def tr(*lines, rc=0, ends=True):
    """A trace of pid 100 around [lines]; every other pid in them ends too (ends=False: they don't)."""
    pids = sorted({x.split()[0] for x in lines if x.split() and x.split()[0].isdigit()} - {"100"}, key=int)
    return "\n".join(["100 execve(\"/usr/bin/python3\", [...]) = 0", *lines,
                      *([f"{p} +++ exited with 0 +++" for p in pids] if ends else []), f"100 +++ exited with {rc} +++"])


def read(text, rc=0, files=FILES):
    return ft.read_trace(text, R, [R], HOME, {"/usr/bin", f"{HOME}/.cargo/bin"}, rc, files)


want("trace: the release, main's closure, system and git settings are not outside",
     read(tr(f'100 openat(AT_FDCWD, "{R}/tools/ci/local_check.py", O_RDONLY) = 3',
             f'100 openat(AT_FDCWD, "{M}/tools/ci/op_new.py", O_RDONLY) = 3',
             f'100 newfstatat(AT_FDCWD, "{M}/tools/ci/__pycache__/op_new.cpython-312.pyc", 0x7f, 0) = -1 ENOENT (No such file or directory)',
             f'100 openat(AT_FDCWD, "{M}/tools/ci", O_RDONLY|O_DIRECTORY) = 3',
             '100 openat(AT_FDCWD, "/usr/lib/python3.12/json/__init__.py", O_RDONLY) = 3',
             f'100 openat(AT_FDCWD, "{HOME}/.gitconfig", O_RDONLY) = -1', '100 stat("/t", ...) = 0',
             '100 openat(AT_FDCWD, "tools/ci/x.py", O_RDONLY) = 3')) == (True, []))
for path, why in ((f"{M}/tools/ci/release_count.py", "a file of main's checkout off the closure"),
                  (f"{M}/tools/ci/__pycache__/other.cpython-312.pyc", "another module's bytecode"),
                  (f"{HOME}/code/rsmod/game.db", "the home folder"), ("/t/ticket-checks/op_new.json", "the records folder"),
                  ("/proc/77/fd/1", "another process's fd"), ("/proc/self/mem", "a process's memory"),
                  ("/proc/77/environ", "another process's environment")):
    got = read(tr(f'100 openat(AT_FDCWD, "{path}", O_WRONLY) = 3'))
    want(f"trace must-fail: {why} is outside", got[0] is True and got[1] == [path])
# (d) 12-24: a process reading its OWN fd links (the live run 51551044248's lines, as strace wrote them)
want("trace: readlink of its own /proc/<pid>/fd, an fd there and the pipe:[N] text it gave back is not outside",
     read(tr('10222 readlink("/proc/10222/fd", 0x7ffe321d8b30, 1023) = -1 EINVAL (Invalid argument)',
             '10222 readlink("/proc/10222/fd/0", "pipe:[33291]", 1023) = 12',
             '10222 readlink("/proc/10222/fd/pipe:[33291]", 0x7ffe321d8b30, 1023)' + " = -1 ENOENT (No such file or directory)",
             '4348  readlink("/proc/4348/fd" <unfinished ...>', '4348  <... readlink resumed>, 0x7f, 1023) = -1 EINVAL'))
     == (True, []))
for line, path, why in (('100 readlink("/proc/77/fd/0", "pipe:[1]", 1023) = 8', "/proc/77/fd/0", "another pid's fd link"),
                        ('100 openat(AT_FDCWD, "/proc/100/fd/0", O_RDONLY) = 3', "/proc/100/fd/0", "opening its own fd (it reads the pipe)"),
                        ('100 readlink("/proc/100/cwd", "/x", 1023) = 2', "/proc/100/cwd", "its own cwd link"),
                        ('100 readlink("/proc/100/fd/0/x", 0x1, 1023) = -1 ENOENT (No such file or directory)', "/proc/100/fd/0/x",
                         "a path below an fd link"),
                        ('100 readlink("/proc/100/fd/socket:[1]x", 0x1, 1023) = -1 ENOENT (No such file or directory)',
                         "/proc/100/fd/socket:[1]x", "a link text that is no pipe:[N] or socket:[N]")):
    want(f"trace must-fail: {why} is outside", read(tr(line))[1] == [path])
want("trace: a shell's PATH walk for echo, split in halves with strace's padded pid column, answered ENOENT, then found, ran nothing",
     read(tr('3846  execve("/home/runner/.cargo/bin/echo", ["echo", "*Foo*"], 0x7fff /* 117 vars */ <unfinished ...>',
             '3846  <... execve resumed>)            = -1 ENOENT (No such file or directory)',
             '3846  execve("/usr/bin/echo", ["echo", "*Foo*"], 0x7fff /* 117 vars */) = 0')) == (True, []))
want("trace must-fail (review 5): a command missing from EVERY PATH folder is outside (the laptop may have it; a miss in "
     "a system folder such as /usr/bin is the runner's own system, allowed as every system path is)",
     read(tr('3846  execve("/home/runner/.cargo/bin/awkx", ["awkx"], 0x7fff /* 1 vars */) = -1 ENOENT (No such file or directory)',
             '3846  execve("/usr/bin/awkx", ["awkx"], 0x7fff /* 1 vars */) = -1 ENOENT (No such file or directory)'))[1]
     == ["/home/runner/.cargo/bin/awkx"])
want("trace: (f) check.sh's cygpath, missing from every PATH folder, is forgiven by name (Windows path form of the same bash)",
     read(tr('3846  newfstatat(AT_FDCWD</w/release>, "/home/runner/.cargo/bin/cygpath", 0x7f, 0) = -1 ENOENT (No such file or directory)'))
     == (True, []))
_seen, _old_run = [], t._run


def _fake_run(cmd, **kw):
    _seen.append(list(cmd))
    raise subprocess.TimeoutExpired(cmd, 1)


t._run = _fake_run
try:
    t.traced("op_new", tempfile.gettempdir(), tempfile.gettempdir(), strace="/usr/bin/strace")
finally:
    t._run = _old_run
want("traced: the tracer is started with exactly file_trace.STRACE_ARGS (-y is what places dirfd names)",
     bool(_seen) and _seen[0][:1 + len(ft.STRACE_ARGS)] == ["/usr/bin/strace", *ft.STRACE_ARGS], str(_seen[:1]))
_miss = f'100 newfstatat(AT_FDCWD, "{HOME}/.cargo/bin/git", 0x7f, 0) = -1 ENOENT (No such file or directory)'
want("trace must-fail (should-fix 4): (a) a find BEFORE the miss does not forgive it",
     read(tr('100 newfstatat(AT_FDCWD, "/usr/bin/git", {st_mode=S_IFREG|0755, ...}, 0) = 0', _miss))[1]
     == [f"{HOME}/.cargo/bin/git"])
want("trace must-fail (should-fix 4): (a) a later find outside every PATH folder does not forgive it",
     read(tr(_miss, '100 newfstatat(AT_FDCWD, "/usr/lib/git-core/git", {st_mode=S_IFREG|0755, ...}, 0) = 0'))[1]
     == [f"{HOME}/.cargo/bin/git"])
want("trace: (a) a later find in another PATH folder by the same process forgives the miss",
     read(tr(_miss, '100 execve("/usr/bin/git", ["git"], 0x7fff /* 1 vars */) = 0')) == (True, []))
for bad_answer in ('3<', '3<unterminated', '3<a\\'):
    want(f"trace must-fail (should-fix 2): an open's -y answer that can't be read ({bad_answer}) is not whole",
         read(tr(f'100 openat(AT_FDCWD, "{R}/x", O_RDONLY) = {bad_answer}'))[0] is False)
for line in (f'100 openat(AT_FDCWD</w/release>, "{R}/a", O_RDONLY|O_CLOEXEC) = 3</w/release/a>',
             '3846  newfstatat(AT_FDCWD</w/release>, "x\\"y", {st_mode=S_IFREG|0644, ...}, 0) = 0',
             '100 openat(3</>, "home/runner/x", O_RDONLY) = -1 ENOENT (No such file or directory)',
             '100 statx(AT_FDCWD</a\\>b>, "c", AT_STATX_SYNC_AS_STAT, STATX_ALL, 0x7f) = 0',
             '100 access("/usr/bin/git", X_OK) = 0', '100 execve("/usr/bin/git", ["git", "a,b"], 0x7f /* 3 vars */) = 0',
             '100 chdir("/tmp/t") = 0', '100 stat("/usr/lib/x", {st_mode=S_IFREG|0644, st_size=1, ...}) = 0'):
    call = ft.LINE.match(line).group(2)
    fa_ = ft.fast_args(line, call)
    want(f"trace: the fast path reads exactly args_of's first arguments ({call})",
         fa_ is not None and fa_ == ft.args_of(line)[:len(fa_)], f"{fa_} vs {ft.args_of(line)[:3]}")
for line, why in (('100 openat(AT_FDCWD</w/release>, "aaaa"..., O_RDONLY) = 3</w/release/aaaa>', "a string strace cut short"),
                  ('100 rename("/w/release/a", "/home/runner/b") = 0', "a call with a second path"),
                  ('100 symlink("/", "/w/release/l") = 0', "a call with a link text")):
    want(f"trace: the fast path leaves {why} to args_of", ft.fast_args(line, ft.LINE.match(line).group(2)) is None)
want("trace must-fail: a path strace cut short (\"...\"...) is not whole (where it leads can't be told)",
     read(tr(f'100 openat(AT_FDCWD</w/release>, "{HOME}/secret"..., O_RDONLY) = -1 ENOENT (No such file or directory)'))[0]
     is False)
_cl = f"{HOME}/.claude/bin"
want("trace must-fail: (a) is never a laptop-only folder (a PATH folder under .claude), though the name is found later",
     ft.read_trace(tr(f'100 newfstatat(AT_FDCWD, "{_cl}/git", 0x7f, 0) = -1 ENOENT (No such file or directory)',
                      '100 newfstatat(AT_FDCWD, "/usr/bin/git", {st_mode=S_IFREG|0755, ...}, 0) = 0'),
                   R, [R], HOME, {"/usr/bin", _cl}, 0, FILES)[1] == [f"{_cl}/git"])
_wr = "/x/wiki-cache/release"
want("trace must-fail: (b) is never a laptop-only folder (git's upward walk above a root inside wiki-cache)",
     ft.read_trace(tr('100 newfstatat(AT_FDCWD, "/x/wiki-cache/.git", 0x7f, 0) = -1 ENOENT (No such file or directory)'),
                   _wr, [_wr], HOME, {"/usr/bin"}, 0, FILES)[1] == ["/x/wiki-cache/.git"])
want("trace must-fail: (a) is a command name only: '.hidden' missing from a PATH folder, found later, is outside",
     read(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/.cargo/bin/.hidden", 0x7f, 0) = -1 ENOENT (No such file or directory)',
             '100 newfstatat(AT_FDCWD, "/usr/bin/.hidden", {st_mode=S_IFREG|0644, ...}, 0) = 0'))[1] == [f"{HOME}/.cargo/bin/.hidden"])
want("trace must-fail: 'missing' is the ANSWER's ENOENT, never a name holding it: a found exec of .cargo/bin/ENOENT is outside",
     read(tr(f'100 execve("{HOME}/.cargo/bin/ENOENT", ["ENOENT"], 0x7fff /* 1 vars */) = 0',
             '100 newfstatat(AT_FDCWD, "/usr/bin/ENOENT", {st_mode=S_IFREG|0755, ...}, 0) = 0'))[1]
     == [f"{HOME}/.cargo/bin/ENOENT"])
for line, path, why in (('3846  newfstatat(AT_FDCWD, "/srv/cygpath", 0x7f, 0) = -1 ENOENT (No such file or directory)', "/srv/cygpath",
                         "missing outside a PATH folder"),
                        ('3846  newfstatat(AT_FDCWD, "/home/runner/.cargo/bin/cygpath", {st_mode=S_IFREG|0755, ...}, 0) = 0',
                         "/home/runner/.cargo/bin/cygpath", "found (it is there)"),
                        ('3846  openat(AT_FDCWD, "/home/runner/.cargo/bin/cygpath", O_RDONLY) = -1 ENOENT (No such file or directory)',
                         "/home/runner/.cargo/bin/cygpath", "looked for by a call that is no lookup (an open)"),
                        ('3846  newfstatat(AT_FDCWD, "/home/runner/.cargo/bin/cygpathx", 0x7f, 0) = -1 ENOENT (No such file or directory)',
                         "/home/runner/.cargo/bin/cygpathx", "a longer name")):
    want(f"trace must-fail: (f) is cygpath only, as a failed PATH lookup: {why} is outside", read(tr(line))[1] == [path])
want("trace must-fail (review 5): a miss found by ANOTHER process is not forgiven",
     read(tr('3846  execve("/home/runner/.cargo/bin/git", ["git"], 0x7fff /* 1 vars */) = -1 ENOENT (No such file or directory)',
             '3847  execve("/usr/bin/git", ["git"], 0x7fff /* 1 vars */) = 0'))[1] == ["/home/runner/.cargo/bin/git"])
want("trace: traced_env sends the job summary to a file of its own under /tmp and turns the user site off",
     str(t.traced_env().get("GITHUB_STEP_SUMMARY")).startswith(tempfile.gettempdir()) and t.traced_env().get("PYTHONNOUSERSITE") == "1"
     and t.traced_env().get("GITHUB_STEP_SUMMARY") != t.traced_env().get("GITHUB_STEP_SUMMARY"))
want("trace must-fail: an append to the runner's own step summary (no traced_env) is outside",
     read(tr('3341  openat(AT_FDCWD, "/home/runner/work/_temp/_runner_file_commands/step_summary_c0b7", '
             'O_WRONLY|O_CREAT|O_APPEND|O_CLOEXEC, 0666) = 3'))[1] == ["/home/runner/work/_temp/_runner_file_commands/step_summary_c0b7"])
# 12-24, the live probe 51555600712's remaining lines (as strace wrote them)
want("trace: python's subprocess listing its own fds (/proc/self/fd opened) is not outside",
     read(tr('3830  openat(AT_FDCWD, "/proc/self/fd", O_RDONLY|O_NONBLOCK|O_CLOEXEC|O_DIRECTORY) = 3'))[1] == [])
want("trace: a chdir into /tmp itself is not outside", read(tr('3282  chdir("/tmp")                     = 0'))[1] == [])
want("trace: (e) libselinux's statfs of /selinux, not there, read nothing",
     read(tr('2844  statfs("/selinux" <unfinished ...>', '2844  <... statfs resumed>, 0x7ffd) = -1 ENOENT (No such file or directory)'))[1] == [])
for line, path, why in (('100 openat(AT_FDCWD, "/proc/self/environ", O_RDONLY) = 3', "/proc/self/environ", "its own environ"),
                        ('100 openat(AT_FDCWD, "/proc/77/fd", O_RDONLY|O_DIRECTORY) = 3', "/proc/77/fd", "another pid's fd folder listed"),
                        ('100 statfs("/selinux", {f_type=0x1}) = 0', "/selinux", "/selinux when it is there"),
                        ('100 newfstatat(AT_FDCWD, "/selinux", 0x7f, 0) = -1 ENOENT (No such file or directory)', "/selinux",
                         "/selinux looked up by another call"),
                        ('100 chdir("/tmpx") = 0', "/tmpx", "a chdir into a folder that only starts like /tmp"),
                        ('100 statfs("/home/runner/x", {f_type=0x1}) = 0', "/home/runner/x", "a statfs of any other path"),
                        ('100 statfs("/home/runner/x", 0x7ffd) = -1 ENOENT (No such file or directory)', "/home/runner/x",
                         "a statfs of any other path that found nothing"),
                        # 12-24: Ubuntu's apport excepthook on a crash (main's workflow turns it off; a later image that
                        # puts it elsewhere shows this read, and the row falls back to the laptop)
                        ('100 newfstatat(AT_FDCWD, "/var/lib/dpkg/status", {st_mode=S_IFREG|0644, st_size=1263598, ...}, 0) = 0',
                         "/var/lib/dpkg/status", "apport's read of the package list")):
    want(f"trace must-fail: {why} is outside", read(tr(line))[1] == [path])
wf = open(os.path.join(HERE, "..", "..", ".github", "workflows", "ticket-checks.yml"), encoding="utf-8").read()
off, checks = wf.find("- name: Turn off apport's python excepthook"), wf.find("- name: Ticket checks (op_new")
want("workflow: apport's excepthook is turned off (only a sitecustomize that loads it) before the checks run",
     0 <= off < checks and "grep -q apport_python_hook" in wf[off:checks] and 'sudo rm -f -- "$f"' in wf[off:checks]
     and "APPORT-OFF removed" in wf[off:checks])
# 12-24, live probe 51560778763: check.sh's own test makes a heavy.py beside a repo under /tmp and runs check.sh there
# (a subprocess with cwd=, i.e. its own chdir): that `..` path is placed in the process's own folder.
FOUND = '{st_mode=S_IFREG|0644, st_size=10, ...}, 0) = 0'
want("trace: a process that moved itself to /tmp/t/repo finds ../rsmod-build-scripts/heavy.py there (/tmp): not outside",
     read(tr('200 chdir("/tmp/t/repo") = 0', f'200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", {FOUND}')) == (True, []))
want("trace: an own folder from an unfinished chdir, resumed with 0, places it too",
     read(tr('200 chdir("/tmp/t/repo" <unfinished ...>', '300 openat(AT_FDCWD, "/usr/lib/x", O_RDONLY) = 3',
             '200 <... chdir resumed>)             = 0', f'200 newfstatat(AT_FDCWD, "../a/b.py", {FOUND}')) == (True, []))
for lines, why in (((f'200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", {FOUND}',), "with no chdir of its own"),
                   (('200 chdir("/tmp/t/repo") = -1 ENOENT (No such file or directory)',
                     f'200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", {FOUND}'), "after a chdir that failed"),
                   (('200 chdir("sub") = 0', f'200 newfstatat(AT_FDCWD, "../x.py", {FOUND}'), "after a relative first chdir"),
                   (('300 chdir("/tmp/t/repo") = 0', f'200 newfstatat(AT_FDCWD, "../x.py", {FOUND}'), "when another pid moved")):
    want(f"trace must-fail: a found '..' path {why} is not whole", read(tr(*lines))[0] is False)
got = read(tr(f'200 chdir("{R}") = 0', f'200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", {FOUND}'))
want("trace must-fail: from the release root, a heavy.py that is there (the laptop's lock) is outside",
     got[1] == ["/w/rsmod-build-scripts/heavy.py"])
got = read(tr('200 chdir("/tmp/t") = 0', '200 openat(AT_FDCWD, "../../home/runner/.claude/x", O_RDONLY) = 3'))
want("trace must-fail: from /tmp/t, ../../home/runner/.claude/x is outside", got[1] == ["/home/runner/.claude/x"])
want("trace: after its own chdir to the release root, the missing heavy.py lock is still forgiven (not placed)",
     read(tr(f'200 chdir("{R}") = 0',
             '200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", 0x7f, 0) = -1 ENOENT (No such file or directory)')) == (True, []))
want("trace: from its own folder, the missing heavy.py lock is still forgiven",
     read(tr('200 chdir("/tmp/t/repo") = 0',
             '200 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", 0x7f, 0) = -1 ENOENT (No such file or directory)')) == (True, []))
note = "(a relative path with '..': ../rsmod-build-scripts/heavy.py)"
got = t.trace_fields('100 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", 0x7f, 0) = 0', False, [note])
want("record: a note's line is found by the path it names", got["outside_lines"] == [
    '100 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", 0x7f, 0) = 0'] and got["outside"] == [note])
many = [f"/srv/p{i:03d}" for i in range(120)]
got = t.trace_fields("\n".join(f'100 openat(AT_FDCWD, "{p}", O_RDONLY) = 3' for p in many), True, many)
want("record: no cap: all 120 outside paths listed, each with its first trace line",
     got["outside"] == many and got["outside_count"] == 120 and len(got["outside_lines"]) == 120
     and all(f'"{p}"' in x for p, x in zip(many, got["outside_lines"])))
got = t.trace_fields('100 openat(AT_FDCWD, "/srv/p1x", O_RDONLY) = 3\n100 openat(AT_FDCWD, "/srv/p1", O_RDONLY) = 3',
                     True, ["/srv/p1"])
want("record: a path's line is its own, not a longer path's that starts with it", got["outside_lines"] == [
    '100 openat(AT_FDCWD, "/srv/p1", O_RDONLY) = 3'])
want("trace must-fail: a chdir into main's checkout is outside (a relative path would be placed wrongly)",
     read(tr(f'100 chdir("{M}/tools/ci") = 0'))[1] == [f"{M}/tools/ci"])
want("trace must-fail: no exit line of the first process with the check's exit code (cut)", read(tr(rc=1))[0] is False)
want("trace must-fail: a relative path with ..", read(tr('100 openat(AT_FDCWD, "../x", O_RDONLY) = 3'))[0] is False)
want("trace must-fail: fchdir", read(tr("100 fchdir(3) = 0"))[0] is False)
want("trace must-fail: empty", read("")[0] is False)
want("trace: a PATH probe in a system folder (/usr/bin) is the runner's system: nothing read",
     read(tr('100 execve("/usr/bin/nope", [...])' + " = -1 ENOENT (No such file or directory)"))[1] == [])
want("trace: an execve outside the release that failed ENOENT (a shell's own PATH walk), then found, ran nothing",
     read(tr('100 execve("/home/runner/.cargo/bin/git", ["git"], 0x1 /* 9 vars */) = -1 ENOENT (No such file or directory)',
             '100 execve("/usr/bin/git", ["git"], 0x1 /* 9 vars */) = 0'))[1] == [])
E = " = -1 ENOENT (No such file or directory)"
want("trace: a stat of a missing file outside (a shell's PATH walk), then found, read nothing",
     read(tr('100 newfstatat(AT_FDCWD, "/home/runner/.cargo/bin/awk", 0x7f, 0)' + E,
             '100 newfstatat(AT_FDCWD, "/usr/bin/awk", {st_mode=S_IFREG|0755, ...}, 0) = 0'))[1] == [])
want("trace: git's search for /.git, split into unfinished and resumed halves, answered ENOENT, read nothing",
     read(tr('101 newfstatat(AT_FDCWD, "/.git" <unfinished ...>', "100 getpid() = 100",
             '101 <... newfstatat resumed>, 0x7f, 0)' + E)) == (True, []))
want("trace must-fail: the same split call answered 0 (it was there) is outside",
     read(tr('101 newfstatat(AT_FDCWD, "/.git" <unfinished ...>', '101 <... newfstatat resumed>, 0x7f, 0) = 0'))[1]
     == ["/.git"])
want("trace must-fail: an unfinished call never resumed is judged without an answer (outside)",
     read(tr('101 openat(AT_FDCWD, "/home/runner/x-secret", O_RDONLY <unfinished ...>'))[1] == ["/home/runner/x-secret"])
want("trace: a '..' path that is not there (heavy.py's probe on a runner) read nothing and leaves the trace whole",
     read(tr('100 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", 0x7f, 0)' + E)) == (True, []))
want("trace must-fail: a '..' path that is there is not whole",
     read(tr('100 newfstatat(AT_FDCWD, "../rsmod-build-scripts/heavy.py", {st_mode=S_IFREG}, 0) = 0'))[0] is False)
want("trace must-fail: an openat outside that worked is outside, ENOENT on another line aside",
     read(tr('100 openat(AT_FDCWD, "/home/runner/notes", O_RDONLY) = 3',
             '100 openat(AT_FDCWD, "/home/runner/gone", O_RDONLY)' + E))[1] == ["/home/runner/gone", "/home/runner/notes"])
want("trace must-fail: a lookup of ~/.claude/hooks/x that found nothing is outside (the laptop has it)",
     read(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/.claude/hooks/x", 0x7f, 0)' + E))[1] == [f"{HOME}/.claude/hooks/x"])
want("trace must-fail: a '..' path other than the heavy.py lock that found nothing is not whole",
     read(tr('100 newfstatat(AT_FDCWD, "../something-else", 0x7f, 0)' + E))[0] is False)
want("trace must-fail: another file in rsmod-build-scripts, found nothing, is not whole",
     read(tr('100 newfstatat(AT_FDCWD, "../rsmod-build-scripts/other.py", 0x7f, 0)' + E))[0] is False)
want("trace must-fail: a missing file under HOME that is no PATH command or git walk is outside",
     read(tr(f'100 openat(AT_FDCWD, "{HOME}/notes.txt", O_RDONLY)' + E))[1] == [f"{HOME}/notes.txt"])
want("trace must-fail: a missing path elsewhere outside is outside",
     read(tr('100 newfstatat(AT_FDCWD, "/srv/x", 0x7f, 0)' + E))[1] == ["/srv/x"])
want("trace must-fail: a PATH folder lookup through a laptop-only name is outside",
     ft.read_trace(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/.claude/bin/git", 0x7f, 0)' + E), R, [R], HOME,
                   {f"{HOME}/.claude/bin"}, 0, FILES)[1] == [f"{HOME}/.claude/bin/git"])
want("trace must-fail: a name in a PATH folder that is no bare command (.profile), found nothing, is outside",
     read(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/.cargo/bin/.profile", 0x7f, 0)' + E))[1] == [f"{HOME}/.cargo/bin/.profile"])
want("trace must-fail: a lookup answered EACCES (it is there) is outside, though its name holds ENOENT",
     read(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/.cargo/bin/ENOENT", 0x7f, 0) = -1 EACCES (Permission denied)'))[1]
     == [f"{HOME}/.cargo/bin/ENOENT"])
want("trace must-fail: a .git lookup in a folder that is no ancestor of a root is outside",
     read(tr(f'100 newfstatat(AT_FDCWD, "{HOME}/elsewhere/.git", 0x7f, 0)' + E))[1] == [f"{HOME}/elsewhere/.git"])
want("trace: git's walk up from the release, found nothing, at each ancestor (.git and HEAD) is nothing read",
     read(tr(*[f'100 newfstatat(AT_FDCWD, "{a}/{b}", 0x7f, 0)' + E for a in ("", "/w") for b in (".git", "HEAD")]))
     == (True, []))
want("trace must-fail: fchdir that failed ENOENT still can't be placed",
     read(tr("100 fchdir(3)" + E))[0] is False)
want("trace must-fail: an execve outside the release that ran is outside",
     read(tr('100 execve("/home/runner/.cargo/bin/git", ["git"], 0x1 /* 9 vars */) = 0'))[1] == ["/home/runner/.cargo/bin/git"])
# ---- A1 review B1 (12-24): what an honest step could do by accident, each fail closed (strace -y lines) ----
F = '{st_mode=S_IFREG|0644, st_size=10, ...}, 0) = 0'
want("trace: the tracer runs strace -f -y over %file,%process (the -y folders are what place dirfd names)",
     ft.STRACE_ARGS == ("-f", "-y", "--seccomp-bpf", "-e", "trace=%file,%process,fchdir") and "file_trace.STRACE_ARGS" in open(
         os.path.join(HERE, "ticket_checks.py"), encoding="utf-8").read())
want("trace must-fail (b): a name relative to an fd strace names (open('/') then home/...) is placed on that folder: outside",
     read(tr('100 openat(AT_FDCWD</w/release>, "/", O_RDONLY|O_CLOEXEC) = 3</>',
             f'100 newfstatat(3</>, "home/runner/.claude/x", {F}'))[1] == ["/home/runner/.claude/x"])
want("trace must-fail (b): a name relative to an fd strace can't name is not whole",
     read(tr(f'100 newfstatat(3, "home/x", {F}'))[0] is False)
want("trace: AT_FDCWD's folder (strace -y) places a relative name: inside the release is inside",
     read(tr(f'100 newfstatat(AT_FDCWD</w/release/tools>, "ci/x.py", {F}')) == (True, []))
want("trace must-fail: AT_FDCWD's folder places a '..' name: from /tmp/a, ../../home/runner/y is outside",
     read(tr(f'100 newfstatat(AT_FDCWD</tmp/a>, "../../home/runner/y", {F}'))[1] == ["/home/runner/y"])
want("trace must-fail (f): a thread's chdir moves its process (CLONE_FS): the other thread's '..' name is placed there",
     read(tr('100 clone3({flags=CLONE_VM|CLONE_FS|CLONE_FILES|CLONE_THREAD, exit_signal=0}, 88) = 101',
             '101 chdir("/tmp/a/b") = 0', '100 mkdir("../../../home/runner/q", 0777) = 0'))[1] == ["/home/runner/q"])
want("trace: a child process starts in its parent's folder (vfork), so its '..' name is placed there",
     read(tr('100 chdir("/tmp/a/b") = 0', '100 vfork() = 102', '102 mkdir("../../c", 0777) = 0')) == (True, []))
want("trace must-fail (c): rename's SECOND path is judged (a fake moved onto a trace file)",
     read(tr('100 rename("/tmp/fake", "/t/ticket-checks/.trace/content_steps.trace") = 0'))[1]
     == ["/t/ticket-checks/.trace/content_steps.trace"])
want("trace must-fail (c): renameat2's and linkat's second paths, on their own fds, are judged",
     read(tr('100 renameat2(AT_FDCWD</tmp>, "x", 5</t/ticket-checks/.trace>, "c.trace", 0) = 0',
             '100 linkat(AT_FDCWD</tmp>, "y", 6</srv>, "z", 0) = 0'))[1] == ["/srv/z", "/t/ticket-checks/.trace/c.trace"])
want("trace must-fail (c): link's FIRST path outside (a hard link to a file outside) is outside",
     read(tr('100 link("/home/runner/secret", "/tmp/s") = 0'))[1] == ["/home/runner/secret"])
want("trace must-fail (a): a link made during the run to / then read through: judged where it leads",
     read(tr('100 symlink("/", "/tmp/r") = 0', f'100 newfstatat(AT_FDCWD</w/release>, "/tmp/r/home/runner/.claude/x", {F}'))[1]
     == ["/home/runner/.claude/x"])
want("trace must-fail (a): a link made to a folder outside is outside at once",
     read(tr('100 symlink("/home/runner/secret", "/tmp/s") = 0'))[1] == ["/home/runner/secret"])
want("trace must-fail (a): a relative link text is read from the link's own folder (not the caller's cwd)",
     read(tr('100 chdir("/tmp/a/b") = 0', '100 symlink("../../home/runner", "/tmp/a/l") = 0'))[1] == ["/home/runner"])
want("trace must-fail (a): a link inside the release to outside, then a chdir through it, is outside",
     read(tr(f'100 symlink("/srv", "{R}/l") = 0', f'100 chdir("{R}/l/x") = 0'))[1] == ["/srv", "/srv/x"])
want("trace must-fail: an open judged by its answer too: a /tmp name that strace -y says is a file outside",
     read(tr('100 openat(AT_FDCWD</w/release>, "/tmp/x", O_RDONLY|O_CLOEXEC) = 3</home/runner/secret>'))[1]
     == ["/home/runner/secret"])
want("trace: an open whose answer is a system file (/etc/localtime -> /usr/share/zoneinfo) is not outside",
     read(tr('100 openat(AT_FDCWD</w/release>, "/etc/localtime", O_RDONLY|O_CLOEXEC) = 3</usr/share/zoneinfo/Etc/UTC>')) == (True, []))
want("trace must-fail: a call whose path holds '+++' is still judged (the one pass takes only whole end lines as ends)",
     read(tr(f'100 openat(AT_FDCWD, "{HOME}/a +++", O_RDONLY) = 3'))[1] == [f"{HOME}/a +++"])
want("trace: bash's <(...) opens /dev/fd/63, a pipe (no file on a disk): not outside (live run 51570175549, 24 of them)",
     read(tr('5680  openat(AT_FDCWD</w/release>, "/dev/fd/63", O_RDONLY) = 3<pipe:[39110]>',
             '5528  openat(AT_FDCWD</w/release>, "/dev/fd/63", O_RDONLY <unfinished ...>',
             '5528  <... openat resumed>)             = 3<pipe:[35770]>')) == (True, []))
for line, why in ((f'100 openat(AT_FDCWD</w/release>, "{M}/tools/ci/ticket_checks.py", O_WRONLY|O_TRUNC|O_CLOEXEC, 0666) = 3',
                   "an open for writing"),
                  (f'100 rename("/tmp/evil.py", "{M}/tools/ci/op_new.py") = 0', "a rename onto it"),
                  (f'100 unlink("{M}/tools/ci/op_new.py") = 0', "an unlink"),
                  (f'100 mkdir("{M}/tools/ci/__pycache__", 0777) = 0', "a bytecode folder made")):
    got = read(tr(line))[1]
    want(f"trace must-fail (d): {why} of main's checker files is outside", len(got) == 1 and "a write to main's checker files" in got[0])
want("trace must-fail (d): main's bytecode found and read (a planted .pyc) is outside",
     read(tr(f'100 newfstatat(AT_FDCWD</w/release>, "{M}/tools/ci/__pycache__/op_new.cpython-312.pyc", {F}',
             f'100 openat(AT_FDCWD</w/release>, "{M}/tools/ci/__pycache__/op_new.cpython-312.pyc", O_RDONLY) = 3'))[1]
     == [f"{M}/tools/ci/__pycache__/op_new.cpython-312.pyc"])
got = read(tr('101 openat(AT_FDCWD</w/release>, "/usr/lib/x", O_RDONLY) = 3', ends=False))
want("trace must-fail (e): a process that never ends in the trace (outlived the check, or strace stopped) is not whole",
     got[0] is False and any("process 101 did not end" in x for x in got[1]))
want("trace: a process killed by a signal, or a thread superseded by execve, has ended",
     read("\n".join(['100 execve("/usr/bin/python3", [...]) = 0', '101 openat(AT_FDCWD, "/usr/lib/x", O_RDONLY) = 3',
                     '102 openat(AT_FDCWD, "/usr/lib/y", O_RDONLY) = 3', "101 +++ killed by SIGKILL +++",
                     "102 +++ superseded by execve in pid 100 +++", "100 +++ exited with 0 +++"])) == (True, []))
for call in ("mount", "chroot", "pivot_root", "umount2"):
    want(f"trace must-fail: {call} is not whole", read(tr(f'100 {call}("/tmp/a", "/tmp/b") = 0'))[0] is False)
want("trace: fchdir to an fd strace names is a chdir: into /tmp it is not outside",
     read(tr('100 fchdir(3</tmp/q>) = 0', f'100 newfstatat(AT_FDCWD, "../q2", {F}')) == (True, []))
want("trace must-fail: fchdir to /etc (strace -y names it) is outside, as a chdir there is",
     read(tr('100 fchdir(3</etc>) = 0'))[1] == ["/etc"])
got = t.trace_fields('100 openat(AT_FDCWD</w/release>, "/tmp/x", O_RDONLY) = 3</srv/real>', False, ["/srv/real"])
want("record: an outside path named only in strace -y's answer still gets its line", got["outside_lines"][0].startswith("100 openat"))
want("checkers: a checker blob that changed (or can't be read) after the checks is named",
     t.changed_checkers({"a": "1", "b": "2"}, {"a": "1", "b": "3"}) == ["b"]
     and t.changed_checkers({"a": ""}, {"a": ""}) == ["a"] and t.changed_checkers({"a": "1"}, {"a": "1"}) == [])
# integ_shape (the hook's bundle_shape.py --integ) is no row of this job: it stays the laptop ticket's (review B3)
want("rows: the CI checks write exactly op_new, content_steps and cache_lints; integ_shape is never one of them",
     {r for rs in t.ROWS_OF.values() for r in rs} == {"op_new", "content_steps", "cache_lints"}
     and "integ_shape" not in t.CHECKS and set(t.ROWS_OF) == set(t.CHECKS))
off = wf.find("- name: Only main's game cache under main's keys")
want("workflow (review 4): before the game cache is restored, any ref but main holding main's key is red",
     0 <= off < wf.find("- name: Restore downloaded game cache") and "actions/caches?key=" in wf[off:off + 1200]
     and "refs/heads/main" in wf[off:off + 1200] and "exit 1" in wf[off:off + 1200]
     and "${{ steps.keys.outputs.vanilla }}" in wf[off:off + 1200] and "${{ steps.keys.outputs.packed }}" in wf[off:off + 1200])
cf = t.closure_files("op_new", here="/t/main-checkout/tools/ci")
want("closure: op_new may touch ticket_checks.py, op_new.py, their bytecode and the cache folder, nothing else of main's",
     set(cf) == {"/t/main-checkout/tools/ci/ticket_checks.py", "/t/main-checkout/tools/ci/op_new.py",
                 f"/t/main-checkout/tools/ci/__pycache__/ticket_checks.{sys.implementation.cache_tag}.pyc",
                 f"/t/main-checkout/tools/ci/__pycache__/op_new.{sys.implementation.cache_tag}.pyc",
                 "/t/main-checkout/tools/ci/__pycache__"})
want("closure: pinned per check, and every closure file is a trusted checker",
     t.CLOSURE == {"op_new": ("tools/ci/ticket_checks.py", "tools/ci/op_new.py"),
                   "content_steps": ("tools/ci/ticket_checks.py", "tools/ci/content_steps.py")}
     and all(p in t.TRUSTED for c in t.CLOSURE.values() for p in c) and ".github/workflows/ticket-checks.yml" in t.TRUSTED)
with tempfile.TemporaryDirectory() as d:
    repo = os.path.join(d, "r")
    os.makedirs(repo)
    git(repo, "init", "-q")
    git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x")
    fake_strace = os.path.join(d, "strace")
    open(fake_strace, "w").write("x")
    want("refusal: no strace", "no strace" in str(t.trace_refusal(repo, os.path.join(d, "out"), strace=os.path.join(d, "none"))))
    if os.name != "nt":
        want("refusal: an out folder under /tmp (a check may write there)",
             "out folder" in str(t.trace_refusal(repo, "/tmp/x-out", strace=fake_strace)))
        want("refusal: an out folder inside the release", "out folder" in str(t.trace_refusal(repo, os.path.join(repo, "o"), strace=fake_strace)))
        os.symlink("x", os.path.join(repo, "l"))
        git(repo, "add", "l")
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "l")
        want("refusal: a symbolic link in the commit", "symbolic link" in str(t.trace_refusal(repo, "/home/o", strace=fake_strace)))
    t.CHECKS["op_new"] = lambda root: {"op_new": (True, "fine")}
    out = os.path.join(d, "out2")
    t.main(["op_new", "--out", out], root=repo, trace=False)
    rec = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("not traced: the record says trace none and why, with its closure, tree and workflow fields",
         rec["trace"] == "none" and rec["outside"] and rec["closure"] == list(t.CLOSURE["op_new"]) and len(rec["tree"]) == 40
         and {"workflow_ref", "event", "ref", "python"} <= set(rec))
    t.CHECKS.clear()
    t.CHECKS.update(real)
    # review B1 (d): the checkers are hashed again after the last check; one that changed = every record trace none
    p0, r0, tr0 = t.provenance, t.trace_refusal, t.traced
    for second, name in (("b", "changed"), ("a", "same")):
        seq = iter([{"checkers": {"tools/ci/op_new.py": "a"}}, {"checkers": {"tools/ci/op_new.py": second}}])
        t.provenance = lambda root=".", seq=seq: dict(next(seq))
        t.trace_refusal = lambda root, out, strace=None: None
        t.traced = lambda n, root, trace_dir, **k: ({"op_new": (True, "fine")}, {"trace": "whole", "outside": []})
        try:
            o3 = os.path.join(d, "out-" + name)
            t.main(["op_new", "--out", o3], root=repo)
            rec = json.load(open(os.path.join(o3, "op_new.json"), encoding="utf-8"))
        finally:
            t.provenance, t.trace_refusal, t.traced = p0, r0, tr0
        if name == "changed":
            want("must-fail (review B1 d): a checker file changed while the checks ran = trace none, the file named",
                 rec["trace"] == "none" and any("tools/ci/op_new.py" in x and "changed" in x for x in rec["outside"]))
        else:
            want("checkers unchanged after the checks: the record keeps its whole trace", rec["trace"] == "whole" and rec["outside"] == [])
    # side by side (12-24, speed): both checks run at once; one that timed out = every record of the run trace none
    import threading
    import time
    live, peak, lock = [0], [0], threading.Lock()

    def fake(n, root, trace_dir, **k):
        with lock:
            live[0] += 1
            peak[0] = max(peak[0], live[0])
        time.sleep(0.3)
        with lock:
            live[0] -= 1
        if n == "op_new":
            return {"op_new": (False, "timed out after 1 s")}, {"trace": "none", "outside": ["(timed out)"], "stop": True}
        return ({"content_steps": (True, "ok"), "cache_lints": (True, "ok")}, {"trace": "whole", "outside": []})
    t.provenance, t.trace_refusal, t.traced = (lambda root=".": {"checkers": {"tools/ci/op_new.py": "a"}}), \
        (lambda root, out, strace=None: None), fake
    try:
        o4 = os.path.join(d, "out-side")
        t.main(["op_new", "content_steps", "--out", o4], root=repo)
        rc4 = json.load(open(os.path.join(o4, "content_steps.json"), encoding="utf-8"))
    finally:
        t.provenance, t.trace_refusal, t.traced = p0, r0, tr0
    want("checks side by side: both ran at once", peak[0] == 2)
    want("must-fail: a check that timed out beside another = the other's record trace none, the reason named",
         rc4["trace"] == "none" and any("op_new" in x and "timed out" in x for x in rc4["outside"]), str(rc4.get("outside")))
    if os.path.isfile(t.STRACE) and os.name != "nt":
        # the real thing on a runner: a check that reads only the release is whole; one that reads the home is outside
        with open(os.path.join(repo, "f.txt"), "w") as f:
            f.write("x\n")
        # main's checkers as the workflow has them: a fresh copy of the closure, no bytecode beside it
        import importlib.util
        import py_compile
        import shutil
        here2 = os.path.join(d, "main", "tools", "ci")
        os.makedirs(here2)
        for n in ("ticket_checks.py", "op_new.py"):
            shutil.copy(os.path.join(HERE, n), here2)
        res, tr1 = t.traced("op_new", repo, d, here=here2)
        want("traced (real strace): op_new on an empty repo runs in a child, its verdict read back, the trace whole",
             res["op_new"][0] is False and tr1["trace"] == "whole")
        want("traced (real strace): op_new on an empty repo touched nothing outside (the verdict, not a type)",
             tr1["outside"] == [], str(tr1["outside"][:4]))
        pyc = importlib.util.cache_from_source(os.path.join(here2, "op_new.py"))
        py_compile.compile(os.path.join(here2, "op_new.py"), cfile=pyc)
        _res, tr2 = t.traced("op_new", repo, d, here=here2)
        want("traced (real strace) must-fail (B1 d): main's bytecode there (a planted .pyc) and read is outside",
             pyc.replace(os.sep, "/") in tr2["outside"], str(tr2["outside"][:4]))
        # A1 review B1: real strace, a planted shape each; the VERDICT must be "laptop" (not whole, or outside named).
        dirs = {os.path.normpath(x) for x in os.environ.get("PATH", "").split(os.pathsep) if x}

        def real(code, name, files=()):
            script, trace = os.path.join(d, name + ".py"), os.path.join(d, name + ".trace")
            with open(script, "w", encoding="utf-8") as f:
                f.write(code)
            p = subprocess.run([t.STRACE, *ft.STRACE_ARGS, "-o", trace, sys.executable, "-I", "-B", script], cwd=repo,
                               capture_output=True, text=True, timeout=120)
            text = open(trace, encoding="utf-8", errors="replace").read()
            return text, ft.read_trace(text, repo, [repo, d], os.path.expanduser("~"), dirs, p.returncode, files)

        # should-fix 1: the shapes the typed cases pin, each also from strace's own text
        home_x = os.path.join(os.path.expanduser("~"), ".a1f-probe-moved")
        _, got = real(f"import os\nsrc = os.path.join({d!r}, 'mv')\nopen(src, 'w').close()\nos.rename(src, {home_x!r})\n"
                      f"os.rename({home_x!r}, src)\n", "rename")
        want("real strace must-fail: rename's SECOND path (a file moved into the home) is outside", home_x in got[1], str(got[1][:4]))
        _, got = real(f"import os\nsrc = os.path.join({d!r}, 'ln')\nopen(src, 'w').close()\na = os.open({d!r}, os.O_RDONLY)\n"
                      f"b = os.open(os.path.expanduser('~'), os.O_RDONLY)\nos.link('ln', '.a1f-probe-link', src_dir_fd=a, dst_dir_fd=b)\n"
                      f"os.unlink('.a1f-probe-link', dir_fd=b)\n", "linkat")
        want("real strace must-fail: linkat's second path, on its own dirfd (the home), is outside",
             os.path.join(os.path.expanduser("~"), ".a1f-probe-link") in got[1], str(got[1][:4]))
        closure = os.path.join(tempfile.mkdtemp(), "op_new.py")
        open(closure, "w").close()
        _, got = real(f"open({closure!r}, 'a').write('# x')\n", "closure_write", files=(closure,))
        want("real strace must-fail: a write onto a closure file (main's checker) is outside, by name",
             f"(a write to main's checker files: {closure})" in got[1], str(got[1][:4]))
        _, got = real("import os\nos.fchdir(os.open('/etc', os.O_RDONLY))\n", "fchdir")
        want("real strace must-fail: fchdir(3</etc>), the folder strace -y names, is outside", "/etc" in got[1], str(got[1][:4]))

        text, clean = real("open('f.txt').read()\n", "clean")
        want("real strace: a script that reads only the release is whole with nothing outside", clean == (True, []), str(clean[1][:4]))
        _, got = real("import os\ntry:\n    open('/var/lib/dpkg/status').read()\nexcept OSError:\n    pass\n", "plain")
        want("real strace must-fail: a planted read outside (/var/lib/dpkg/status) is outside", "/var/lib/dpkg/status" in got[1])
        _, got = real("import os, tempfile\nl = os.path.join(tempfile.mkdtemp(), 'l')\nos.symlink('/var', l)\n"
                      "try:\n    open(l + '/lib/dpkg/status').read()\nexcept OSError:\n    pass\n", "link")
        want("real strace must-fail: a link made to /var, then read through, is outside where it leads",
             "/var/lib/dpkg/status" in got[1] and "/var" in got[1])
        _, got = real("import os\nfd = os.open('/var', os.O_RDONLY)\ntry:\n    os.stat('lib/dpkg', dir_fd=fd)\nexcept OSError:\n"
                      "    pass\n", "dirfd")
        want("real strace must-fail: a name relative to an fd of /var is placed there: outside", "/var/lib/dpkg" in got[1])
        _, got = real("import os, threading\nth = threading.Thread(target=os.chdir, args=('/var',))\nth.start()\nth.join()\n"
                      "try:\n    os.stat('lib')\nexcept OSError:\n    pass\n", "thread")
        want("real strace must-fail: a thread's chdir to /var, then a relative stat in the main thread, is outside",
             "/var" in got[1] and "/var/lib" in got[1])
        cut = "\n".join(text.splitlines()[:-2])
        want("real strace must-fail: the clean trace cut short is not whole",
             ft.read_trace(cut, repo, [repo, d], os.path.expanduser("~"), dirs, 0)[0] is False)
        # integ_shape traced (review B3): the hook's own command on this repo's tools reads the laptop's hooks: laptop.
        top = os.path.dirname(os.path.dirname(HERE))
        if os.path.isfile(os.path.join(top, "tools", "ci", "bundle_shape.py")):
            ishape = os.path.join(d, "integ.trace")
            p = subprocess.run([t.STRACE, *ft.STRACE_ARGS, "-o", ishape, sys.executable, "-I", "-B", "tools/ci/bundle_shape.py",
                                "--integ"], cwd=top, capture_output=True, text=True, timeout=600)
            w, o = ft.read_trace(open(ishape, encoding="utf-8", errors="replace").read(), top, [top],
                                 os.path.expanduser("~"), dirs, p.returncode)
            want("real strace: integ_shape (bundle_shape.py --integ) can't be a CI row: it looks in the laptop's ~/.claude",
                 any("/.claude/" in x or x.endswith("/.claude") for x in o), str(o[:6]))

here = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "ticket_checks.py"), encoding="utf-8").read()
want("no laptop paths in ticket_checks.py", "C:/" not in here and "Users" not in here and ".claude" not in here)

print(f"{len(bad)} failed")
print(f"TICKET-CHECKS-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
