#!/usr/bin/env python3
"""The laptop ticket's Wiki row (12-24, A1 review B2): what content_steps ran on the laptop with the Wiki and leaves out
when it runs without it (ticket_checks.py clears WIKI_CACHE on a runner, so a runner and the laptop give one answer),
run here WITH the Wiki:

  1. speclint    quest_speclint.py --all --wiki-only: its Wiki rules (wiki_page, no_silent_talk, the dump.npc names)
  2. wiki tests  quest_spec_tools_test.py --wiki-row: exactly its six Wiki tests (WIKI_TESTS), none may skip
  3. wiki grade  ONLY with --with-grade (off by default): quest_grade.py on every quest spec, each spec judged by its
                 own exit code. local_check.py's "Quest spec Wiki grade (local)" step runs only when the WIKI_CACHE
                 env is set; the laptop's ticket runs content_steps without it, and CI has no Wiki, so that step has
                 never run anywhere (SKIPPED on both). Turning it on is a NEW check (unknown reds): the owner's call,
                 on the backlog; A1 loses nothing by leaving it off.

    python3 -I tools/quest-check/wiki_row.py --wiki DIR [--repo .] [--with-grade]

One line per part, then `WIKI-ROW speclint=.. tests=..` (and `grade=..` with the flag). Exit 0 only when every part run
is green. Fails closed: no Wiki folder, no spec (with the grade), a part that gives no answer = red.

WHEN THE ROW IS REQUIRED: stated once, in main's tools/ci/speclint_wiki_paths.txt (one prefix a line), and read only
by needed() below; the laptop ticket hook asks it (`needed --list MAIN_LIST PATH...`, exit 0 = required) and nothing
else holds the rule. Fails closed: an unreadable or empty list, or a change to the list itself = required."""
import argparse
import glob
import os
import subprocess
import sys

QC = "tools/quest-check"
PARTS = ("speclint", "tests", "grade")
TIMEOUT = 600


def run(cmd, repo, wiki, line=None):
    """(exit code, the last line said). With [line]: the last STDOUT line that starts with it, if any (12-25: the six
    tests print their count line on stdout and unittest's "OK" on stderr, after it, so the plain last line was "OK")."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env["WIKI_CACHE"] = wiki
    try:
        r = subprocess.run(cmd, cwd=repo, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
                           timeout=TIMEOUT, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired:
        return None, f"timed out after {TIMEOUT} s"
    tail = [x for x in (r.stdout + r.stderr).splitlines() if x.strip()]
    said = [x.strip() for x in r.stdout.splitlines() if line and x.startswith(line)]
    if said:
        return r.returncode, said[-1][:200]
    return r.returncode, (tail[-1][:200] if tail else "no output")


def speclint(repo, wiki):
    rc, last = run([sys.executable, "-I", f"{QC}/quest_speclint.py", "--all", "--wiki-only", "--repo", ".", "--wiki", wiki],
                   repo, wiki)
    return rc == 0, last


def tests(repo, wiki):
    rc, last = run([sys.executable, "-I", f"{QC}/quest_spec_tools_test.py", "--wiki-row"], repo, wiki,
                   line="SPEC-TOOLS-WIKI-ROW ran=")
    return rc == 0 and last.startswith("SPEC-TOOLS-WIKI-ROW ") and " failed=0" in last, last


def grade(repo, wiki):
    specs = sorted(glob.glob(os.path.join(repo, "content", "quests", "specs", "*.toml")))
    if not specs:
        return False, "no quest spec under content/quests/specs: nothing graded"
    red = []
    for s in specs:
        rel = os.path.relpath(s, repo).replace(os.sep, "/")
        rc, last = run([sys.executable, "-I", f"{QC}/quest_grade.py", rel, "--repo", "."], repo, wiki)
        if rc != 0:
            red.append(f"{os.path.basename(s)} ({last[:80]})")
    return not red, (f"{len(specs)} specs graded" if not red else f"{len(red)} of {len(specs)} red: " + "; ".join(red[:5]))


LIST = "tools/ci/speclint_wiki_paths.txt"


def prefixes(text):
    """The list's prefixes (comments and blank lines dropped), or None when there is none."""
    out = [x.strip() for x in (text or "").splitlines() if x.strip() and not x.strip().startswith("#")]
    return out or None


def needed(changed, text):
    """Whether a release that changes [changed] (repo paths) needs the Wiki row, by the list [text] (main's copy)."""
    pre = prefixes(text)
    if pre is None:
        return True  # unreadable or empty: every release
    return any(p == LIST or any(p.startswith(x) for x in pre) for p in changed)


def main(argv):
    if argv[:1] == ["needed"]:
        ap = argparse.ArgumentParser(prog="wiki_row.py needed")
        ap.add_argument("--list", required=True)
        ap.add_argument("paths", nargs="*")
        a = ap.parse_args(argv[1:])
        try:
            with open(a.list, encoding="utf-8") as f:
                text = f.read()
        except OSError:
            text = None
        yes = needed(a.paths, text)
        print(f"WIKI-ROW-NEEDED {'yes' if yes else 'no'}")
        return 0 if yes else 1
    ap = argparse.ArgumentParser()
    ap.add_argument("--wiki", required=True)
    ap.add_argument("--repo", default=".")
    ap.add_argument("--with-grade", action="store_true", help="also the Wiki grade (never run before: a new check)")
    a = ap.parse_args(argv)
    repo, wiki = os.path.abspath(a.repo), os.path.abspath(a.wiki)
    if not os.path.isdir(wiki):
        print(f"WIKI-ROW RED no Wiki folder at {wiki}: nothing was judged")
        return 1
    res = {}
    parts = (("speclint", speclint), ("tests", tests)) + ((("grade", grade),) if a.with_grade else ())
    for name, f in parts:
        ok, line = f(repo, wiki)
        res[name] = ok
        print(f"WIKI-ROW-PART {name} {'ok' if ok else 'RED'}: {line}")
    if not a.with_grade:
        print("WIKI-ROW-PART grade off: never run before A1 (no WIKI_CACHE on the laptop, no Wiki on CI); --with-grade")
    print("WIKI-ROW " + " ".join(f"{n}={'ok' if res[n] else 'RED'}" for n in PARTS if n in res))
    return 0 if all(res.values()) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
