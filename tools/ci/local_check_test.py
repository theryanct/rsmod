#!/usr/bin/env python3
"""Fixtures for tools/ci/local_check.py and tools/rail/check.sh (S1): must-fail + must-pass.

Each case builds a throwaway git repo with its own .github/workflows/batch-boot.yml (a `boot` job)
and allow file, runs the local check on it, and asserts the exit status AND which step was reported
(a must-fail case names the step that went red or was unclassified). One case runs the anti-drift
classification on THIS repo's real workflow. Prints: LOCAL-CHECK-FIXTURES cases=N ok=M
"""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import local_check as lc  # noqa: E402

PY = sys.executable
WIKI_ALLOW = "Quest spec Wiki grade (local)\tneeds WIKI_CACHE\n"
TMP = []


def mkrepo(steps, allow=WIKI_ALLOW, files=None):
    d = tempfile.mkdtemp(prefix="lc-")
    TMP.append(d)
    os.makedirs(os.path.join(d, ".github", "workflows"))
    wf = "name: Batch boot\non: push\njobs:\n  boot:\n    runs-on: ubuntu-latest\n    steps:\n" + steps
    with open(os.path.join(d, ".github", "workflows", "batch-boot.yml"), "w", newline="\n") as f:
        f.write(wf)
    os.makedirs(os.path.join(d, "tools", "ci"))
    with open(os.path.join(d, lc.ALLOW), "w", newline="\n") as f:
        f.write(allow)
    for p, body in (files or {}).items():
        os.makedirs(os.path.dirname(os.path.join(d, p)) or d, exist_ok=True)
        with open(os.path.join(d, p), "w", newline="\n") as f:
            f.write(body)
    for cmd in (["init", "-q"], ["add", "-A"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "x"]):
        subprocess.run(["git", "-C", d] + cmd, check=True, capture_output=True)
    return d


def run(d, *args, env=None):
    e = dict(os.environ)
    e.pop("WIKI_CACHE", None)
    e.pop("GITHUB_REF", None)
    e.update(env or {})
    r = subprocess.run([PY, "-I", os.path.join(HERE, "local_check.py"), "--root", d] + list(args),
                       capture_output=True, text=True, env=e)
    return r.returncode, r.stdout + r.stderr


def step(name, run_line, extra=""):
    return f"      - name: {name}\n{extra}        run: {run_line}\n\n"


OK = step("A", "python3 -c 'pass'") + step("C", "echo fine")


def has(out, *needles):
    return all(n in out for n in needles)


def case_pass():
    rc, out = run(mkrepo(OK), "--no-cache")
    return rc == 0 and has(out, "ok rc=0", " A", "ran=3 red=0", "unclassified=0")


def case_red_named_and_all_run():
    d = mkrepo(step("A", "echo a") + step("B", "python3 -c 'import sys; sys.exit(3)'") + step("C", "echo c"))
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "RED rc=3", "s B\n") and "ok rc=0" in out.split("RED rc=3")[1] and " C" in out


def case_127():
    """A missing command exits 127 from the step runner, and main reds any non-zero (rc=3 case above)."""
    d = mkrepo(OK)
    rc, out, _ = lc.run_step(d, "no_such_command_s1_fixture", {})
    return rc == 127 and "not found" in out


def case_pipefail():
    rc, out = run(mkrepo(step("Pipe", "false | echo masked")), "--no-cache")
    return rc == 1 and has(out, "RED rc=1", "s Pipe")


def case_unclassified():
    rc, out = run(mkrepo(OK + step("Fetch", "curl -s https://example.invalid")), "--no-cache")
    return rc == 1 and has(out, "UNCLASSIFIED", "Fetch (runs curl)")


def case_subst_counts():
    rc, out = run(mkrepo(step("Sub", 'echo "$(curl -s x)"')), "--no-cache")
    return rc == 1 and has(out, "UNCLASSIFIED", "Sub (runs curl)")


def case_allowed_skip():
    d = mkrepo(OK + step("Fetch", "curl -s x"), allow=WIKI_ALLOW + "Fetch\tnetwork, CI only\n")
    rc, out = run(d, "--no-cache")
    return rc == 0 and has(out, "SKIP rc=- 0.0s Fetch", "[network, CI only]")


def case_allow_needs_reason():
    d = mkrepo(OK + step("Fetch", "curl -s x"), allow=WIKI_ALLOW + "Fetch\t\n")
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "allow row without a reason: Fetch")


def case_stale_allow():
    rc, out = run(mkrepo(OK, allow=WIKI_ALLOW + "Removed step\tgone\n"), "--no-cache")
    return rc == 1 and has(out, "allow row names no step: Removed step")


def case_uses_needs_allow():
    rc, out = run(mkrepo(OK + "      - name: Act\n        uses: actions/checkout@v4\n\n"), "--no-cache")
    return rc == 1 and has(out, "Act (a `uses:` action)")


def case_expression():
    rc, out = run(mkrepo(step("Expr", "echo ${{ github.sha }}")), "--no-cache")
    return rc == 1 and has(out, "Expr (uses a ${{ }} expression)")


def case_unknown_key():
    rc, out = run(mkrepo(step("Shell", "echo x", "        shell: pwsh\n")), "--no-cache")
    return rc == 1 and has(out, "Shell (unknown step key(s) ['shell'])")


def case_unknown_if():
    rc, out = run(mkrepo(step("Cond", "echo x", "        if: always()\n")), "--no-cache")
    return rc == 1 and has(out, "cannot evaluate: Cond")


def case_cond_skip_main():
    d = mkrepo(step("Ratchet", "echo x", "        if: github.ref != 'refs/heads/main'\n"))
    rc, out = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/main"})
    rc2, out2 = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/feature"})
    return rc == 0 and has(out, "COND-SKIP", "Ratchet") and rc2 == 0 and has(out2, "ok rc=0", "Ratchet")


def case_no_boot_job():
    d = mkrepo(OK)
    p = os.path.join(d, lc.WORKFLOW)
    open(p, "w", newline="\n").write(open(p).read().replace("  boot:", "  other:"))
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "no `boot:` job")


def case_kotlin_test_import():
    d = mkrepo(OK, files={"content/x/src/integration/kotlin/T.kt": "package x\nimport kotlin.test.assertTrue\n"})
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "RED rc=1", "kotlin.test imports (local)")


def case_wiki_unallowed():
    rc, out = run(mkrepo(OK, allow=""), "--no-cache")
    return rc == 1 and has(out, "needs WIKI_CACHE and is not in")


def mkcache(d, archives=(0, 2), drop=None, empty_dat=False):
    os.makedirs(d, exist_ok=True)
    open(os.path.join(d, "main_file_cache.dat2"), "wb").write(b"" if empty_dat else b"\x01" * 520)
    idx = bytearray(6 * (max(archives) + 1))
    for a in archives:
        idx[a * 6:a * 6 + 3] = (10).to_bytes(3, "big")
    open(os.path.join(d, "main_file_cache.idx255"), "wb").write(bytes(idx))
    for a in archives:
        if a != drop:
            open(os.path.join(d, f"main_file_cache.idx{a}"), "wb").write(b"\x00" * 6)


def cache_run(dst_setup=None, src_setup=None):
    d = mkrepo(OK)
    src = tempfile.mkdtemp(prefix="lc-cache-")
    TMP.append(src)
    if src_setup:
        src_setup(os.path.join(src, "v"))
    if dst_setup:
        dst_setup(os.path.join(d, ".data", "cache", "vanilla"))
    rc, out = run(d, env={"RSMOD_CACHE": os.path.join(src, "v")})
    return d, rc, out


def case_cache_copied():
    d, rc, out = cache_run(src_setup=mkcache)
    dst = os.path.join(d, ".data", "cache", "vanilla")
    return rc == 0 and has(out, "copying the game cache") and os.path.isdir(dst) and not os.path.islink(dst) \
        and lc.cache_problem(dst) is None


def case_cache_missing_everywhere():
    d, rc, out = cache_run()
    return rc == 1 and has(out, "game cache:", "no such directory") and "ok rc=0" not in out


def case_cache_empty_dir():
    d, rc, out = cache_run(dst_setup=lambda p: os.makedirs(p), src_setup=mkcache)
    return rc == 1 and has(out, "cache present but incomplete", "dat2 missing or empty") and "ok rc=0" not in out


def case_cache_partial_idx():
    d, rc, out = cache_run(dst_setup=lambda p: mkcache(p, drop=2), src_setup=mkcache)
    return rc == 1 and has(out, "archive 2 is listed in idx255 but idx2 is missing")


def case_cache_bad_source():
    d, rc, out = cache_run(src_setup=lambda p: mkcache(p, empty_dat=True))
    return rc == 1 and has(out, "RSMOD_CACHE is not a complete cache", "dat2 missing or empty")


def case_check_sh_passes_exit():
    """tools/rail/check.sh runs local_check.py from the checkout's root and passes its exit through."""
    good = mkrepo(OK)
    bad = mkrepo(step("B", "false"))
    for d in (good, bad):
        os.makedirs(os.path.join(d, "tools", "rail"), exist_ok=True)
        shutil.copy(os.path.join(REPO, "tools", "rail", "check.sh"), os.path.join(d, "tools", "rail", "check.sh"))
        shutil.copy(os.path.join(HERE, "local_check.py"), os.path.join(d, "tools", "ci", "local_check.py"))
    e = dict(os.environ)
    e.pop("WIKI_CACHE", None)
    bash = lc.find_bash()
    r1 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=good, capture_output=True, text=True, env=e)
    r2 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=bad, capture_output=True, text=True, env=e)
    return r1.returncode == 0 and r2.returncode == 1 and "s B" in r2.stdout


def case_bash_absolute():
    """The runner never execs a bare "bash" (on Windows that is WSL's launcher in System32)."""
    old = os.environ.pop("LOCAL_CHECK_BASH", None)
    try:
        b = lc.find_bash()
    finally:
        if old is not None:
            os.environ["LOCAL_CHECK_BASH"] = old
    return os.path.isabs(b) and os.path.isfile(b) and "system32" not in b.lower()


def case_real_workflow_classified():
    """Anti-drift on this repo: every real boot step is static or allowlisted, every allow row names one."""
    rc, out = run(REPO, "--list")
    return rc == 0 and has(out, "unclassified=0") and "UNCLASSIFIED" not in out


CASES = [
    ("pass: every static step green", case_pass),
    ("fail: the red step is named, and the steps after it still run", case_red_named_and_all_run),
    ("fail: command not found (127) is red", case_127),
    ("fail: a pipeline failure is red (pipefail)", case_pipefail),
    ("fail: a non-static, unlisted step is unclassified", case_unclassified),
    ("fail: a command inside $( ) counts", case_subst_counts),
    ("pass: an allowlisted step is skipped with its reason", case_allowed_skip),
    ("fail: an allow row needs a reason", case_allow_needs_reason),
    ("fail: an allow row naming no step", case_stale_allow),
    ("fail: a uses: step needs an allow row", case_uses_needs_allow),
    ("fail: a ${{ }} expression is unclassified", case_expression),
    ("fail: an unknown step key is unclassified", case_unknown_key),
    ("fail: an if: it cannot evaluate", case_unknown_if),
    ("pass: the main-only skip follows the ref", case_cond_skip_main),
    ("fail: no boot job", case_no_boot_job),
    ("fail: a kotlin.test import (local extra)", case_kotlin_test_import),
    ("fail: the Wiki grade without WIKI_CACHE needs an allow row", case_wiki_unallowed),
    ("pass: a missing cache is copied (not linked) from RSMOD_CACHE", case_cache_copied),
    ("fail: no cache anywhere runs nothing", case_cache_missing_everywhere),
    ("fail: an empty cache dir", case_cache_empty_dir),
    ("fail: a cache missing an archive idx255 lists", case_cache_partial_idx),
    ("fail: an incomplete RSMOD_CACHE source", case_cache_bad_source),
    ("check.sh passes local_check's exit through", case_check_sh_passes_exit),
    ("the runner's bash is an absolute path, never WSL's launcher", case_bash_absolute),
    ("anti-drift: the real batch-boot.yml boot job is fully classified", case_real_workflow_classified),
]


def main():
    ok = 0
    try:
        for name, fn in CASES:
            try:
                good = fn()
            except Exception as e:  # a crashing case is a failing case
                good, name = False, f"{name} (crashed: {e})"
            ok += bool(good)
            print(("ok   " if good else "FAIL ") + name)
    finally:
        for d in TMP:
            shutil.rmtree(d, ignore_errors=True)
    print(f"LOCAL-CHECK-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
