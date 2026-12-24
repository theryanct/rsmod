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
ENOENT = re.compile(r"\)\s+= -1 ENOENT \(No such file or directory\)$")  # strace pads the answer column with spaces
# Names that exist only on the laptop: a path through one is outside even when it is not there (then the laptop's
# answer differs): the hooks and settings, the build scripts, the wiki cache, game work, the symbols and records folder.
LAPTOP_ONLY = {".claude", "rsmod-build-scripts", "wiki-cache", "game-work", ".data"}
COMMAND = re.compile(r"[A-Za-z0-9][A-Za-z0-9._+-]*")
# (c) tools/rail/check.sh, line 27: `if [ -z "${HEAVY_HELD:-}" ] && [ -f "$heavy" ]; then exec "$py" "$heavy" --wait 900
# bash tools/rail/check.sh "$@"; fi`. With heavy.py there, the same check.sh re-runs itself under the lock with the
# same arguments (HEAVY_HELD set, so the test is not taken again); without it, it runs on at once. Either way the same
# lines judge: only when they run differs. Through the lock the laptop can also end with no verdict (75: not its turn in
# 15 minutes; 3: stopped for memory), never with another pass: a runner without it can't pass what the laptop would
# fail. Its absence cannot change a verdict. Exactly this path; any other `..` is not forgiven.
HEAVY_LOCK = "../rsmod-build-scripts/heavy.py"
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
        return any(under(p, r) for r in roots) or under(p, "/tmp")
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


def read_trace(text, cwd, roots, home, path_dirs, rc, files=()):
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
    # (12-24) A process's own working folder, once it moved there itself (its own chdir, answered 0; a subprocess's
    # cwd= is such a chdir): its relative paths, `..` ones too, are placed there. A process that never moved itself is
    # placed under the check's cwd as before, and its `..` paths stay outside (its folder came from a parent: unknown).
    own_cwd = {}
    for line, answer in calls:
        m = LINE.match(line)
        call = m.group(2)
        here = own_cwd.get(m.group(1))  # where this call starts (a chdir is judged from where it starts, too)
        if call == "chdir":
            s = FIRST_STRING.search(line[m.end():])
            if s and s.group(1) and re.search(r"\)\s+= 0$", answer.rstrip()):
                base = own_cwd.get(m.group(1))
                if s.group(1).startswith("/") or base:
                    own_cwd[m.group(1)] = posixpath.normpath(posixpath.join(base or "/", s.group(1)))
        if call == "fchdir":
            whole = False
            outside.add("(fchdir: relative paths can't be placed)")
            continue
        s = FIRST_STRING.search(line[m.end():])
        if not s or not s.group(1):
            continue
        p = s.group(1)
        missing = bool(ENOENT.search(answer.rstrip()))
        if not p.startswith("/") and here and not (missing and p == HEAVY_LOCK):
            p = posixpath.join(here, p)  # placed in the process's own folder, then judged as any absolute path
        if not p.startswith("/"):
            if missing and p == HEAVY_LOCK:
                continue  # the laptop's one-at-a-time lock, absent here: see HEAVY_LOCK
            if ".." in p.split("/"):
                whole = False
                outside.add(f"(a relative path with '..': {p[:120]})")
                continue
            if call in ("execve", "execveat") and "/" not in p:
                continue
            p = posixpath.join(cwd, p)  # every chdir target is itself checked, so the cwd is an allowed folder
        p = posixpath.normpath(p)
        if own_fd(p, m.group(1), call):
            continue
        if allowed(p, roots, home, call, files):
            continue
        if missing and forgiven(p, call, roots, path_dirs):  # judged by the answer only, never by this machine's files
            continue
        outside.add(p)
    return whole, sorted(outside)


OWN_FD = re.compile(r"^/proc/(\d+)/fd(?:/(?:\d+|(?:pipe|socket):\[\d+\]))?$")


def own_fd(p, pid, call):
    """(d, 12-24) A process reading the links of its OWN fd folder: readlink of /proc/<its pid>/fd, of one fd there, or
    of the link text that answer gave (pipe:[N], read as a relative name: there is none). It learns only which of its
    own pipes it holds; another pid's fd folder, any other call, or anything else under /proc/<pid> stays outside.
    Also its own fd folder LISTED by name, /proc/self/fd opened (python's subprocess closing its fds: names only)."""
    if call in ("openat", "open") and p == "/proc/self/fd":
        return True
    if call not in ("readlink", "readlinkat"):
        return False
    m = OWN_FD.match(p)
    return bool(m) and m.group(1) == pid


def forgiven(p, call, roots, path_dirs):
    """A lookup outside that found nothing, in a NAMED shape only (manager 12-24): anything else that found nothing
    stays outside, because on the laptop it may find something and the check take another branch there."""
    if LAPTOP_ONLY & set(p.split("/")):
        return False
    d, b = posixpath.dirname(p), posixpath.basename(p)
    if (call in ("execve", "execveat") or call in STAT_LIKE) and d in path_dirs and COMMAND.fullmatch(b):
        return True  # (a) a bare command name looked for in a PATH folder (the shell's or git's own PATH walk)
    if call in STAT_LIKE and b in (".git", "HEAD") and any(under(r, d) for r in roots):
        return True  # (b) git's upward walk for a repository from inside a root: the root's ancestors, up to /
    if call == "statfs" and p == "/selinux":
        return True  # (e) libselinux's probe for its old mount point (coreutils asking whether SELinux is on): not there
    return False
