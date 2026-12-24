#!/usr/bin/env python3
"""Mutants for tools/ci/reuse_lines.py (12-24, tool release (E)): each refusal is switched off in a temporary copy, and
reuse_lines_test.py must go red for every one; the unchanged copy must pass. Prints REUSE-LINES-MUTANTS mutants=N
killed=K; exit 1 when one survives or a mutant no longer applies (its text moved)."""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
MUT = {
    "1 format: ids that aren't digits": (r"run=(\d+) job=(\d+)", r"run=(\S+) job=(\S+)"),
    "2 job: a line from another job": ('        if j != JOB:\n            problems.append(f"a REUSED line',
                                       '        if False:\n            problems.append(f"a REUSED line'),
    "3 two runs for one kind": ("        if kind in twins and twins[kind] != got:", "        if False:"),
    "4 source outside its list": ('        if t["source"] not in allowed:', "        if False:"),
    "5 another tree": ('        if t["tree"] != own_tree:', "        if False:"),
    "6 source run not green": ('        if r.get("status") != "completed" or r.get("conclusion") != "success":', "        if False:"),
    "6 source job not green": ('        if jb.get("status") != "completed" or jb.get("conclusion") != "success":', "        if False:"),
    "6 another job or run": ('        if jb.get("run_id") != t["run"] or jb.get("name") != jname:', "        if False:"),
    "6 another workflow": ('        if r.get("path") != f".github/workflows/{wf}":', "        if False:"),
    "6 another head": ('        if r.get("head_sha") != t["sha"]:', "        if False:"),
    "6 unreadable twin passes": ('            problems.append(f"REUSED-{kind}: run {t[\'run\']} job {t[\'job\']} can\'t be read"',
                                 '            0 and problems.append(f"REUSED-{kind}: run {t[\'run\']} job {t[\'job\']} can\'t be read"'),
    "7 skipped with no line": ('            if "skipped" in mine:', "            if False:"),
    "8 line and its own job": ('        if any(c != "skipped" for c in mine):', "        if False:"),
    "Real-Run: ignored": ("    if real_run and any(", "    if False and any("),
}


def run_in(d):
    return subprocess.run([sys.executable, "-I", os.path.join(d, "reuse_lines_test.py")], capture_output=True).returncode


def main():
    src = open(os.path.join(HERE, "reuse_lines.py"), encoding="utf-8").read()
    bad, killed = [], 0
    for name, (a, b) in [("unchanged", ("", ""))] + list(MUT.items()):
        if a and src.count(a) != 1:
            bad.append(f"{name}: its text is in reuse_lines.py {src.count(a)} times, not once")
            continue
        d = tempfile.mkdtemp()
        try:
            open(os.path.join(d, "reuse_lines.py"), "w", encoding="utf-8").write(src.replace(a, b) if a else src)
            shutil.copy(os.path.join(HERE, "reuse_lines_test.py"), d)
            rc = run_in(d)
        finally:
            shutil.rmtree(d, ignore_errors=True)
        if not a:
            if rc:
                bad.append("the unchanged copy fails its fixtures")
            continue
        killed += bool(rc)
        print(f"{'killed  ' if rc else 'SURVIVED'} {name}")
        if not rc:
            bad.append(f"{name} survived")
    for x in bad:
        print("BAD", x)
    print(f"REUSE-LINES-MUTANTS mutants={len(MUT)} killed={killed}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
