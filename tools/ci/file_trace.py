#!/usr/bin/env python3
"""What a traced check touched outside the places it may (12-24, route A / count side A1): one reader of an
`strace -f -y --seccomp-bpf -e trace=%file,%process,fchdir -o FILE` trace (STRACE_ARGS), for ticket_checks.py and ticket_rows.py.

WHAT THE TRACE IS FOR, AND WHAT IT IS NOT (A1 review, 12-24). It is a DIFFERENCE DETECTOR for honest code: a check's
record stands for the laptop's run only when the run read nothing that can differ between a runner and the laptop (a
check that depends on something only the laptop has: its home, the live checkout, the Wiki cache, the hooks). It is NOT
a containment of a hostile release: the release's own code already prints its own verdict inside main's checkers, on
the laptop as well, so a release that means to lie needs no trick here. NOT BOUNDED, the same as on the laptop: a tool
that hides from the trace on purpose (connect() to a socket such as /var/run/docker.sock, io_uring, fd passing, killing
or detaching strace, a process that outlives the job's checks and rewrites the job's files), and what differs without a
file (os.name, the environment such as GITHUB_*, the CPU count, the network, and the contents of /etc, /usr, /proc,
/sys, /opt/hostedtoolcache and of a ~/.gitconfig that is read). Also not followed: a link the run made and then
renamed (the new name is not known as a link); a link that was there before the run, seen only at an open (by the real
path in its answer), not at a stat or an exec; a child that makes no traced call before strace stops is not seen.
What an HONEST step could do by accident is closed, each fail closed:
  - every path argument is judged: both paths of rename/link, a symlink's text and its name;
  - a dirfd-relative name is placed on the fd's folder, which strace -y prints (a dirfd it can't name = not whole), and
    AT_FDCWD's folder is the caller's cwd at that call (threads share it: a thread's chdir moves its process);
  - an open is judged by its answer too (the real path strace -y prints), so a link it went through shows;
  - a symbolic link made during the run: a path through it is judged where it leads; a link to outside is outside;
  - main's checker files (the closure) may be read, never written; their bytecode only looked for (a .pyc found and
    read = outside);
  - every process of the tree ends in the trace (an untraced survivor or a detach = not whole), and the first one ends
    with the check's own exit code (else the trace is cut);
  - mount, umount, chroot, pivot_root = not whole; fchdir to an fd strace can't name = not whole; a relative path with
    `..` from a folder that can't be told = not whole.
Allowed outside the roots: the runner's system folders, git's settings in the home folder, and lookups that found
nothing in a NAMED shape (forgiven). Under /proc, a process's fd, fdinfo, mem, environ, root, cwd or map_files is outside."""
import posixpath
import re

# Every tracer of a ticket row runs strace with exactly these. --seccomp-bpf (12-24, speed): the kernel stops the
# traced process only at the calls -e names, not at every read, write or mmap that strace would print nothing for; the
# trace text is the same, so no verdict can depend on it (the real-strace cases below the reader's tests show that).
# fchdir is named on its own: it takes an fd, so %file leaves it out (a real-strace case found it missing, 12-24), and
# a move by fd must be judged as a chdir is.
STRACE_ARGS = ("-f", "-y", "--seccomp-bpf", "-e", "trace=%file,%process,fchdir")

# Outside the roots, a check may touch only these: the runner's own system, the same for any release.
SYSTEM = ("/usr/", "/lib/", "/lib64/", "/lib32/", "/bin/", "/sbin/", "/etc/", "/proc/", "/sys/", "/dev/", "/tmp/", "/run/",
          "/var/lib/crypto-config/", "/opt/hostedtoolcache/")
PROC_OTHER = {"fd", "fdinfo", "mem", "environ", "root", "cwd", "map_files"}
# git (the release's tools call it) reads its own settings from these; on the runner they are empty or the image's.
GIT_CONFIG = (".gitconfig", ".config/git/config", ".config/git/attributes", ".config/git/ignore")
LINE = re.compile(r'^(\d+)\s+(?:<\.\.\. )?(\w+)(?: resumed>|\()')
EXIT = re.compile(r'^(\d+)\s+\+\+\+ exited with (\d+) \+\+\+$')
# How a traced process ends in the trace; a pid that never gets one of these was not traced to its end.
ENDED = re.compile(r'^(\d+)\s+\+\+\+ (?:exited with \d+|killed by \w+(?: \(core dumped\))?|superseded by execve\b.*) \+\+\+$')
PID = re.compile(r'^(\d+)\s')
ENOENT = re.compile(r"\)\s+= -1 ENOENT \(No such file or directory\)$")  # strace pads the answer column with spaces
OK = re.compile(r"\)\s+= 0$")
FD_ANSWER = re.compile(r"\)\s+= \d+<((?:[^>\\]|\\.)*)>$")  # strace -y: an open's answer names the real file
FD_START = re.compile(r"\)\s+= \d+<")  # an fd answer with a name: FD_ANSWER must then read it
CHILD = re.compile(r"\)\s+= (\d+)$")
DIRFD = re.compile(r'^(AT_FDCWD|-?\d+)(?:<((?:[^>\\]|\\.)*)>)?$')
# Names that exist only on the laptop: a path through one is outside even when it is not there (then the laptop's
# answer differs): the hooks and settings, the build scripts, the wiki cache, game work, the symbols and records folder.
LAPTOP_ONLY = {".claude", "rsmod-build-scripts", "wiki-cache", "game-work", ".data"}
COMMAND = re.compile(r"[A-Za-z0-9][A-Za-z0-9._+-]*")
# (c) tools/rail/check.sh, line 27: `if [ -z "${HEAVY_HELD:-}" ] && [ -f "$heavy" ]; then exec "$py" "$heavy" --wait 900
# bash tools/rail/check.sh "$@"; fi`. With heavy.py there, the same check.sh re-runs itself under the lock with the
# same arguments (HEAVY_HELD set, so the test is not taken again); without it, it runs on at once. Either way the same
# lines judge: only when they run differs. Through the lock the laptop can also end with no verdict (75: not its turn in
# 15 minutes; 3: stopped for memory), never with another pass: a runner without it can't pass what the laptop would
# fail. Its absence cannot change a verdict. Exactly this path, as written; any other `..` is not forgiven.
HEAVY_LOCK = "../rsmod-build-scripts/heavy.py"
# (f) A bare command that may be missing from every PATH folder, by name only: tools/rail/check.sh line 16, `if command
# -v cygpath ...; then LOCAL_CHECK_BASH="$(cygpath -m "$BASH")"; else LOCAL_CHECK_BASH="$BASH"; fi`. On the laptop it is
# there (Git Bash) and changes only how the same bash's path is written for Windows Python; no verdict reads it. It is
# the laptop's OS branch, one of the differences without a file (os.name) the docstring lists.
EVERYWHERE_MISSING = {"cygpath"}
FIRST_STRING = re.compile(r'"((?:[^"\\]|\\.)*)"')
STAT_LIKE = {"stat", "lstat", "newfstatat", "statx", "readlink", "readlinkat", "access", "faccessat", "faccessat2",
             "getcwd", "statfs"}
# Which arguments are paths: (index of the dirfd or None, index of the name). The first argument of each *at call is a
# dirfd; the rest name their own. A call not listed: its first string, placed as a plain path (as before).
AT_FIRST = {"openat", "openat2", "newfstatat", "fstatat64", "statx", "faccessat", "faccessat2", "readlinkat", "mkdirat",
            "mknodat", "unlinkat", "fchmodat", "fchmodat2", "fchownat", "utimensat", "futimesat", "execveat",
            "name_to_handle_at", "open_tree", "getxattrat", "setxattrat", "listxattrat", "removexattrat"}
PATHS = {"rename": ((None, 0), (None, 1)), "link": ((None, 0), (None, 1)),
         "renameat": ((0, 1), (2, 3)), "renameat2": ((0, 1), (2, 3)), "linkat": ((0, 1), (2, 3)),
         "symlink": ((None, 1),), "symlinkat": ((1, 2),), "inotify_add_watch": ((None, 1),), "fanotify_mark": ((3, 4),),
         "readlink": ((None, 0),)}
LINK_TEXT = {"symlink": 0, "symlinkat": 0}  # the link's text: where a path through the new link leads
NOT_WHOLE = {"mount", "umount", "umount2", "chroot", "pivot_root", "move_mount", "fsmount", "fsopen", "fspick"}
FORKS = {"clone", "clone3", "fork", "vfork"}
# Calls that change the file named (the new name, for rename and link: both, for rename).
WRITES = {"unlink", "unlinkat", "rmdir", "mkdir", "mkdirat", "mknod", "mknodat", "rename", "renameat", "renameat2", "link",
          "linkat", "symlink", "symlinkat", "truncate", "chmod", "fchmodat", "fchmodat2", "chown", "lchown", "fchownat",
          "utime", "utimes", "utimensat", "futimesat", "setxattr", "lsetxattr", "removexattr", "lremovexattr", "creat"}
WRITE_FLAGS = re.compile(r"\bO_(?:WRONLY|RDWR|CREAT|TRUNC|APPEND)\b")


def norm(p):
    """posixpath.normpath, with POSIX's kept leading `//` folded to one: a link to / made `//home/...` (a path the
    kernel reads as /home/...)."""
    p = posixpath.normpath(p)
    return "/" + p.lstrip("/") if p.startswith("//") else p


def under(p, root):
    return p == root or p.startswith(root.rstrip("/") + "/")


def allowed(path, roots, home, call, files=()):
    """Whether one path a check touched is the same on the laptop and the runner (True) or could differ (False).
    roots: whole folders; files: single files (a pinned closure), each also allowed as its folder's listing."""
    p = norm(path)
    if call in ("chdir", "fchdir"):  # a check may move only inside a root, or /tmp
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


def args_of(head):
    """The top-level arguments of a call's first line, as strace wrote them (strings still quoted, -y's <...> kept)."""
    s = head[head.index("(") + 1:]
    if s.endswith(" <unfinished ...>"):
        s = s[:-len(" <unfinished ...>")]
    out, cur, depth, i = [], [], 0, 0
    while i < len(s):
        c = s[i]
        if c == '"' or (c == "<" and cur and (cur[-1].isalnum() or cur[-1] == "_")):
            end = '"' if c == '"' else ">"
            j = i + 1
            while j < len(s) and s[j] != end:
                j += 2 if s[j] == "\\" else 1
            cur.append(s[i:j + 1])
            i = j + 1
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            if depth == 0:
                break
            depth -= 1
        if c == "," and depth == 0:
            out.append("".join(cur).strip())
            cur = []
        else:
            cur.append(c)
        i += 1
    if "".join(cur).strip():
        out.append("".join(cur).strip())
    return out


# The fast path (12-24, speed: 4.8 M lines in content_steps' trace): the first one or two arguments of the common
# calls, read by one regex instead of args_of's character loop. Only the arguments the judge reads are taken; a line it
# does not match, and every call with a second path or a link text (PATHS, LINK_TEXT, fchdir), goes to args_of.
FAST_AT = re.compile(r'^\d+\s+\w+\(((?:AT_FDCWD|-?\d+)(?:<(?:[^>\\]|\\.)*>)?), ("(?:[^"\\]|\\.)*")[,)]')
FAST_ONE = re.compile(r'^\d+\s+\w+\(("(?:[^"\\]|\\.)*")[,)]')


def fast_args(line, call):
    """args_of(line)'s first arguments for a call whose judged arguments are exactly those, or None."""
    if call in PATHS or call in LINK_TEXT or call == "fchdir":
        return None
    m = (FAST_AT if call in AT_FIRST else FAST_ONE).match(line)
    return list(m.groups()) if m else None


def quoted(tok):
    """The text of a token that is exactly one quoted string (escapes kept), else None."""
    m = FIRST_STRING.fullmatch(tok or "")
    return m.group(1) if m else None


def read_trace(text, cwd, roots, home, path_dirs, rc, files=()):
    """(whole, [what could differ]) from an `strace` file written with STRACE_ARGS."""
    lines = text.splitlines()
    if not lines:
        return False, ["(empty trace)"]
    first = lines[0].split(" ", 1)[0]
    # ONE pass over the lines (12-24, speed): the pids seen, the ends, the first process's exit code, and the calls
    # paired with their answers. An `<unfinished ...>` half waits for its pid's `<... call resumed>` half.
    seen, ended, cut = set(), set(), True
    calls, pending = [], {}
    for line in lines:
        m = PID.match(line)
        if not m:
            continue
        seen.add(m.group(1))
        e = ENDED.match(line) if line.endswith("+++") else None
        if e:  # only a whole end line (a call whose path holds "+++" is still a call)
            ended.add(e.group(1))
            x = EXIT.match(line)
            if x and x.group(1) == first and int(x.group(2)) == rc:
                cut = False
            continue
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
    if cut:
        return False, ["(no exit line of the check's own process with its exit code: the trace is cut)"]
    outside, whole = set(), True  # not whole: still read to the end, so the record lists everything it saw
    for p in sorted(seen - ended, key=int):
        whole = False
        outside.add(f"(process {p} did not end in the trace: it outlived the check, or strace stopped tracing it)")
    # The working folder, per group of threads that share it (CLONE_FS): told by strace -y on every *at call (AT_FDCWD's
    # folder), by an answered chdir/fchdir, and given to a new process by its parent. Unknown: relative paths are placed
    # under the check's cwd, and their `..` ones stay outside (where they lead can't be told).
    group, gcwd, links, files_d = {}, {}, {}, {posixpath.dirname(f) for f in files}
    misses, found = [], {}  # (a) PATH lookups that found nothing, judged at the end against what each pid found

    def g(pid):
        return group.setdefault(pid, pid)

    def through(p):
        """A path through a link the run made, as where it leads (links of links too, to a depth of 20)."""
        for _ in range(20):
            hit = next((L for L in sorted(links, key=len, reverse=True) if p.startswith(L + "/")), None)
            if hit is None:
                return p
            p = norm(links[hit] + p[len(hit):])
        return p

    def place(raw, fd, pid, missing):
        """(absolute path, None) or (None, note); (None, None) = nothing to judge."""
        d = DIRFD.match(fd) if fd is not None else None
        if d and d.group(1) == "AT_FDCWD" and d.group(2) is not None:
            gcwd[g(pid)] = d.group(2)  # strace -y: the caller's cwd at this call, whatever the path
        if raw.startswith("/"):
            return through(norm(raw)), None
        if missing and raw == HEAVY_LOCK:
            return None, None  # the laptop's one-at-a-time lock, absent here: see HEAVY_LOCK
        base = None
        if fd is not None:
            if d and d.group(2) is not None:
                base = d.group(2)
            elif d and d.group(1) == "AT_FDCWD":
                base = gcwd.get(g(pid))
            else:
                return None, f"(a name relative to a folder strace can't name: {fd} {raw[:100]})"
        else:
            base = gcwd.get(g(pid))
        if base is not None:
            return through(norm(posixpath.join(base, raw))), None
        if ".." in raw.split("/"):
            return None, f"(a relative path with '..': {raw[:120]})"
        return through(norm(posixpath.join(cwd, raw))), None

    def judge(p, pid, call, missing, write):
        if call in ("chdir", "fchdir"):  # a move: only into a root or /tmp (never main's checkout: names placed wrongly)
            if not allowed(p, roots, home, call, files):
                outside.add(p)
            return
        if own_fd(p, pid, call):
            return
        if p in files or p in files_d:
            if write:
                outside.add(f"(a write to main's checker files: {p})")
            elif "/__pycache__" in p and not missing and p in files:
                outside.add(p)  # main's bytecode found and read: it is not the checked source
            return
        if allowed(p, roots, home, call, files):
            return
        if missing and forgiven_now(p, call, roots):
            return
        if missing and shape_a(p, call, path_dirs):
            misses.append((pid, p, at[0]))
            return
        outside.add(p)

    at = [0]  # the index of the call being judged: a miss is forgiven only by a find AFTER it
    for i, (line, answer) in enumerate(calls):
        at[0] = i
        m = LINE.match(line)
        pid, call = m.group(1), m.group(2)
        ans = answer.rstrip()
        missing = bool(ENOENT.search(ans))
        if call in NOT_WHOLE:
            whole = False
            outside.add(f"({call}: the file tree itself can change)")
            continue
        if call in FORKS:
            c = CHILD.search(ans)
            if c:
                kid = c.group(1)
                if "CLONE_FS" in line:
                    group[kid] = g(pid)
                elif g(pid) in gcwd:
                    group.setdefault(kid, kid)
                    gcwd.setdefault(g(kid), gcwd[g(pid)])
            continue
        args = fast_args(line, call) or args_of(line)
        if call == "fchdir":
            d = DIRFD.match(args[0]) if args else None
            if not d or d.group(2) is None:
                whole = False
                outside.add("(fchdir: relative paths can't be placed)")
                continue
            target = through(norm(d.group(2)))
            judge(target, pid, "fchdir", missing, False)
            if OK.search(ans):
                gcwd[g(pid)] = target
            continue
        if call in PATHS:
            spec = PATHS[call]
        elif call in AT_FIRST:
            spec = ((0, 1),)
        elif args and quoted(args[0]) is not None:
            spec = ((None, 0),)
        else:  # not a call this reader knows: its first string, as before (fail closed: judged as a path)
            s = FIRST_STRING.search(line[m.end():])
            args, spec = ([f'"{s.group(1)}"'], ((None, 0),)) if s else ([], ())
        write = call in WRITES or (call in ("open", "openat", "openat2") and bool(WRITE_FLAGS.search(line)))
        # a chdir sets the folder only from a place that can be told (an absolute path, or a folder already known)
        known = call == "chdir" and bool(args) and (str(quoted(args[0]) or "").startswith("/") or g(pid) in gcwd)
        placed = []
        for k, (fi, pi) in enumerate(spec):
            raw = quoted(args[pi]) if pi < len(args) else None
            if raw is None and pi < len(args) and args[pi].startswith('"'):  # a string strace cut short ("..."...)
                whole = False
                outside.add(f"(a path strace did not print whole: {args[pi][:120]})")
                continue
            if not raw:
                continue
            if call in ("execve", "execveat") and "/" not in raw:
                continue
            fd = args[fi] if fi is not None and fi < len(args) else None
            p, note = place(raw, fd, pid, missing)
            if note:
                whole = False
                outside.add(note)
                continue
            if p is None:
                continue
            # rename: both names change; link: the new one; a symlink: its name (its text is judged below)
            w = write and (call not in ("link", "linkat") or k == 1)
            judge(p, pid, "chdir" if call == "chdir" else call, missing, w)
            placed.append(p)
            if call == "chdir" and known and OK.search(ans):
                gcwd[g(pid)] = p
        if call in LINK_TEXT and placed and OK.search(ans):
            text = quoted(args[LINK_TEXT[call]]) if args else None
            if text:
                to = through(norm(text if text.startswith("/") else posixpath.join(posixpath.dirname(placed[0]), text)))
                links[placed[0]] = to
                judge(to, pid, call, False, False)
        opens = call in ("open", "openat", "openat2", "creat", "open_tree")
        fa = FD_ANSWER.search(ans) if opens else None
        if opens and fa is None and FD_START.search(ans):  # review should-fix 2: an answer it can't read = not whole
            whole = False
            outside.add(f"(an open's answer that strace -y named but can't be read here: {ans.strip()[-160:]})")
        # An answer that is no file (bash's <(...) opens /dev/fd/63 = pipe:[N]; socket:[N], anon_inode:...) names
        # nothing on a disk: only a path is judged.
        if fa and fa.group(1).startswith("/") and not any(own_fd(p, pid, call) for p in placed):
            judge(norm(fa.group(1)), pid, call, False, write)
        if call in ("execve", "execveat", *STAT_LIKE) and OK.search(ans) and placed:
            for p in placed:  # (a) a find counts only in a PATH folder (review should-fix 4)
                if posixpath.dirname(p) in path_dirs:
                    found.setdefault((pid, posixpath.basename(p)), []).append(i)
    for pid, p, i in misses:  # (a): only when the same process LATER found that name in another PATH folder
        b = posixpath.basename(p)
        if not any(j > i for j in found.get((pid, b), ())) and b not in EVERYWHERE_MISSING:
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


def shape_a(p, call, path_dirs):
    """(a) A bare command name looked for in a PATH folder (the shell's or git's own PATH walk). Forgiven only when the
    same process then finds that name in another PATH folder (A1 review 5): a command missing from EVERY folder may be
    there on the laptop, and the check take another branch there."""
    if LAPTOP_ONLY & set(p.split("/")):
        return False
    d, b = posixpath.dirname(p), posixpath.basename(p)
    return (call in ("execve", "execveat") or call in STAT_LIKE) and d in path_dirs and bool(COMMAND.fullmatch(b))


def forgiven_now(p, call, roots):
    """A lookup outside that found nothing, in a NAMED shape only (manager 12-24): anything else that found nothing
    stays outside, because on the laptop it may find something and the check take another branch there."""
    if LAPTOP_ONLY & set(p.split("/")):
        return False
    d, b = posixpath.dirname(p), posixpath.basename(p)
    if call in STAT_LIKE and b in (".git", "HEAD") and any(under(r, d) for r in roots):
        return True  # (b) git's upward walk for a repository from inside a root: the root's ancestors, up to /
    if call == "statfs" and p == "/selinux":
        return True  # (e) libselinux's probe for its old mount point (coreutils asking whether SELinux is on): not there
    return False


def forgiven(p, call, roots, path_dirs, found=True):
    """The named shapes together (kept for callers and tests): (a) needs [found], whether the same process then found
    the name in another PATH folder."""
    return forgiven_now(p, call, roots) or (found and shape_a(p, call, path_dirs))
