#!/usr/bin/env python3
"""Fixtures for tools/ci/local_check.py and tools/rail/check.sh (S1): must-fail + must-pass.

Each case builds a throwaway git repo with its own .github/workflows/batch-boot.yml (a `boot` job)
and allow file, runs the local check on it, and asserts the exit status AND which step was reported
(a must-fail case names the step that went red or was unclassified). One case runs the anti-drift
classification on THIS repo's real workflow. Prints: LOCAL-CHECK-FIXTURES cases=N ok=M
"""
import os
import re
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
    e["WIKI_CACHE"] = ""  # off: unset now means ~/code/wiki-cache (#1440)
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
    for cond in ("always()", "${{ always() }}", "${{ steps.other.outcome == 'success' }}", "github.ref != 'refs/heads/main'"):
        rc, out = run(mkrepo(step("Cond", "echo x", f"        if: {cond}\n")), "--no-cache")
        if rc != 1 or not has(out, "cannot evaluate: Cond"):
            return False
    return True


def case_cond_skip_main():
    """CI on main skips a main-only-skipped step (as CI does); a branch, or any local run, runs it."""
    d = mkrepo(step("Ratchet", "echo x", f"        if: {lc.NOT_ON_MAIN}\n") + step("Always", "echo y", f"        if: {lc.GOES_ON}\n"))
    rc, out = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/main"})
    rc2, out2 = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/feature"})
    rc3, out3 = run(d, "--no-cache")
    return rc == 0 and has(out, "COND-SKIP", "Ratchet", "s Always") and out.count("COND-SKIP") == 1 and rc2 == 0 and has(out2, "ok rc=0", "Ratchet") \
        and rc3 == 0 and has(out3, "ok rc=0", "Ratchet") and "COND-SKIP" not in out3


def case_cond_skip_main_twin():
    """The two twin forms (Batch boot stands down on a boot-static twin) are known conditions; locally there is no twin,
    so each runs as its plain form: CI on main skips the main-only one, a branch and a local run run both (12-23)."""
    d = mkrepo(step("Ratchet", "echo x", f"        if: {lc.NOT_ON_MAIN_TWIN}\n") + step("Always", "echo y", f"        if: {lc.GOES_ON_TWIN}\n"))
    rc, out = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/main"})
    rc2, out2 = run(d, "--no-cache", env={"GITHUB_REF": "refs/heads/feature"})
    rc3, out3 = run(d, "--no-cache")
    return rc == 0 and has(out, "COND-SKIP", "Ratchet", "s Always") and out.count("COND-SKIP") == 1 \
        and rc2 == 0 and "COND-SKIP" not in out2 and rc3 == 0 and "COND-SKIP" not in out3 \
        and lc.not_on_main(lc.NOT_ON_MAIN_TWIN) and not lc.not_on_main(lc.GOES_ON_TWIN)


PUNCT_FORMS = ["echo a;(curl x)", "true||(curl x)", "echo a&&(curl x)", "(echo a)|curl x",
               "echo a |& curl x", "python3 a.py <(curl x)", "echo x >(curl y)", "echo a;curl x",
               "echo a|curl x", "echo `curl x`"]


def case_punct_runs():
    """r1 #1: shlex merges punctuation runs; a command after any of them still counts."""
    for form in PUNCT_FORMS:
        kind, why = lc.classify({"name": "x", "run": form})
        if kind == "static" or "curl" not in (why or ""):
            return False
    return lc.classify({"name": "x", "run": "python3 a.py > out.txt 2>&1; echo done"})[0] == "static"


def case_folded_rejected():
    d = mkrepo("      - name: Fold\n        run: >\n          echo a\n          echo b\n\n")
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "folded scalar")


def case_env_scalars():
    """Step env values are read as CI does: quotes removed, a trailing comment dropped."""
    d = mkrepo(step("Env", "|\n          [ \"$A\" = 1 ] && [ \"$B\" = 'a b' ] && [ \"$C\" = plain ]",
                    "        env:\n          A: '1'\n          B: \"a b\"  # note\n          C: plain # note\n"))
    rc, out = run(d, "--no-cache")
    return rc == 0 and has(out, "ok rc=0", "Env")


def case_job_env_and_defaults():
    steps = step("UsesJobEnv", "|\n          [ \"$J\" = from-job ]")
    d = mkrepo(steps)
    p = os.path.join(d, lc.WORKFLOW)
    text = open(p).read()
    open(p, "w", newline="\n").write(text.replace("    steps:\n", "    env:\n      J: 'from-job'\n    steps:\n", 1))
    rc, out = run(d, "--no-cache")
    d2 = mkrepo(steps)
    p2 = os.path.join(d2, lc.WORKFLOW)
    text2 = open(p2).read()
    open(p2, "w", newline="\n").write(text2.replace(
        "    steps:\n", "    defaults:\n      run:\n        shell: sh\n    steps:\n", 1))
    rc2, out2 = run(d2, "--no-cache")
    for more, want in (("", 0), ("        working-directory: x\n", 1)):  # `shell: bash` alone is what the local check does anyway
        d3 = mkrepo(steps)
        with open(os.path.join(d3, lc.WORKFLOW), "w", newline="\n") as f:
            f.write(text.replace("    steps:\n", "    env:\n      J: 'from-job'\n    defaults:\n      run:\n        shell: bash\n" + more + "    steps:\n", 1))
        if run(d3, "--no-cache")[0] != want:
            return False
    return rc == 0 and has(out, "ok rc=0", "UsesJobEnv") and rc2 == 1 and has(out2, "defaults:")


def wf_edit(steps, old, new):
    d = mkrepo(steps)
    p = os.path.join(d, lc.WORKFLOW)
    text = open(p).read()
    open(p, "w", newline="\n").write(text.replace(old, new, 1))
    return d


def case_env_forms():
    """S1 nit (a): workflow-level env reaches the step (job env over it, step env over both); a job
    or workflow env: in flow / inline form, and workflow defaults:, fail closed; `env:  # note` is fine."""
    steps = step("Layered", "|\n          [ \"$W\" = wf ] && [ \"$J\" = job ] && [ \"$S\" = step ]",
                 "        env:\n          S: step\n")
    d = wf_edit(steps, "jobs:\n", "env:\n  W: wf\n  J: wf\n  S: wf\njobs:\n")
    p = os.path.join(d, lc.WORKFLOW)
    open(p, "w", newline="\n").write(open(p).read().replace("    steps:\n", "    env:  # job-wide\n      J: job\n    steps:\n", 1))
    rc, out = run(d, "--no-cache")
    rc2, out2 = run(wf_edit(OK, "    steps:\n", "    env: {J: x}\n    steps:\n"), "--no-cache")
    rc3, out3 = run(wf_edit(OK, "jobs:\n", "env: {W: x}\njobs:\n"), "--no-cache")
    rc4, out4 = run(wf_edit(OK, "jobs:\n", "defaults:\n  run:\n    shell: sh\njobs:\n"), "--no-cache")
    # A comment at a lower indent inside the mapping does not end it (W2 is still read).
    rc5, out5 = run(wf_edit(step("Late", "|\n          [ \"$W2\" = late ]"), "jobs:\n",
                            "env:\n  W1: a\n# note\n  W2: late\njobs:\n"), "--no-cache")
    return (rc == 0 and has(out, "ok rc=0", "Layered")
            and rc2 == 1 and has(out2, "job env: in a form")
            and rc3 == 1 and has(out3, "workflow env: in a form")
            and rc4 == 1 and has(out4, "workflow sets defaults:")
            and rc5 == 0 and has(out5, "ok rc=0", "Late")), out + out2 + out3 + out4 + out5


def case_single_quote_comment_unescaped():
    """S1 nit (b): a single-quoted value with a trailing comment still unescapes '' (as CI does)."""
    return (lc.scalar("'it''s' # note") == "it's" and lc.scalar("'it''s'") == "it's"
            and lc.scalar('"a b"  # n') == "a b")


def case_is_link_without_isjunction():
    """S1 nit (c): with os.path.isjunction missing (Python < 3.12), a junction or symlink still
    counts as a link on Windows; a plain directory does not."""
    if os.name != "nt":
        return True, "not Windows: junctions do not exist"
    src = tempfile.mkdtemp(prefix="lc-jt-")
    TMP.append(src)
    dst = os.path.join(tempfile.mkdtemp(prefix="lc-jl-"), "link")
    TMP.append(os.path.dirname(dst))
    import _winapi  # a junction first: os.path.islink misses it, so only the new branch can see it
    _winapi.CreateJunction(src, dst)
    code = ("import os, sys; sys.path.insert(0, sys.argv[1]); vars(os.path).pop('isjunction', None); "
            "import local_check as lc; "
            "print(lc.is_link(sys.argv[2]), lc.is_link(sys.argv[3]))")
    try:
        r = subprocess.run([PY, "-I", "-c", code, HERE, dst, src], capture_output=True, text=True)
    finally:
        os.rmdir(dst)  # removes the junction itself, never the target's contents
    return r.stdout.strip() == "True False", r.stdout + r.stderr[-300:]


def case_127_through_main():
    d = mkrepo(step("Exit127", "python3 -c 'import os; os._exit(127)'"))
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "RED rc=127", "s Exit127")


def case_timeout():
    old = lc.STEP_TIMEOUT
    lc.STEP_TIMEOUT = 1
    try:
        rc, out, _ = lc.run_step(mkrepo(OK), "python3 -c 'import time; time.sleep(8)'", {})
    finally:
        lc.STEP_TIMEOUT = old
    return rc == 124 and "timed out" in out


def case_kotlin_git_error_red():
    """r1 #5: a git grep error (exit > 1) is red, not masked as 'no match'."""
    d = tempfile.mkdtemp(prefix="lc-nogit-")
    TMP.append(d)
    rc, out, _ = lc.run_step(d, dict(lc.EXTRA)["kotlin.test imports (local)"], {"GIT_CEILING_DIRECTORIES": os.path.dirname(d)})
    return rc != 0


def case_no_boot_job():
    d = mkrepo(OK)
    p = os.path.join(d, lc.WORKFLOW)
    text = open(p).read()
    assert "  boot:" in text
    open(p, "w", newline="\n").write(text.replace("  boot:", "  other:"))
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "no `boot:` job") and "  other:" in open(p).read()


def case_kotlin_test_import():
    d = mkrepo(OK, files={"content/x/src/integration/kotlin/T.kt": "package x\nimport kotlin.test.assertTrue\n"})
    rc, out = run(d, "--no-cache")
    return rc == 1 and has(out, "RED rc=1", "kotlin.test imports (local)")


def case_wiki_unallowed():
    rc, out = run(mkrepo(OK, allow=""), "--no-cache")
    return rc == 1 and has(out, "needs WIKI_CACHE and is not in")


# rsmod-backlog#1440: the specs changed against origin/main are graded (a stub grader: red when the spec says "bad").
# It also writes graded.txt (spec, then the --wiki value), as a green step's output is not printed.
GRADE_STUB = ("import sys\nprint('GRADED', sys.argv[1], sys.argv[-1])\n"
              "open('graded.txt', 'a').write(sys.argv[1] + ' ' + sys.argv[-1] + '\\n')\n"
              "sys.exit(1 if 'bad' in open(sys.argv[1]).read() else 0)\n")


def graded(d):
    p = os.path.join(d, "graded.txt")
    return open(p).read().replace("\\", "/") if os.path.exists(p) else ""


def wiki_repo(changed):
    """A repo whose origin/main has two specs; then [changed] ({path: body}) committed on top."""
    d = mkrepo(OK, files={"content/quests/specs/old.toml": "good\n", "content/quests/specs/kept.toml": "bad\n",
                          "tools/quest-check/quest_grade.py": GRADE_STUB})
    subprocess.run(["git", "-C", d, "update-ref", "refs/remotes/origin/main", "HEAD"], check=True)
    for p, body in changed.items():
        put(d, p, body)
    for cmd in (["add", "-A"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "y"]):
        subprocess.run(["git", "-C", d] + cmd, check=True, capture_output=True)
    wiki = tempfile.mkdtemp(prefix="lc-wiki-")
    TMP.append(wiki)
    return d, wiki


def case_wiki_grades_only_changed_specs():
    d, wiki = wiki_repo({"content/quests/specs/new.toml": "good\n"})
    rc, out = run(d, "--no-cache", env={"WIKI_CACHE": wiki})
    g = graded(d)
    return (rc == 0 and g == f"content/quests/specs/new.toml {wiki}\n".replace("\\", "/")
            and has(out, "LOCAL-CHECK ok rc=0", "Quest spec Wiki grade (local)"))


def case_wiki_changed_spec_below_bar_is_red():
    """Must fail: a changed spec below the bar, even when a later one passes (the loop's rc, not the last spec's)."""
    d, wiki = wiki_repo({"content/quests/specs/a_bad.toml": "bad\n", "content/quests/specs/z_good.toml": "good\n"})
    rc, out = run(d, "--no-cache", env={"WIKI_CACHE": wiki})
    return rc == 1 and has(out, "GRADED content/quests/specs/a_bad.toml", "GRADED content/quests/specs/z_good.toml",
                           "RED rc=1", "Quest spec Wiki grade (local)")


def case_wiki_default_is_home_code_wiki_cache():
    """WIKI_CACHE unset: ~/code/wiki-cache ($HOME's) is the cache."""
    d, _ = wiki_repo({"content/quests/specs/new.toml": "good\n"})
    home = tempfile.mkdtemp(prefix="lc-home-")
    TMP.append(home)
    os.makedirs(os.path.join(home, "code", "wiki-cache"))
    e = dict(os.environ, HOME=home)
    e.pop("WIKI_CACHE", None)
    e.pop("GITHUB_REF", None)
    r = subprocess.run([PY, "-I", os.path.join(HERE, "local_check.py"), "--root", d, "--no-cache"],
                       capture_output=True, text=True, env=e)
    want_line = "content/quests/specs/new.toml " + os.path.join(home, "code", "wiki-cache").replace("\\", "/") + "\n"
    return r.returncode == 0 and graded(d) == want_line


def case_wiki_none_warns_on_changed_spec():
    """No Wiki cache (CI): the grade is skipped as allowed, no red, and a warning names the changed spec."""
    d, _ = wiki_repo({"content/quests/specs/new.toml": "bad\n"})
    rc, out = run(d, "--no-cache")
    return (rc == 0 and has(out, "LOCAL-CHECK SKIP", "::warning::Quest spec Wiki grade (local): 1 changed quest spec(s)",
                            "content/quests/specs/new.toml") and not graded(d))


def case_wiki_none_no_changed_spec_no_warning():
    d, _ = wiki_repo({"tools/other.txt": "x\n"})
    rc, out = run(d, "--no-cache")
    return rc == 0 and "::warning::" not in out and not graded(d)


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


def case_cache_no_source_set():
    """r1 #8: no default source path: without RSMOD_CACHE a missing cache fails and nothing runs."""
    d = mkrepo(OK)
    e = {k: v for k, v in os.environ.items() if k != "RSMOD_CACHE"}
    r = subprocess.run([PY, "-I", os.path.join(HERE, "local_check.py"), "--root", d], capture_output=True,
                       text=True, env=e)
    out = r.stdout + r.stderr
    return r.returncode == 1 and has(out, "set RSMOD_CACHE") and "ok rc=0" not in out


def case_cache_link_rejected():
    """r1 #3: a link or junction at .data/cache/vanilla fails, even when its target is complete."""
    d = mkrepo(OK)
    src = tempfile.mkdtemp(prefix="lc-cache-")
    TMP.append(src)
    mkcache(src)
    dst = os.path.join(d, ".data", "cache", "vanilla")
    os.makedirs(os.path.dirname(dst))
    try:
        os.symlink(src, dst, target_is_directory=True)
    except OSError:
        import _winapi  # Windows without symlink rights: a junction (the 12-07 incident's kind)
        _winapi.CreateJunction(src, dst)
    try:
        rc, out = run(d)
    finally:
        (os.rmdir if os.path.isdir(dst) and not os.path.islink(dst) else os.unlink)(dst)
    return rc == 1 and has(out, "is a link or junction") and "ok rc=0" not in out and lc.cache_problem(src) is None


def case_cache_empty_dir():
    d, rc, out = cache_run(dst_setup=lambda p: os.makedirs(p), src_setup=mkcache)
    return rc == 1 and has(out, "cache present but incomplete", "dat2 missing or empty") and "ok rc=0" not in out


def case_cache_partial_idx():
    d, rc, out = cache_run(dst_setup=lambda p: mkcache(p, drop=2), src_setup=mkcache)
    return rc == 1 and has(out, "archive 2 is listed in idx255 but idx2 is missing")


def case_cache_bad_source():
    d, rc, out = cache_run(src_setup=lambda p: mkcache(p, empty_dat=True))
    return rc == 1 and has(out, "RSMOD_CACHE is not a complete cache", "dat2 missing or empty")


BASE_STUB = "import os, sys\nred = os.environ.get('STUB_RED')\nprint('BASE', sys.argv[1] + ':', 'RED' if red else 'green')\nsys.exit(1 if red else 0)\n"
SHAPE_STUB = "import os, sys\nprint('SHAPE ran')\nsys.exit(1 if os.environ.get('SHAPE_RED') else 0)\n"


def case_check_sh_passes_exit():
    """tools/rail/check.sh runs local_check.py from the checkout's root and passes its exit through."""
    good = mkrepo(OK)
    bad = mkrepo(step("B", "false"))
    for d in (good, bad):
        os.makedirs(os.path.join(d, "tools", "rail"), exist_ok=True)
        shutil.copy(os.path.join(REPO, "tools", "rail", "check.sh"), os.path.join(d, "tools", "rail", "check.sh"))
        shutil.copy(os.path.join(HERE, "local_check.py"), os.path.join(d, "tools", "ci", "local_check.py"))
        put(d, "tools/ci/base_checks.py", BASE_STUB)
        put(d, "tools/ci/bundle_shape.py", SHAPE_STUB)
    e = dict(os.environ)
    e["WIKI_CACHE"] = ""  # off: unset now means ~/code/wiki-cache (#1440)
    bash = lc.find_bash()
    r1 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=good, capture_output=True, text=True, env=e)
    r2 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=bad, capture_output=True, text=True, env=e)
    # base's static part runs too, also after a red step, and its red counts; --list only lists.
    r3 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=good, capture_output=True, text=True, env=dict(e, STUB_RED="1"))
    r4 = subprocess.run([bash, "tools/rail/check.sh", "--list"], cwd=good, capture_output=True, text=True, env=dict(e, STUB_RED="1"))
    r5 = subprocess.run([bash, "tools/rail/check.sh", "--no-cache"], cwd=good, capture_output=True, text=True, env=dict(e, SHAPE_RED="1"))
    if r5.returncode != 1 or not all("SHAPE ran" in r.stdout for r in (r1, r2, r3, r5)) or "SHAPE" in r4.stdout:
        return False
    return (r1.returncode == 0 and r2.returncode == 1 and "s B" in r2.stdout and "BASE static" in r1.stdout and "BASE static" in r2.stdout
            and r3.returncode == 1 and "BASE static: RED" in r3.stdout and r4.returncode == 0 and "BASE" not in r4.stdout)


# Stands in for rsmod-build-scripts/heavy.py, which lets one heavy check run at a time on a laptop.
HEAVY_STUB = """import os, subprocess, sys
print('HEAVY', *sys.argv[1:], flush=True)
sys.exit(subprocess.run([os.environ['STUB_BASH'], *sys.argv[4:]], env=dict(os.environ, HEAVY_HELD='1')).returncode)
"""


def case_check_sh_takes_turns():
    """With a folder rsmod-build-scripts beside the checkout check.sh goes through its heavy.py once and passes the exit on;
    --list doesn't, and neither does a check that heavy.py started. (Without the folder: every other case here.)"""
    d = mkrepo(step("B", "false"))
    for p in ("rail/check.sh", "ci/local_check.py"):
        os.makedirs(os.path.join(d, "tools", os.path.dirname(p)), exist_ok=True)
        shutil.copy(os.path.join(REPO, "tools", p), os.path.join(d, "tools", p))
    put(d, "tools/ci/base_checks.py", BASE_STUB)
    put(d, "tools/ci/bundle_shape.py", SHAPE_STUB)
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as outer:
        repo = os.path.join(outer, "repo")
        shutil.copytree(d, repo)
        put(outer, "rsmod-build-scripts/heavy.py", HEAVY_STUB)
        e = dict(os.environ, STUB_BASH=lc.find_bash())
        e["WIKI_CACHE"] = ""  # off: unset now means ~/code/wiki-cache (#1440)
        e.pop("HEAVY_HELD", None)

        def check(*args, **env):
            return subprocess.run([lc.find_bash(), "tools/rail/check.sh", *args], cwd=repo, capture_output=True, text=True, env=dict(e, **env))
        turn, held, listed = check("--no-cache"), check("--no-cache", HEAVY_HELD="1"), check("--list")
    return (turn.stdout.count("HEAVY") == 1 and "HEAVY --wait 900 bash tools/rail/check.sh --no-cache" in turn.stdout
            and turn.stdout.count("BASE static") == 1 and turn.returncode == 1
            and "HEAVY" not in held.stdout and "BASE static" in held.stdout and held.returncode == 1
            and "HEAVY" not in listed.stdout and listed.returncode == 0)


def case_check_sh_no_pathconv():
    """With MSYS_NO_PATHCONV=1 (a common Git Bash setting) check.sh still hands local_check a bash it can
    start: every step runs (no 'rc=127 cannot start /usr/bin/bash')."""
    d = mkrepo(OK)
    os.makedirs(os.path.join(d, "tools", "rail"), exist_ok=True)
    shutil.copy(os.path.join(REPO, "tools", "rail", "check.sh"), os.path.join(d, "tools", "rail", "check.sh"))
    shutil.copy(os.path.join(HERE, "local_check.py"), os.path.join(d, "tools", "ci", "local_check.py"))
    put(d, "tools/ci/base_checks.py", BASE_STUB)
    put(d, "tools/ci/bundle_shape.py", SHAPE_STUB)
    e = dict(os.environ, MSYS_NO_PATHCONV="1", MSYS2_ARG_CONV_EXCL="*")
    e["WIKI_CACHE"] = ""  # off: unset now means ~/code/wiki-cache (#1440)
    e.pop("LOCAL_CHECK_BASH", None)
    r = subprocess.run([lc.find_bash(), "tools/rail/check.sh", "--no-cache"], cwd=d, capture_output=True,
                       text=True, env=e)
    out = r.stdout + r.stderr
    return r.returncode == 0 and "cannot start" not in out and "ran=3 red=0" in out


def case_find_bash_skips_msys_path():
    """LOCAL_CHECK_BASH=/usr/bin/bash (unconverted MSYS path): on Windows it is passed over for a bash that
    starts; a step runs through the result."""
    old = os.environ.get("LOCAL_CHECK_BASH")
    os.environ["LOCAL_CHECK_BASH"] = "/usr/bin/bash"
    try:
        b = lc.find_bash()
        rc, out, _ = lc.run_step(mkrepo(OK), "echo s1-bash-ok", {})
    finally:
        if old is None:
            os.environ.pop("LOCAL_CHECK_BASH", None)
        else:
            os.environ["LOCAL_CHECK_BASH"] = old
    return rc == 0 and "s1-bash-ok" in out and (os.name != "nt" or not b.startswith("/"))


def case_find_bash_none_fails_closed():
    """No usable bash anywhere -> exit naming what was tried, never a bare 'bash' or a guess."""
    old, which = os.environ.get("LOCAL_CHECK_BASH"), lc.shutil.which
    os.environ["LOCAL_CHECK_BASH"] = os.path.join(tempfile.gettempdir(), "no-such-dir-s1", "bash")
    lc.shutil.which = lambda *a, **k: None
    try:
        lc.find_bash()
        return False
    except SystemExit as ex:
        return "no usable bash found (tried: " in str(ex) and "no-such-dir-s1" in str(ex)
    finally:
        lc.shutil.which = which
        if old is None:
            os.environ.pop("LOCAL_CHECK_BASH", None)
        else:
            os.environ["LOCAL_CHECK_BASH"] = old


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


SCOPE_STEPS = step("A", "echo a") + step("B", "echo b")
SCOPE_ROWS = {lc.INPUTS: "# rows\nA\tcontent/a/*\n"}


def put(d, rel, body="x\n"):
    os.makedirs(os.path.dirname(os.path.join(d, rel)), exist_ok=True)
    with open(os.path.join(d, rel), "w", newline="\n") as f:
        f.write(body)


def case_changed_miss_scopes():
    """A step whose inputs did not change is SCOPED; a step with no row still runs."""
    d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
    put(d, "content/b/x.txt")
    rc, out = run(d, "--no-cache", "--changed", "HEAD")
    return (rc == 0 and has(out, "SCOPED rc=- 0.0s A", "ok rc=0", "s B\n", "scoped=1", "changed=1 base=HEAD")
            and "wall=" in out)


def case_changed_hit_runs():
    d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
    put(d, "content/a/deep/y.txt")
    rc, out = run(d, "--no-cache", "--changed", "HEAD")
    return rc == 0 and "SCOPED" not in out and has(out, "s A\n", "scoped=0")


def case_changed_no_row_red_still_red():
    """must-fail: scoping never hides a red step that has no inputs row."""
    d = mkrepo(step("A", "echo a") + step("B", "python3 -c 'import sys; sys.exit(4)'"), files=SCOPE_ROWS)
    put(d, "content/b/x.txt")
    rc, out = run(d, "--no-cache", "--changed", "HEAD")
    return rc == 1 and has(out, "RED rc=4", "SCOPED rc=- 0.0s A")


def case_changed_run_all_triggers():
    """A change to shared tools, a .sym, a configs file or the workflow runs every step."""
    ok = True
    for rel in ("tools/ci/x.py", ".data/symbols/npc.sym", "content/q/configs/Refs.kt", "content/x/y.sym",
                ".github/workflows/other.yml", "engine/game/A.kt"):
        d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
        put(d, rel)
        rc, out = run(d, "--no-cache", "--changed", "HEAD")
        ok &= rc == 0 and "SCOPED" not in out and f"all=[{rel} changed]" in out
    return ok


def case_changed_bad_base_runs_all():
    """must-fail-safe: an unreadable diff runs everything."""
    d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
    put(d, "content/b/x.txt")
    rc, out = run(d, "--no-cache", "--changed", "no-such-ref")
    return rc == 0 and "SCOPED" not in out and has(out, "changed=? base=no-such-ref", "could not be read")


def case_changed_committed_diff():
    """Commits since BASE count, not only the working tree."""
    d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
    base = subprocess.run(["git", "-C", d, "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
    put(d, "content/a/z.txt")
    for cmd in (["add", "-A"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "y"]):
        subprocess.run(["git", "-C", d] + cmd, check=True, capture_output=True)
    rc, out = run(d, "--no-cache", "--changed", base)
    return rc == 0 and "SCOPED" not in out and "changed=1" in out


def case_changed_rename_away_runs_all():
    """r1 #3 must-fail-safe: a .sym moved to a non-trigger path still runs everything (--no-renames)."""
    d = mkrepo(SCOPE_STEPS, files=dict(SCOPE_ROWS, **{"content/q/x.sym": "a=1\n" * 20}))
    base = subprocess.run(["git", "-C", d, "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
    os.makedirs(os.path.join(d, "content", "b"), exist_ok=True)
    for cmd in (["mv", "content/q/x.sym", "content/b/x.txt"],
                ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "mv"]):
        subprocess.run(["git", "-C", d] + cmd, check=True, capture_output=True)
    rc, out = run(d, "--no-cache", "--changed", base)
    return rc == 0 and "SCOPED" not in out and "all=[content/q/x.sym changed]" in out


def case_inputs_rows_checked():
    """An inputs row naming no step, or with no globs, is unclassified (anti-drift)."""
    d = mkrepo(SCOPE_STEPS, files={lc.INPUTS: "Gone\tcontent/*\nB\t\n"})
    rc, out = run(d, "--list")
    return rc == 1 and has(out, "inputs row names no step: Gone", "inputs row without globs: B")


def case_plain_run_never_scoped():
    """Without --changed (CI, check.sh default) nothing is scoped."""
    d = mkrepo(SCOPE_STEPS, files=SCOPE_ROWS)
    put(d, "content/b/x.txt")
    rc, out = run(d, "--no-cache")
    return rc == 0 and "SCOPED" not in out and "scoped=0" in out


def case_real_inputs_rows_valid():
    """The real inputs file names real steps (each row a fixture step, no stale names)."""
    rows, _ = lc.plan(REPO)
    inputs, problems = lc.load_inputs(REPO, {n for n, _, _ in rows})
    # r1 #1: Quest check fixtures walks the real quest sources (case_real_repo_coverage): never scoped.
    return (not problems and len(inputs) >= 1 and "Quest check fixtures (G1)" not in inputs
            and all(re.search(r"fixtures(?: \([A-Z]\d+\))?$", n) for n in inputs))


FEAT = '[feature.static-gates]\nsignals = ["FOO-FIXTURES cases="]\n[fixtures]\n"tools/ci/bar_test.py" = "BAR-FIXTURES cases="\n'
SIG_STEP = step("A", "python3 -c 'print(\"FOO-FIXTURES cases=3 ok=3\"); print(\"noise\"); print(\"BAR-FIXTURES cases=2 ok=2\")'")


def case_signal_lines_printed():
    rc, out = run(mkrepo(SIG_STEP, files={lc.FEATURES: FEAT}), "--no-cache")
    return (rc == 0 and has(out, "LOCAL-CHECK-SIGNAL A: FOO-FIXTURES cases=3 ok=3", "LOCAL-CHECK-SIGNAL A: BAR-FIXTURES cases=2 ok=2")
            and "noise" not in out)


def case_signal_lines_not_for_red():
    d = mkrepo(step("A", "python3 -c 'print(\"FOO-FIXTURES cases=3 ok=2\"); import sys; sys.exit(1)'"), files={lc.FEATURES: FEAT})
    rc, out = run(d, "--no-cache")
    return rc == 1 and "LOCAL-CHECK-SIGNAL" not in out and "RED rc=1" in out


def case_signal_lines_no_features():
    rc, out = run(mkrepo(SIG_STEP), "--no-cache")
    return rc == 0 and "LOCAL-CHECK-SIGNAL" not in out and "ok rc=0" in out


def case_signal_lines_echo_never():
    return lc.signal_lines('echo "FOO-FIXTURES cases=$n"\nFOO-FIXTURES cases=1 ok=1', ["FOO-FIXTURES cases="]) == \
        ["FOO-FIXTURES cases=1 ok=1"]


def case_signal_lines_capped():
    return len(lc.signal_lines("\n".join(f"FOO-FIXTURES cases={i}" for i in range(50)), ["FOO-FIXTURES cases="])) == lc.SIGNAL_MAX


def case_signals_of_real_repo():
    s = lc.signals_of(os.path.join(HERE, "..", ".."))
    return "CACHE-PRUNE-FIXTURES cases=" in s and "BASELINE-RATCHET " in s and "BOOT OK after " not in s


CASES_SIGNALS = [
    ("signals: a green step's signal lines are printed (LOCAL-CHECK-SIGNAL), other output is not", case_signal_lines_printed),
    ("signals (must-fail): a red step prints no LOCAL-CHECK-SIGNAL line", case_signal_lines_not_for_red),
    ("signals (must-fail): no features.toml, no signal lines (verify then finds them missing)", case_signal_lines_no_features),
    ("signals (must-fail): an echo line never carries a signal", case_signal_lines_echo_never),
    ("signals: at most SIGNAL_MAX lines per step", case_signal_lines_capped),
    ("signals: the real features.toml gives the static-gates and fixture signals, not the boot row's", case_signals_of_real_repo),
]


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
    ("pass: the twin forms are known, and run as their plain forms here", case_cond_skip_main_twin),
    ("fail: no boot job", case_no_boot_job),
    ("fail: a kotlin.test import (local extra)", case_kotlin_test_import),
    ("fail: the Wiki grade without WIKI_CACHE needs an allow row", case_wiki_unallowed),
    ("wiki: only the specs changed against origin/main are graded, with that cache", case_wiki_grades_only_changed_specs),
    ("wiki (must-fail): a changed spec below the bar is red, even before a passing one", case_wiki_changed_spec_below_bar_is_red),
    ("wiki: WIKI_CACHE unset reads ~/code/wiki-cache", case_wiki_default_is_home_code_wiki_cache),
    ("wiki: no cache (CI) skips with a warning naming the changed spec, no red", case_wiki_none_warns_on_changed_spec),
    ("wiki: no cache and no changed spec: no warning", case_wiki_none_no_changed_spec_no_warning),
    ("pass: a missing cache is copied (not linked) from RSMOD_CACHE", case_cache_copied),
    ("fail: no cache anywhere runs nothing", case_cache_missing_everywhere),
    ("fail: no RSMOD_CACHE set and no cache: no default path", case_cache_no_source_set),
    ("fail: a link or junction as the cache dir", case_cache_link_rejected),
    ("fail: a command after merged punctuation (a;( ||( )| |& <( >( ...) counts", case_punct_runs),
    ("fail: a folded run: > scalar is refused", case_folded_rejected),
    ("pass: step env values unquoted, comments dropped", case_env_scalars),
    ("job env is applied; job defaults: are refused", case_job_env_and_defaults),
    ("workflow env layered under job/step env; flow env: and workflow defaults: refused", case_env_forms),
    ("a single-quoted value with a trailing comment still unescapes ''", case_single_quote_comment_unescaped),
    ("is_link sees a junction/symlink without os.path.isjunction (Python < 3.12)", case_is_link_without_isjunction),
    ("fail: rc=127 through main is red and named", case_127_through_main),
    ("fail: a hung step times out red (124)", case_timeout),
    ("fail: a git grep error in the kotlin.test extra is red", case_kotlin_git_error_red),
    ("fail: an empty cache dir", case_cache_empty_dir),
    ("fail: a cache missing an archive idx255 lists", case_cache_partial_idx),
    ("fail: an incomplete RSMOD_CACHE source", case_cache_bad_source),
    ("check.sh passes local_check's exit through", case_check_sh_passes_exit),
    ("check.sh takes its turn through heavy.py beside the checkout, once", case_check_sh_takes_turns),
    ("check.sh steps start under MSYS_NO_PATHCONV=1 (no rc=127 /usr/bin/bash)", case_check_sh_no_pathconv),
    ("find_bash passes over an MSYS /usr/bin/bash on Windows; a step runs", case_find_bash_skips_msys_path),
    ("fail: no usable bash -> exit naming what was tried", case_find_bash_none_fails_closed),
    ("the runner's bash is an absolute path, never WSL's launcher", case_bash_absolute),
    ("anti-drift: the real batch-boot.yml boot job is fully classified", case_real_workflow_classified),
    ("--changed: a step whose inputs did not change is scoped, no-row steps run", case_changed_miss_scopes),
    ("--changed: a matching change runs the step", case_changed_hit_runs),
    ("fail: --changed never hides a red step without an inputs row", case_changed_no_row_red_still_red),
    ("--changed: tools, .sym, configs, workflow, engine changes run everything", case_changed_run_all_triggers),
    ("--changed: an unreadable diff runs everything", case_changed_bad_base_runs_all),
    ("--changed: commits since BASE count", case_changed_committed_diff),
    ("fail: an inputs row naming no step or with no globs", case_inputs_rows_checked),
    ("--changed: a trigger file moved away still runs everything", case_changed_rename_away_runs_all),
    ("a plain run (CI) never scopes", case_plain_run_never_scoped),
    ("the real inputs file names only real fixture steps", case_real_inputs_rows_valid),
] + CASES_SIGNALS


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
