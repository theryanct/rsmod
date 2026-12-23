#!/usr/bin/env python3
"""Fixtures for tools/rail/s1_runner.py (R3: prepush runs S1 in one shared runner). Must-fail and
must-pass on temp repos with a stub tools/rail/check.sh that records what it was run on. No network,
no game cache (a small fake snapshot), never the real runner, lock, cache or live checkout."""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
PY = sys.executable
TMP = []

STUB = ('#!/usr/bin/env bash\n'
        'c=no; [ -f .data/cache/vanilla/main_file_cache.idx255 ] && c=yes\n'
        'echo "head=$(git rev-parse HEAD) args=$* cache=$c" >> "$S1_TEST_RECORD"\n'
        'echo "rsmod_cache=$RSMOD_CACHE" >> "$S1_TEST_RECORD"\n'
        'if [ -n "${S1_TEST_STEAL:-}" ]; then echo \'{"pid": 1, "start": 1, "worktree": "thief"}\' > "$S1_LOCK/owner.json"; fi\n'
        'exit "$(cat stub_rc 2>/dev/null || echo 0)"\n')


def g(cwd, *args):
    return subprocess.run(["git", "-C", cwd] + list(args), capture_output=True, text=True, check=True).stdout.strip()


def commit(repo, files, msg="x", remove=()):
    for rel, text in files.items():
        p = os.path.join(repo, rel)
        os.makedirs(os.path.dirname(p) or repo, exist_ok=True)
        with open(p, "w", newline="\n") as f:
            f.write(text)
    for rel in remove:
        g(repo, "rm", "-q", rel)
    g(repo, "add", "-A")
    g(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", msg)
    return g(repo, "rev-parse", "HEAD")


def setup():
    t = tempfile.mkdtemp(prefix="s1r-")
    TMP.append(t)
    w = os.path.join(t, "worker")
    os.makedirs(w)
    g(w, "init", "-q")
    base = commit(w, {"README": "base\n", "tools/rail/check.sh": STUB, "tools/ci/local_check.py": "# stub\n"})
    head = commit(w, {"a.txt": "change\n"})
    src = os.path.join(t, "snapshot")
    os.makedirs(src)
    for n in ("main_file_cache.idx255", "main_file_cache.dat2"):
        with open(os.path.join(src, n), "wb") as f:
            f.write(n.encode() * 10)
    os.makedirs(os.path.join(t, "live"))
    return {"t": t, "w": w, "base": base, "head": head, "src": src, "runner": os.path.join(t, "runner"),
            "lock": os.path.join(t, "lock"), "live": os.path.join(t, "live"), "record": os.path.join(t, "record.txt")}


def run(s, base=None, **env_extra):
    e = dict(os.environ)
    e.update({"S1_RUNNER": s["runner"], "S1_LOCK": s["lock"], "S1_LIVE": s["live"], "RSMOD_CACHE": s["src"],
              "S1_TEST_RECORD": s["record"], "S1_LOCK_TIMEOUT": "2"})
    e.update(env_extra)
    args = [PY, "-I", os.path.join(HERE, "s1_runner.py")]
    if base is not False:
        args += ["--base", s["base"] if base is None else base]
    r = subprocess.run(args, cwd=s["w"], capture_output=True, text=True, env=e)
    return r.returncode, r.stdout + r.stderr


def record(s):
    return open(s["record"]).read() if os.path.exists(s["record"]) else ""


def tree_hash(d):
    h = hashlib.sha256()
    for dp, dns, fns in os.walk(d):
        dns.sort()
        for fn in sorted(fns):
            p = os.path.join(dp, fn)
            st = os.stat(p)
            h.update(f"{os.path.relpath(p, d)}|{st.st_size}|{st.st_mtime_ns}|".encode())
            h.update(open(p, "rb").read())
    return h.hexdigest()


# --- cases ----------------------------------------------------------------------------------------

def case_green_literal_shas_cache_copied_source_untouched():
    s = setup()
    before = tree_hash(s["src"])
    rc, out = run(s, base="HEAD~1")
    cache = os.path.join(s["runner"], ".data", "cache", "vanilla", "main_file_cache.idx255")
    seen = next((l.split("=", 1)[1] for l in record(s).splitlines() if l.startswith("rsmod_cache=")), "")
    ok = (rc == 0 and f"head={s['head']} args=--changed {s['base']} cache=yes" in record(s)
          and seen and os.path.normcase(os.path.abspath(seen)) == os.path.normcase(os.path.dirname(cache))
          and os.path.isfile(cache) and tree_hash(s["src"]) == before and not os.path.exists(s["lock"])
          and "S1-RUNNER clean" in out)
    return ok, out + record(s)


def case_red_step_is_issues():
    s = setup()
    commit(s["w"], {"stub_rc": "3\n"})
    rc, out = run(s)
    return rc == 1 and "S1 red (rc=3)" in out and not os.path.exists(s["lock"]), out


def case_pre_s1_branch_fails():
    s = setup()
    commit(s["w"], {}, remove=("tools/rail/check.sh",))
    rc, out = run(s)
    return rc == 1 and "merge origin/main first" in out and record(s) == "", out


def case_dirty_tracked_fails_untracked_warns():
    s = setup()
    open(os.path.join(s["w"], "a.txt"), "a").write("more\n")
    rc, out = run(s)
    g(s["w"], "checkout", "-q", "--", "a.txt")
    open(os.path.join(s["w"], "scratch.txt"), "w").write("x\n")
    rc2, out2 = run(s)
    return (rc == 1 and "not committed" in out and rc2 == 0 and "untracked path(s) are not checked" in out2), out + out2


def case_bad_base_fails_closed():
    s = setup()
    rc1, out1 = run(s, base="")
    rc2, out2 = run(s, base="no-such-ref")
    rc3, out3 = run(s, base=False)  # default origin/main: absent in the temp repo
    return (rc1 == 1 and "empty --base" in out1 and rc2 == 1 and "does not resolve" in out2
            and rc3 == 1 and "does not resolve" in out3 and record(s) == ""), out1 + out2 + out3


def write_lock(s, pid, start):
    os.makedirs(s["lock"])
    with open(os.path.join(s["lock"], "owner.json"), "w") as f:
        json.dump({"pid": pid, "start": start, "worktree": "other"}, f)


def dead_pid():
    p = subprocess.Popen([PY, "-c", "pass"])
    p.wait()
    return p.pid


def case_lock_live_owner_times_out():
    s = setup()
    write_lock(s, os.getpid(), time.time())
    rc, out = run(s, S1_LOCK_TIMEOUT="1")
    held = os.path.exists(os.path.join(s["lock"], "owner.json"))
    return rc == 1 and "waiting for the S1 lock" in out and "timed out" in out and held and record(s) == "", out


def case_lock_stale_taken():
    s = setup()
    write_lock(s, dead_pid(), time.time())
    rc1, out1 = run(s)
    write_lock(s, os.getpid(), time.time() - 1000)
    rc2, out2 = run(s, S1_LOCK_STALE="600")
    return (rc1 == 0 and "owner pid gone" in out1 and rc2 == 0 and "older than 600s" in out2
            and not os.path.exists(s["lock"])), out1 + out2


def case_runner_inside_live_refused():
    s = setup()
    s["runner"] = os.path.join(s["live"], "runner")
    rc, out = run(s)
    return rc == 1 and "inside it" in out and not os.path.exists(s["runner"]), out


def case_cache_link_refused():
    s = setup()
    rc0, _ = run(s)
    dst = os.path.join(s["runner"], ".data", "cache", "vanilla")
    shutil.rmtree(dst)
    if os.name == "nt":
        import _winapi
        _winapi.CreateJunction(s["src"], dst)
    else:
        os.symlink(s["src"], dst)
    before = tree_hash(s["src"])
    try:
        rc, out = run(s)
    finally:
        (os.rmdir if os.name == "nt" else os.unlink)(dst)  # the link only, never the target
    return rc0 == 0 and rc == 1 and "link or junction" in out and tree_hash(s["src"]) == before, out


def case_reset_at_start_keeps_cache():
    s = setup()
    rc0, _ = run(s)
    r = s["runner"]
    open(os.path.join(r, "junk.txt"), "w").write("left over\n")
    open(os.path.join(r, "README"), "w").write("edited in the runner\n")
    marker = os.path.join(r, ".data", "cache", "vanilla", "kept.marker")
    open(marker, "w").write("x")
    gitdir = g(r, "rev-parse", "--absolute-git-dir")
    open(os.path.join(gitdir, "index.lock"), "w").close()
    new = commit(s["w"], {"b.txt": "next\n"})
    rc, out = run(s)
    ok = (rc0 == 0 and rc == 0 and not os.path.exists(os.path.join(r, "junk.txt"))
          and open(os.path.join(r, "README")).read() == "base\n" and os.path.exists(marker)
          and not os.path.exists(os.path.join(gitdir, "index.lock")) and f"head={new}" in record(s)
          and "copying the cache" not in out)
    return ok, out


def case_source_change_recopies():
    s = setup()
    rc0, out0 = run(s)
    before = tree_hash(s["src"])
    with open(os.path.join(s["src"], "main_file_cache.idx0"), "wb") as f:
        f.write(b"new archive")
    after_edit = tree_hash(s["src"])
    rc, out = run(s)
    copied = os.path.isfile(os.path.join(s["runner"], ".data", "cache", "vanilla", "main_file_cache.idx0"))
    ok = (rc0 == 0 and "copying the cache" in out0 and rc == 0 and "copying the cache" in out and copied
          and tree_hash(s["src"]) == after_edit != before
          and not os.path.exists(os.path.join(s["runner"], ".data", "cache", "vanilla.old")))
    return ok, out


def make_link(target, link):
    os.makedirs(os.path.dirname(link), exist_ok=True)
    if os.name == "nt":
        import _winapi
        _winapi.CreateJunction(target, link)
    else:
        os.symlink(target, link)


def drop_link(link):
    (os.rmdir if os.name == "nt" else os.unlink)(link)  # the link only, never the target


def case_lock_lost_mid_run_is_issues():
    """r1 #1: a lock taken from this run while check.sh ran (owner.json now another's) is ISSUES, and
    this run does not delete the other owner's lock."""
    s = setup()
    rc, out = run(s, S1_TEST_STEAL="1")
    kept = os.path.exists(os.path.join(s["lock"], "owner.json"))
    return rc == 1 and "taken from this run" in out and kept, out


def case_take_stale_is_atomic():
    """r1 #1: a stale lock is moved aside only if it is still the one judged stale; a lock re-taken
    in between is given back untouched."""
    sys.path.insert(0, HERE)
    import s1_runner as r
    s = setup()
    write_lock(s, 111, 1.0)
    judged = {"pid": 111, "start": 1.0, "worktree": "other"}
    lk = r.Lock(s["lock"], "me", 1, 600)
    lk.take_stale({"pid": 222, "start": 2.0, "worktree": "other"})  # not what is there now
    still = json.load(open(os.path.join(s["lock"], "owner.json")))
    lk.take_stale(judged)
    leftovers = [n for n in os.listdir(s["t"]) if n.startswith("lock")]
    return still == judged and leftovers == [], f"{still} {leftovers}"


def case_links_in_runner_refused_before_clean():
    """r1 #2: a junction/symlink anywhere git clean would delete (top level or nested in an untracked
    dir) is ISSUES before anything is deleted; the targets are untouched."""
    s = setup()
    rc0, _ = run(s)
    target = os.path.join(s["t"], "precious")
    os.makedirs(target)
    open(os.path.join(target, "keep.txt"), "w").write("do not delete\n")
    before = tree_hash(target)
    outs, rcs = "", []
    for link in (os.path.join(s["runner"], ".data", "x"), os.path.join(s["runner"], "junk", "inner")):
        make_link(target, link)
        try:
            rc, out = run(s)
        finally:
            drop_link(link)
        rcs.append(rc)
        outs += out
    return (rc0 == 0 and rcs == [1, 1] and outs.count("refusing to clean") == 2
            and tree_hash(target) == before), outs


def case_runner_inside_another_checkout_refused():
    """r1 #5: S1_RUNNER pointing inside another checkout is refused (checkout --force would switch it)."""
    s = setup()
    inner = os.path.join(s["w"], "sub")
    os.makedirs(inner)
    s["runner"] = inner
    branch_before = g(s["w"], "symbolic-ref", "-q", "HEAD")
    rc, out = run(s)
    # checkout --detach --force would have detached the enclosing checkout from its branch.
    return (rc == 1 and "not a checkout of its own" in out
            and g(s["w"], "symbolic-ref", "-q", "HEAD") == branch_before), out


def case_unresolvable_clean_path_refused():
    """r2 #1: a path git clean lists that cannot be resolved as written is ISSUES, nothing deleted.
    A real link under an unusual (non-ASCII, quote) name is still found."""
    s = setup()
    rc0, _ = run(s)
    odd = os.path.join(s["runner"], "été \"x\"" if os.name != "nt" else "été")
    os.makedirs(odd)
    target = os.path.join(s["t"], "precious")
    os.makedirs(target)
    open(os.path.join(target, "keep.txt"), "w").write("keep\n")
    before = tree_hash(target)
    link = os.path.join(odd, "inner")
    make_link(target, link)
    try:
        rc, out = run(s)
        still = os.path.isdir(odd)
    finally:
        drop_link(link)
    return rc0 == 0 and rc == 1 and "refusing to clean" in out and still and tree_hash(target) == before, out


def prepush_starts_runner(text):
    """The lines of prepush.sh's text that start this runner (a comment aside), by any spelling of its path."""
    return [l for l in text.splitlines() if "s1_runner" in l and not l.lstrip().startswith("#")]


def case_prepush_starts_no_runner():
    """12-23: prepush.sh no longer runs S1 (the focused run's boot-static job runs those steps on GitHub). This runner is
    kept unchanged and unused until its deletion (backlog); it must not come back into prepush by accident. The check
    itself goes red on the old call."""
    text = open(os.path.join(HERE, "prepush.sh"), encoding="utf-8").read()
    old = 'S1_BASH="$(topath "$BASH")" python -I "$(topath "$RAIL/s1_runner.py")" --base "$base" || rc=1\n'
    return prepush_starts_runner(text) == [] and prepush_starts_runner(text + old) != [], prepush_starts_runner(text)


def case_lock_outlasts_the_wait():
    """check.sh may wait for its turn inside the lock: the lock must not count as abandoned meanwhile. 1800 s is left for the
    check itself (it takes 4 to 8 minutes)."""
    sys.path.insert(0, HERE)
    import s1_runner as r
    with open(os.path.join(HERE, "check.sh"), encoding="utf-8") as f:
        waits = [int(w) for w in re.findall(r'"\$heavy" --wait (\d+) ', f.read())]
    return len(waits) == 1 and r.LOCK_STALE >= waits[0] + 1800 and r.LOCK_TIMEOUT > r.LOCK_STALE, (waits, r.LOCK_STALE, r.LOCK_TIMEOUT)


CASES = [
    ("the lock outlasts check.sh's wait for its turn, and a waiter outlasts the lock", case_lock_outlasts_the_wait),
    ("pass: literal head/base shas, cache copied, snapshot untouched, lock released",
     case_green_literal_shas_cache_copied_source_untouched),
    ("fail: a red S1 step is ISSUES", case_red_step_is_issues),
    ("fail: a branch without S1 -> merge origin/main first", case_pre_s1_branch_fails),
    ("fail: uncommitted tracked changes; untracked only warns", case_dirty_tracked_fails_untracked_warns),
    ("fail: empty / unresolvable / absent base is ISSUES, never a narrower run", case_bad_base_fails_closed),
    ("fail: a live lock owner -> wait, then time out (ISSUES)", case_lock_live_owner_times_out),
    ("pass: a dead-pid or over-age lock is taken", case_lock_stale_taken),
    ("fail: a runner inside the live checkout is refused", case_runner_inside_live_refused),
    ("fail: a linked runner cache is refused; the target is untouched", case_cache_link_refused),
    ("pass: reset at start (junk, edits, index.lock gone; cache kept, no recopy)", case_reset_at_start_keeps_cache),
    ("pass: a changed snapshot is re-copied (copy-then-rename); source untouched", case_source_change_recopies),
    ("fail: the lock taken mid-run -> ISSUES; the other owner's lock is kept", case_lock_lost_mid_run_is_issues),
    ("pass: a stale lock is moved aside atomically, a re-taken one given back", case_take_stale_is_atomic),
    ("fail: a link anywhere git clean would delete -> ISSUES, targets untouched", case_links_in_runner_refused_before_clean),
    ("fail: a runner inside another checkout is refused", case_runner_inside_another_checkout_refused),
    ("fail: a link under a non-ASCII-named untracked dir is still found before clean",
     case_unresolvable_clean_path_refused),
    ("wiring (12-23): prepush.sh starts no runner, and a call coming back is caught", case_prepush_starts_no_runner),
]


def main():
    ok = 0
    try:
        for name, fn in CASES:
            try:
                res = fn()
            except Exception as ex:  # a crash is a failure, with its reason
                res = (False, f"{type(ex).__name__}: {ex}")
            good, why = res if isinstance(res, tuple) else (res, "")
            ok += bool(good)
            print(("ok   " if good else "FAIL ") + name + ("" if good else f"  [{str(why)[-600:]}]"))
    finally:
        for d in TMP:
            # Remove worktree links first so cleanup never follows a junction into a target.
            for dp, dns, _ in os.walk(d):
                for dn in list(dns):
                    p = os.path.join(dp, dn)
                    if os.path.islink(p) or getattr(os.path, "isjunction", lambda _: False)(p):
                        (os.rmdir if os.name == "nt" else os.unlink)(p)
                        dns.remove(dn)
            shutil.rmtree(d, ignore_errors=True)
    print(f"S1-RUNNER-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
