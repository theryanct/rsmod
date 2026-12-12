#!/usr/bin/env python3
"""S1 RUNNER (R3, v8 §4 "Prepush runs S1"): run the local static check (tools/rail/check.sh --changed)
for the committed HEAD of the current worktree, in ONE shared runner checkout that holds the only
game-cache copy, one run at a time across workers. prepush.sh calls it.

  python -I tools/rail/s1_runner.py --base <ref>      (from inside the worker's worktree)

Steps, each failing closed (exit 1, "S1-RUNNER ISSUES: ..."):
  1. Worker: resolve HEAD and <base> to literal shas (an empty or unresolvable base is ISSUES, never a
     narrower run); tracked changes not committed are ISSUES (S1 checks what gets pushed), untracked
     files only warn; a commit without tools/rail/check.sh or tools/ci/local_check.py is ISSUES
     ("merge origin/main first").
  2. Lock (one S1 at a time, low memory): a lock directory holding owner.json (pid, start, worktree).
     Stale when that pid is dead or the lock is older than S1_LOCK_STALE seconds (600). Waiting longer
     than S1_LOCK_TIMEOUT (900) is ISSUES. Released on exit, Ctrl-C and SIGTERM.
  3. Runner guards, before every run: the runner's real path is neither the live checkout nor under
     it; its .data/cache/vanilla is not a link or junction.
  4. Reset at the start: stale index.lock removed, `checkout --detach --force <sha>`,
     `clean -ffdx -e .data/cache/vanilla`, submodules when .gitmodules exists. The runner is created
     on first use as `git worktree add --detach` of the worker's repository (shared objects).
  5. Cache: copied (never linked) from RSMOD_CACHE when the runner has none or the source changed
     (a stamp of names, sizes and mtimes), copy-then-rename. The source is only read.
  6. `bash tools/rail/check.sh --changed <base sha>` in the runner: the worker's own version of S1.

Paths (env overrides, used by the fixtures): S1_RUNNER (~/code/rsmod-s1-runner), S1_LOCK
(~/code/rsmod-s1.lock), RSMOD_CACHE (~/code/rsmod-cache/vanilla, a read-only snapshot), S1_LIVE
(~/code/rsmod, the live checkout the runner must never be inside).
"""
import hashlib
import json
import os
import shutil
import signal
import stat
import subprocess
import sys
import time

HOME = os.path.expanduser("~")
CACHE_REL = os.path.join(".data", "cache", "vanilla")
STAMP = ".s1-source-stamp"


def env_path(name, default):
    return os.path.abspath(os.environ.get(name) or os.path.join(HOME, *default.split("/")))


class Issues(Exception):
    pass


def git(cwd, *args, check=True):
    r = subprocess.run(["git", "-C", cwd] + list(args), capture_output=True, text=True)
    if check and r.returncode != 0:
        raise Issues(f"git {' '.join(args)} failed in {cwd}: {(r.stderr or r.stdout).strip()[:300]}")
    return r


def is_link(p):
    """A symlink, a junction, or (Windows) any reparse point."""
    if os.path.islink(p) or bool(getattr(os.path, "isjunction", lambda _: False)(p)):
        return True
    if os.name == "nt":
        try:
            attrs = getattr(os.lstat(p), "st_file_attributes", 0)
        except OSError:
            return False
        return bool(attrs & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400))
    return False


def pid_alive(pid):
    """True when the process exists. Windows: OpenProcess + GetExitCodeProcess (os.kill(pid, 0) would
    TERMINATE the process there, and a Git Bash `kill -0` cannot see Windows pids)."""
    if pid <= 0:
        return False
    if os.name == "nt":
        import ctypes
        from ctypes import wintypes
        k32 = ctypes.WinDLL("kernel32", use_last_error=True)
        k32.OpenProcess.restype = wintypes.HANDLE
        h = k32.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
        if not h:
            return ctypes.get_last_error() == 5  # access denied: it exists
        try:
            code = wintypes.DWORD()
            if not k32.GetExitCodeProcess(h, ctypes.byref(code)):
                return True
            return code.value == 259  # STILL_ACTIVE
        finally:
            k32.CloseHandle(h)
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    return True


# --- 1. the worker --------------------------------------------------------------------------------

def worker_state(base):
    top = git(os.getcwd(), "rev-parse", "--show-toplevel").stdout.strip()
    sha = git(top, "rev-parse", "--verify", "HEAD^{commit}").stdout.strip()
    if not base or not base.strip():
        raise Issues("empty --base: S1 needs the base to scope against (default origin/main)")
    r = git(top, "rev-parse", "--verify", "--quiet", base.strip() + "^{commit}", check=False)
    base_sha = r.stdout.strip()
    if r.returncode != 0 or not base_sha:
        raise Issues(f"--base {base!r} does not resolve to a commit (fetch it?)")
    dirty = git(top, "status", "--porcelain", "--untracked-files=no").stdout.strip()
    if dirty:
        raise Issues("tracked changes are not committed; S1 checks the committed HEAD (what gets pushed). "
                     "Commit first:\n" + "\n".join(dirty.splitlines()[:10]))
    untracked = git(top, "status", "--porcelain", "--untracked-files=normal").stdout.strip()
    if untracked:
        n = len(untracked.splitlines())
        print(f"S1-RUNNER WARN {n} untracked path(s) are not checked (not committed)", flush=True)
    for need in ("tools/rail/check.sh", "tools/ci/local_check.py"):
        if git(top, "cat-file", "-e", f"{sha}:{need}", check=False).returncode != 0:
            raise Issues(f"{sha[:9]} has no {need}: this branch predates S1; merge origin/main first")
    return top, sha, base_sha


# --- 2. the lock ----------------------------------------------------------------------------------

class Lock:
    def __init__(self, path, worktree, timeout, stale):
        self.path, self.worktree, self.timeout, self.stale = path, worktree, timeout, stale
        self.held = False

    def owner(self):
        try:
            with open(os.path.join(self.path, "owner.json"), encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return None

    def acquire(self):
        start, said = time.time(), False
        while True:
            try:
                os.mkdir(self.path)
            except FileExistsError:
                o = self.owner()
                if o is None:
                    # Just created by another run that has not written owner.json yet: give it a moment.
                    try:
                        age = time.time() - os.stat(self.path).st_mtime
                    except OSError:
                        continue
                    why = "no owner file" if age > 30 else None
                else:
                    age = time.time() - float(o.get("start", 0))
                    why = ("owner pid gone" if not pid_alive(int(o.get("pid", 0)))
                           else "older than %ds" % self.stale if age > self.stale else None)
                if why:
                    print(f"S1-RUNNER taking a stale lock ({why}): {o}", flush=True)
                    shutil.rmtree(self.path, ignore_errors=True)
                    continue
                if time.time() - start > self.timeout:
                    raise Issues(f"timed out after {self.timeout}s waiting for the S1 lock held by {o}")
                if not said:
                    print(f"S1-RUNNER waiting for the S1 lock (held by {o})", flush=True)
                    said = True
                time.sleep(min(5, max(0.2, self.timeout / 20)))
                continue
            with open(os.path.join(self.path, "owner.json"), "w", encoding="utf-8") as f:
                json.dump({"pid": os.getpid(), "start": time.time(), "worktree": self.worktree}, f)
            self.held = True
            return

    def release(self):
        if self.held:
            o = self.owner()
            if o is None or int(o.get("pid", -1)) == os.getpid():
                shutil.rmtree(self.path, ignore_errors=True)
            self.held = False


# --- 3-5. the runner ------------------------------------------------------------------------------

def guard_runner(runner, live):
    real, live_real = os.path.realpath(runner), os.path.realpath(live)
    norm = lambda p: os.path.normcase(p).rstrip("\\/")
    if norm(real) == norm(live_real) or norm(real).startswith(norm(live_real) + os.sep):
        raise Issues(f"runner {real} is the live checkout or inside it ({live_real}); refusing")
    cache = os.path.join(runner, CACHE_REL)
    for p in (os.path.join(runner, ".data"), os.path.join(runner, ".data", "cache"), cache):
        if os.path.lexists(p) and is_link(p):
            raise Issues(f"{p} is a link or junction; the runner needs a real copy (remove the link, not its target)")


def reset_runner(runner, worker, sha):
    if not os.path.isdir(runner):
        git(worker, "worktree", "add", "--detach", runner, sha)
    if git(runner, "rev-parse", "--show-toplevel", check=False).returncode != 0:
        raise Issues(f"{runner} exists but is not a git checkout; fix it by hand")
    gitdir = git(runner, "rev-parse", "--absolute-git-dir").stdout.strip()
    lock = os.path.join(gitdir, "index.lock")
    if os.path.exists(lock):
        print(f"S1-RUNNER removing a stale {lock}", flush=True)
        os.remove(lock)
    git(runner, "checkout", "--detach", "--force", sha)
    git(runner, "clean", "-ffdx", "-e", ".data/cache/vanilla")
    if os.path.exists(os.path.join(runner, ".gitmodules")):
        git(runner, "submodule", "update", "--init", "--recursive")
    head = git(runner, "rev-parse", "HEAD").stdout.strip()
    if head != sha:
        raise Issues(f"runner HEAD {head[:9]} is not {sha[:9]} after the reset")


def source_stamp(src):
    h = hashlib.sha256()
    for dp, dns, fns in os.walk(src):
        dns.sort()
        for fn in sorted(fns):
            p = os.path.join(dp, fn)
            st = os.stat(p)
            h.update(f"{os.path.relpath(p, src)}\0{st.st_size}\0{st.st_mtime_ns}\n".encode())
    return h.hexdigest()


def refresh_cache(runner, src):
    if not src or not os.path.isdir(src):
        raise Issues(f"no cache snapshot at {src!r}: set RSMOD_CACHE to a complete game cache (read only)")
    if is_link(src):
        raise Issues(f"RSMOD_CACHE {src} is a link; point it at the real snapshot")
    dst = os.path.join(runner, CACHE_REL)
    want = source_stamp(src)
    try:
        have = open(os.path.join(dst, STAMP), encoding="utf-8").read().strip()
    except OSError:
        have = None
    if have == want:
        return False
    print(f"S1-RUNNER copying the cache snapshot {src} -> {dst}", flush=True)
    new, old = dst + ".new", dst + ".old"
    for p in (new, old):
        if os.path.lexists(p):
            if is_link(p):
                raise Issues(f"{p} is a link; remove it by hand")
            shutil.rmtree(p)
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copytree(src, new, symlinks=False)
    with open(os.path.join(new, STAMP), "w", encoding="utf-8") as f:
        f.write(want + "\n")
    if os.path.lexists(dst):
        os.rename(dst, old)
    os.rename(new, dst)
    if os.path.lexists(old):
        shutil.rmtree(old)
    return True


def main(argv):
    base = "origin/main"
    if "--base" in argv:
        i = argv.index("--base")
        base = argv[i + 1] if i + 1 < len(argv) else ""
    runner = env_path("S1_RUNNER", "code/rsmod-s1-runner")
    lock = Lock(env_path("S1_LOCK", "code/rsmod-s1.lock"), os.getcwd(),
                float(os.environ.get("S1_LOCK_TIMEOUT", "900")), float(os.environ.get("S1_LOCK_STALE", "600")))
    live = env_path("S1_LIVE", "code/rsmod")
    src = env_path("RSMOD_CACHE", "code/rsmod-cache/vanilla")

    def on_signal(signum, _frame):
        lock.release()
        sys.exit(128 + signum)

    for s in (signal.SIGINT, signal.SIGTERM):
        signal.signal(s, on_signal)
    try:
        worker, sha, base_sha = worker_state(base)
        lock.worktree = worker
        guard_runner(runner, live)  # before any write
        lock.acquire()
        guard_runner(runner, live)
        reset_runner(runner, worker, sha)
        guard_runner(runner, live)
        refresh_cache(runner, src)
        print(f"S1-RUNNER run {sha[:9]} --changed {base_sha[:9]} in {runner}", flush=True)
        env = dict(os.environ, RSMOD_CACHE=src)
        # The caller's bash (prepush passes Git Bash's $BASH): a bare "bash" on Windows can resolve to
        # System32's WSL bash.exe before PATH is searched.
        bash = os.environ.get("S1_BASH") or shutil.which("bash") or "bash"
        rc = subprocess.run([bash, "tools/rail/check.sh", "--changed", base_sha], cwd=runner, env=env).returncode
    except Issues as ex:
        print(f"S1-RUNNER ISSUES: {ex}", flush=True)
        return 1
    finally:
        lock.release()
    print(f"S1-RUNNER {'clean' if rc == 0 else 'ISSUES: S1 red (rc=%d)' % rc} for {sha[:9]}", flush=True)
    return 0 if rc == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
