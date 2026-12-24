#!/usr/bin/env python3
"""Mutants for tools/ci/reuse_lines.py (12-24, tool release (E)): each refusal is switched off in a temporary copy, and
reuse_lines_test.py must go red for every one; the unchanged copy must pass. Prints REUSE-LINES-MUTANTS mutants=N
killed=K; exit 1 when one survives or a mutant no longer applies (its text moved)."""
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
# Harmless, named as such (3.2 review: "harmless ones named"): with the format loosened, int("1x1") raises before any
# twin is taken, so the reader fails, never passes. These may crash the fixtures; every other mutant must make a case red.
CRASH_IS_SAFE = {"1 format: ids that aren't digits": "int() raises on a non-digit id: the reader stops, nothing passes"}
MUT = {
    "1 format: ids that aren't digits": (r"run=(\d+) job=(\d+)", r"run=(\S+) job=(\S+)"),
    "2 job: a line from another job": ('        if j != JOB:\n            problems.append(f"a REUSED line',
                                       '        if False:\n            problems.append(f"a REUSED line'),
    "3 two lines of one kind (contract 1)": ("        if kind in twins:  # contract 1", "        if False:  # contract 1"),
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
    "8 line and its own job": ('        elif mine != ["skipped"]:', "        elif False:"),
    "8 a line for a job this run lacks (S2)": ('        elif mine != ["skipped"]:', '        elif any(c != "skipped" for c in mine):'),
    "9 a pull_request twin (S1)": ('        if r.get("event") in (None, "pull_request", "pull_request_target"):', "        if False:"),
    "9 a twin's log not read (S1, S3)": ("        problems += [f\"REUSED-{kind}: job {t['job']}: {p}\" for p in proof(kind, got.get(\"log\"), min_units, union)]",
                                         "        pass"),
    "9 the unit limit off (S1)": ("        return [f\"{n[0]} unit testcases, fewer than {min_units}\"] if n[0] < min_units else []",
                                  "        return []"),
    "9 an echoed or mid-line count (S1)": ("UNITS_LINE.fullmatch(x)", "UNITS_LINE.search(x)"),
    "9 FOCUSED-BOOT-STATIC numbers not read (S3)": ('    if not (planned > 0 and ran == planned and word == "green"):',
                                                    "    if False:"),
    "9 FOCUSED-BOOT-STATIC RED read as green (S3)": ('and ran == planned and word == "green"):', "and ran == planned):"),
    # 3.4 reader: BOOTSTATIC is job boot's steps (contract 2), the source asked again (2b), lines read whole (contract 1)
    "2 boot: job boot not given passes": ('        return ["job boot and its steps are not given"]', "        return []"),
    "2 boot: job boot not green passes": ('    if boot.get("status") != "completed" or boot.get("conclusion") != "success":\n        out.append',
                                          "    if False:\n        out.append"),
    "2 boot: an unreadable head list passes": ('''        out.append("the head commit's boot_checks.txt can't be read or names no step")''', "        pass"),
    "2 boot: a listed step that ran passes": ('        if by.get(n) != ["skipped"]:\n            out.append', "        if False:\n            out.append"),
    "2 boot: job boot's steps not asked": ('            problems += [f"REUSED-{kind}: {p}" for p in boot_problems(boot)]', "            pass"),
    "7 boot stood down with no line passes": ("                if boot_stood_down(boot):", "                if False:"),
    "2b: an empty union passes": ("    if not union:\n        return", "    union = union or []\n    if False:\n        return"),
    "2b: a step the source never ran passes": ("    if gone:  # the names first", "    if False:  # the names first"),
    "2b: fewer steps ran than listed passes": ("    if ran < len(union):", "    if False:"),
    "2b: an echoed or mid-line ok line counts": ("OK_LINE.fullmatch(x)", "OK_LINE.search(x)"),
    "2b union_of: main's list dropped": ("    return list(main_names) + [n for n in head_names if n not in main_names]",
                                        "    return list(head_names)"),
    "2b union_of: one empty list still gives a union": ("    if not main_names or not head_names:\n        return []",
                                                        "    if False:\n        return []"),
    "1 whole: the stamp kept": ('    return STAMP_RX.sub("", text or "", count=1).rstrip()', '    return (text or "").rstrip()'),
    "1 whole: an indented line read": ("count=1).rstrip()", "count=1).strip()"),
    "boot_of: two jobs named boot, the first taken": ("    if len(b) != 1:\n        return None", "    if not b:\n        return None"),
    "Real-Run: ignored": ("    if real_run and any(", "    if False and any("),
    # S6 (3.2 review): each kind's source list is pinned; one kind of check never stands for another
    "4 STATIC also from base / unit (S6)": ('"batch-boot.yml:base / static")),', '"batch-boot.yml:base / static", "batch-boot.yml:base / unit")),'),
    "4 UNIT also from base / static (S6)": ('("batch-boot.yml:base / unit",)),', '("batch-boot.yml:base / unit", "batch-boot.yml:base / static")),'),
    "4 core-ci build back as a UNIT source": ('("batch-boot.yml:base / unit",)),', '("batch-boot.yml:base / unit", "core-ci.yml:build")),'),
    "4 BOOTSTATIC also from static (S6)": ('("focused-integ.yml:boot-static",)', '("focused-integ.yml:boot-static", "focused-integ.yml:static")'),
    "as_success flips any job (S6)": ('"success" if n in stood and c == "skipped" else c', '"success" if n in stood else c'),
}


COPIES = ("reuse_lines_test.py", "tree_reuse.py", "gh_logs.py")


def run_in(d):
    """1 only when the fixtures ran to their summary line and a case was red; a crash is no kill (3.2 review L7): 2."""
    r = subprocess.run([sys.executable, "-I", os.path.join(d, "reuse_lines_test.py")], capture_output=True, text=True)
    m = re.search(r"^REUSE-LINES-FIXTURES cases=(\d+) ok=(\d+)$", r.stdout, re.M)
    if not m:
        return 2
    return 1 if r.returncode == 1 and int(m.group(2)) < int(m.group(1)) else r.returncode


def main():
    src = open(os.path.join(HERE, "reuse_lines.py"), encoding="utf-8").read()
    bad, killed = [], 0
    for name, subs in [("unchanged", [])] + list(MUT.items()):
        subs = [subs] if isinstance(subs, tuple) else subs  # one (old, new) or a list of them, applied together
        a = bool(subs)
        moved = [x for x, _ in subs if src.count(x) != 1]
        if moved:
            bad.append(f"{name}: its text is in reuse_lines.py {src.count(moved[0])} times, not once")
            continue
        text = src
        for x, y in subs:
            text = text.replace(x, y)
        d = tempfile.mkdtemp()
        try:
            # The writer (tree_reuse, gh_logs: writer-to-reader cases use its real functions) and the real fixtures
            # (proof lines, the BOOTSTATIC log, both boot_checks lists) come along; only reuse_lines.py is mutated.
            for f in COPIES:
                shutil.copy(os.path.join(HERE, f), d)
            shutil.copytree(os.path.join(HERE, "fixtures"), os.path.join(d, "fixtures"))
            open(os.path.join(d, "reuse_lines.py"), "w", encoding="utf-8").write(text)
            rc = run_in(d)
        finally:
            shutil.rmtree(d, ignore_errors=True)
        if not a:
            if rc:
                bad.append("the unchanged copy fails its fixtures")
            continue
        safe = rc == 2 and name in CRASH_IS_SAFE
        killed += rc == 1 or safe
        print(f"{'killed  ' if rc == 1 else 'safe    ' if safe else 'CRASHED ' if rc == 2 else 'SURVIVED'} {name}"
              + (f" ({CRASH_IS_SAFE[name]})" if safe else ""))
        if rc != 1 and not safe:
            bad.append(f"{name} " + ("crashed the fixtures (no kill)" if rc == 2 else "survived"))
    for x in bad:
        print("BAD", x)
    print(f"REUSE-LINES-MUTANTS mutants={len(MUT)} killed={killed}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
