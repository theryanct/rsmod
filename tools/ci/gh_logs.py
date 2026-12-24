"""One reader of a job's log through gh, for every tool in tools/ci (12-24).

gh 2.107.0 (the runners' since 2026-12-10, probe run 51494910410) refuses to print a body that holds terminal escape
sequences: "the response contains terminal escape sequences; pass --allow-escape-sequences to output it anyway". Every
job log does (the ESC[36;1m ... ESC[0m around each echoed script line). gh 2.94.0 (the laptop's) has no such flag and
stops with "unknown flag". So: ask plainly; only if gh answers with exactly that refusal, ask once more with the flag.

Fails closed: any other error, a timeout or an empty body raises GhLogError. The body comes back as the readers got it
before (text mode, UTF-8, bad bytes replaced): no line is stripped, no escape removed. No token is handled here: gh does.
"""
import re
import subprocess

FLAG = "--allow-escape-sequences"
REFUSAL = "the response contains terminal escape sequences"
TIMEOUT = 120


class GhLogError(RuntimeError):
    pass


def _ask(args, run, timeout):
    try:
        return run(args, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    except subprocess.TimeoutExpired:
        raise GhLogError(f"gh {' '.join(args[1:3])}: no answer in {timeout} s") from None
    except OSError as e:
        raise GhLogError(f"gh could not be started: {str(e)[:120]}") from None


def job_log(repo, job_id, run=subprocess.run, timeout=TIMEOUT):
    """The log of job [job_id] of [repo] as text. Raises GhLogError when it can't be read in full."""
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", str(repo)) or not re.fullmatch(r"[0-9]+", str(job_id)):
        raise GhLogError(f"not a repo and job id: {repo!r} {job_id!r}")
    path = f"repos/{repo}/actions/jobs/{job_id}/logs"
    p = _ask(["gh", "api", path], run, timeout)
    if p.returncode and REFUSAL in (p.stderr or "") and FLAG in (p.stderr or ""):  # a gh that has the flag, and wants it
        p = _ask(["gh", "api", FLAG, path], run, timeout)
    if p.returncode:
        raise GhLogError(f"gh api .../jobs/{job_id}/logs: rc {p.returncode}: {(p.stderr or '').strip()[:200]}")
    if not p.stdout:
        raise GhLogError(f"gh api .../jobs/{job_id}/logs: an empty log")
    return p.stdout
