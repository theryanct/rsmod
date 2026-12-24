"""Fixtures for gh_logs.job_log (12-24): both gh versions, the refusal, and every way it must fail closed.

Run: python -I tools/ci/gh_logs_test.py
"""
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402

REFUSED = ("the response contains terminal escape sequences; pass --allow-escape-sequences to output it anyway\n")
BODY = "\ufeff2026-12-24T02:14:34.1Z \x1b[36;1mecho x\x1b[0m\r\n2026-12-24T02:14:35.1Z WHAT: a b\n"


class P:
    def __init__(self, rc, out="", err=""):
        self.returncode, self.stdout, self.stderr = rc, out, err


def fake(*answers):
    """A subprocess.run that gives [answers] in turn and records each argv."""
    calls, left = [], list(answers)

    def run(args, **kw):
        calls.append(list(args))
        assert kw.get("text") and kw.get("encoding") == "utf-8" and kw.get("timeout"), kw
        a = left.pop(0)
        if isinstance(a, BaseException):
            raise a
        return a
    return run, calls


def raises(fn):
    try:
        fn()
    except gh_logs.GhLogError as e:
        return str(e)
    return None


CASES = []


def case(fn):
    CASES.append(fn)
    return fn


@case
def old_gh_reads_plainly():
    run, calls = fake(P(0, BODY))
    assert gh_logs.job_log("o/r", 7, run=run) == BODY
    assert calls == [["gh", "api", "repos/o/r/actions/jobs/7/logs"]]


@case
def new_gh_refuses_then_flag_reads():
    run, calls = fake(P(1, "", REFUSED), P(0, BODY))
    assert gh_logs.job_log("o/r", "7", run=run) == BODY
    assert calls[1] == ["gh", "api", "--allow-escape-sequences", "repos/o/r/actions/jobs/7/logs"], calls


@case
def body_comes_back_unchanged():  # no line stripped, no escape removed, BOM kept
    run, _ = fake(P(1, "", REFUSED), P(0, BODY))
    out = gh_logs.job_log("o/r", 7, run=run)
    assert "\x1b[36;1m" in out and out.startswith("\ufeff") and "WHAT: a b" in out


@case
def flag_read_failing_is_red():
    run, _ = fake(P(1, "", REFUSED), P(1, "", "HTTP 404"))
    assert "rc 1" in (raises(lambda: gh_logs.job_log("o/r", 7, run=run)) or "")


@case
def flag_read_refused_again_is_red():
    run, calls = fake(P(1, "", REFUSED), P(1, "", REFUSED))
    assert raises(lambda: gh_logs.job_log("o/r", 7, run=run)) and len(calls) == 2


@case
def other_error_no_retry():
    run, calls = fake(P(1, "", "HTTP 410: gone"))
    assert raises(lambda: gh_logs.job_log("o/r", 7, run=run)) and len(calls) == 1


@case
def refusal_without_flag_name_no_retry():  # only exactly gh's refusal earns the flag
    run, calls = fake(P(1, "", "the response contains terminal escape sequences\n"))
    assert raises(lambda: gh_logs.job_log("o/r", 7, run=run)) and len(calls) == 1


@case
def unknown_flag_never_sent_first():  # the laptop's gh 2.94.0 stops on an unknown flag: the first ask is plain
    run, calls = fake(P(0, BODY))
    gh_logs.job_log("o/r", 7, run=run)
    assert gh_logs.FLAG not in calls[0]


@case
def empty_body_is_red():
    run, _ = fake(P(0, ""))
    assert "empty" in (raises(lambda: gh_logs.job_log("o/r", 7, run=run)) or "")


@case
def empty_after_flag_is_red():
    run, _ = fake(P(1, "", REFUSED), P(0, ""))
    assert "empty" in (raises(lambda: gh_logs.job_log("o/r", 7, run=run)) or "")


@case
def timeout_is_red():
    run, _ = fake(subprocess.TimeoutExpired(["gh"], 1))
    assert "no answer" in (raises(lambda: gh_logs.job_log("o/r", 7, run=run)) or "")


@case
def no_gh_is_red():
    run, _ = fake(FileNotFoundError("gh"))
    assert "could not be started" in (raises(lambda: gh_logs.job_log("o/r", 7, run=run)) or "")


@case
def bad_ids_never_asked():
    run, calls = fake()
    for repo, job in (("o/r", "7/../x"), ("o/r", ""), ("o", 7), ("o/r;x", 7), ("o/r", "7 --method=DELETE")):
        assert raises(lambda: gh_logs.job_log(repo, job, run=run)), (repo, job)
    assert calls == []


SCAN = __import__("re").compile(r"actions/jobs/.*/logs")  # per line: crosses quotes, blanks and {...} (3.2b review a)


@case
def scan_catches_every_spelling():
    """The old reads this release replaced, and the shapes a new one could take: each must be caught."""
    must = [
        'texts = list(ex.map(lambda j: sh("gh", "api", f"repos/{REPO}/actions/jobs/{j[\'databaseId\']}/logs",',  # verify
        'log = gh_text(f"repos/{REPO}/actions/jobs/{job[\'id\']}/logs")',  # metrics_ci
        'p = "repos/" + repo + "/actions/jobs/" + str(j) + "/logs"',  # a split string
        "gh api repos/$GITHUB_REPOSITORY/actions/jobs/$JOB/logs",  # a workflow step
        'self._run("api", f"repos/{self.repo}/actions/jobs/{keys[0]}/logs")',  # round_start
    ]
    missed = [m for m in must if not SCAN.search(m)]
    assert not missed, f"the scan misses {missed}"


@case
def every_reader_goes_through_here():
    """No file in tools/ci or tools/rail but this one asks gh for a job log by itself (a seventh reader can't slip in).
    `gh run view --log` (release_evidence) and `--log-failed` (rail/focused.sh) are another command, not refused."""
    here = os.path.dirname(os.path.abspath(__file__))
    tools = os.path.dirname(here)
    bad = []
    for d in (os.path.join(tools, "ci"), os.path.join(tools, "rail"), os.path.join(tools, "..", ".github", "workflows")):
        for root, _, files in os.walk(d):
            for fn in files:
                if not fn.endswith((".py", ".sh", ".yml", ".yaml")) or fn in ("gh_logs.py", "gh_logs_test.py") \
                        or fn.endswith("_test.py"):
                    continue
                with open(os.path.join(root, fn), encoding="utf-8", errors="replace") as f:
                    for n, line in enumerate(f, 1):
                        # tree_reuse asks through api(path, raw=True) = gh_json, which hands a log path to gh_logs
                        # (tree_reuse_reads_through_here proves it); its regex line names the path too.
                        ok = fn == "tree_reuse.py" and ("raw=True" in line or "re.fullmatch" in line)
                        if SCAN.search(line) and not ok:
                            bad.append(f"{fn}:{n}")
    assert not bad, "job log read outside gh_logs: " + ", ".join(bad)


@case
def tree_reuse_reads_through_here():
    import tree_reuse
    run, calls = fake(P(1, "", REFUSED), P(0, BODY))
    assert tree_reuse.gh_json("repos/o/r/actions/jobs/9/logs", run=run, raw=True) == BODY
    assert calls[1][2] == gh_logs.FLAG
    run, _ = fake(P(1, "", "HTTP 404"))
    try:
        tree_reuse.gh_json("repos/o/r/actions/jobs/9/logs", run=run, raw=True)
        assert False, "an unreadable log must raise"
    except RuntimeError as e:
        assert not isinstance(e, AssertionError) and "404" in str(e)


@case
def other_readers_import_it():
    import ast
    here = os.path.dirname(os.path.abspath(__file__))
    for fn in ("round_start.py", "short_release.py", "full_count.py", "metrics_ci.py", "verify.py"):
        with open(os.path.join(here, fn), encoding="utf-8") as f:
            src = f.read()
        tree = ast.parse(src)
        names = {a.name for n in ast.walk(tree) if isinstance(n, ast.Import) for a in n.names}
        assert "gh_logs" in names and "gh_logs." in src, f"{fn} does not read logs through gh_logs"


def main():
    bad = 0
    for c in CASES:
        try:
            c()
            print(f"ok   {c.__name__}")
        except AssertionError as e:
            bad += 1
            print(f"FAIL {c.__name__}: {e}")
    print(f"GH-LOGS-FIXTURES cases={len(CASES)} ok={len(CASES) - bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
