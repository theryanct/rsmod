#!/usr/bin/env python3
"""What a traced check touched outside the places it may (12-24, route A / count side A1): one reader of an
`strace -f -e trace=%file,%process -o FILE` trace, for ticket_checks.py (and later ticket_rows.py).

A check runs a release's own tools. Its record stands for the laptop's run only when the run read nothing that can
differ between a runner and the laptop: the trace lists every path the process tree touched, and each must be in the
release checkout (or another named root), one of the named files (a pinned closure of main's checkers), the runner's own
system folders, or git's own settings in the home folder. Anything else is `outside`.

Fails closed: an empty trace, no exit line of the first process with the check's exit code (cut), a relative path with
`..`, or fchdir (a relative path can't be placed) = not whole. Under /proc, a process's fd, fdinfo, mem, environ, root,
cwd or map_files is outside: through those one process writes into another's pipes or memory."""
import posixpath
import re

# Outside the roots, a check may touch only these: the runner's own system, the same for any release.
SYSTEM = ("/usr/", "/lib/", "/lib64/", "/lib32/", "/bin/", "/sbin/", "/etc/", "/proc/", "/sys/", "/dev/", "/tmp/", "/run/",
          "/var/lib/crypto-config/", "/opt/hostedtoolcache/")
PROC_OTHER = {"fd", "fdinfo", "mem", "environ", "root", "cwd", "map_files"}
# git (the release's tools call it) reads its own settings from these; on the runner they are empty or the image's.
GIT_CONFIG = (".gitconfig", ".config/git/config", ".config/git/attributes", ".config/git/ignore")
LINE = re.compile(r'^(\d+)\s+(?:<\.\.\. )?(\w+)(?: resumed>|\()')
EXIT = re.compile(r'^(\d+)\s+\+\+\+ exited with (\d+) \+\+\+$')
ENOENT = re.compile(r"\) = -1 ENOENT \(No such file or directory\)$")
FIRST_STRING = re.compile(r'"((?:[^"\\]|\\.)*)"')
STAT_LIKE = {"stat", "lstat", "newfstatat", "statx", "readlink", "readlinkat", "access", "faccessat", "faccessat2",
             "getcwd", "statfs"}


def under(p, root):
    return p == root or p.startswith(root.rstrip("/") + "/")


def allowed(path, roots, home, call, files=()):
    """Whether one path a check touched is the same on the laptop and the runner (True) or could differ (False).
    roots: whole folders; files: single files (a pinned closure), each also allowed as its folder's listing."""
    p = posixpath.normpath(path)
    if call == "chdir":  # relative paths are placed under the first cwd: a check may move only inside a root, or /tmp
        return any(under(p, r) for r in roots) or p.startswith("/tmp/")
    if any(under(p, r) for r in roots) or p in files:
        return True
    if p in {posixpath.dirname(f) for f in files}:
        return True  # the import system lists the checkers' folder: its names, not another file's content
    if p.startswith("/proc/") and PROC_OTHER & set(p.split("/")[3:]):
        return False
    if p in ("/", "/usr", "/etc", "/tmp", "/proc", "/dev") or any(p.startswith(s) for s in SYSTEM):
        return True
    if p in {posixpath.join(home, g) for g in GIT_CONFIG} or p == "/etc/gitconfig":
        return True
    # An ancestor of a root or a file, looked at while a path is resolved (realpath, getcwd): no content is read.
    if call in STAT_LIKE and any(r.startswith(p.rstrip("/") + "/") for r in (*roots, *files)):
        return True
    return False


def read_trace(text, cwd, roots, home, path_dirs, rc, files=(), exists=posixpath.exists):
    """(whole, [what could differ]) from an `strace -f -o` file."""
    lines = text.splitlines()
    if not lines:
        return False, ["(empty trace)"]
    first = lines[0].split(" ", 1)[0]
    if not any((m := EXIT.match(x)) and m.group(1) == first and int(m.group(2)) == rc for x in lines):
        return False, ["(no exit line of the check's own process with its exit code: the trace is cut)"]
    outside, whole = set(), True  # not whole: still read to the end, so the record lists everything it saw
    # A call is judged with its answer: an `<unfinished ...>` half waits for its pid's `<... call resumed>` half.
    calls, pending = [], {}
    for line in lines:
        m = LINE.match(line)
        if not m:
            continue
        pid, call = m.group(1), m.group(2)
        if " resumed>" in line[:60]:
            head = pending.pop((pid, call), None)
            if head is not None:
                calls.append((head, line))
            continue
        if line.rstrip().endswith("<unfinished ...>"):
            pending[(pid, call)] = line
        else:
            calls.append((line, line))
    calls += [(x, x) for x in pending.values()]  # never resumed (the process ended): judged without an answer
    for line, answer in calls:
        m = LINE.match(line)
        call = m.group(2)
        if call != "fchdir" and ENOENT.search(answer.rstrip()):
            continue  # nothing at that path: nothing was read or run from it (a PATH walk, git's search for .git)
        if call == "fchdir":
            whole = False
            outside.add("(fchdir: relative paths can't be placed)")
            continue
        s = FIRST_STRING.search(line[m.end():])
        if not s or not s.group(1):
            continue
        p = s.group(1)
        if call in ("execve", "execveat") and posixpath.dirname(p) in path_dirs and not exists(p):
            continue  # a program looked for along PATH and not there: nothing was read or run
        if not p.startswith("/"):
            if ".." in p.split("/"):
                whole = False
                outside.add(f"(a relative path with '..': {p[:120]})")
                continue
            if call in ("execve", "execveat") and "/" not in p:
                continue
            p = posixpath.join(cwd, p)  # every chdir target is itself checked, so the cwd is an allowed folder
        if not allowed(p, roots, home, call, files):
            outside.add(posixpath.normpath(p))
    return whole, sorted(outside)
