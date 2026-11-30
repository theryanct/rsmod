#!/usr/bin/env python3
"""False-green guard for the sharded integration run (2026-11-29, multinpc-combat: a test class that
never compiled/ran must never look like a pass).

Every integration source file that declares tests (@Test/@ParameterizedTest/@TestFactory) must have a
JUnit result (TEST-<pkg>.<FileStem>*.xml testsuite) with at least one test case, from whichever shard
ran it. Reports: expected files, matched, missing, and suites with 0 test cases. Exit 1 on any missing
or empty suite unless it is listed in tools/ci/integ_evidence_allow.tsv (path<TAB>owner<TAB>reason).

Usage: python3 -I tools/ci/integ_evidence.py [results root, default .] [--out .data/integ/evidence.tsv]
"""
import os
import re
import sys

ROOTS = ("api", "content", "engine", "server")
# An annotation at the start of a line (not "@Test" inside a KDoc comment or a string).
TEST_RX = re.compile(r"^\s*@(Test|ParameterizedTest|TestFactory|RepeatedTest)\b", re.M)
PKG_RX = re.compile(r"^\s*package\s+([\w.]+)", re.M)
SUITE_RX = re.compile(r'<testsuite\b[^>]*\bname="([^"]+)"[^>]*\btests="(\d+)"')


def source_tests(repo):
    out = {}
    for root in ROOTS:
        for dp, dns, fns in os.walk(os.path.join(repo, root)):
            dns[:] = [d for d in dns if d not in ("build", ".gradle")]
            if "/src/integration/" not in dp.replace(os.sep, "/") + "/":
                continue
            for fn in fns:
                if not fn.endswith(".kt"):
                    continue
                p = os.path.join(dp, fn)
                s = open(p, encoding="utf-8", errors="replace").read()
                if not TEST_RX.search(s):
                    continue
                m = PKG_RX.search(s)
                out[os.path.relpath(p, repo).replace(os.sep, "/")] = (m.group(1) if m else "") + "." + fn[:-3]
    return out


def result_suites(results):
    suites = {}
    for dp, _, fns in os.walk(results):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                head = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read(4000)
                m = SUITE_RX.search(head)
                if m:
                    suites[m.group(1)] = suites.get(m.group(1), 0) + int(m.group(2))
    return suites


def main(argv):
    results = "."
    out = ".data/integ/evidence.tsv"
    args = list(argv)
    if "--out" in args:
        i = args.index("--out"); out = args[i + 1]; del args[i:i + 2]
    if args:
        results = args[0]
    repo = "."
    allow = {}
    ap = os.path.join(repo, "tools/ci/integ_evidence_allow.tsv")
    if os.path.exists(ap):
        for line in open(ap, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                allow[line.split("\t")[0].strip()] = line.rstrip("\n")
    expected = source_tests(repo)
    suites = result_suites(results)
    rows, missing, empty = [], [], []
    for path, fqn in sorted(expected.items()):
        hits = {n: c for n, c in suites.items() if n == fqn or n.startswith(fqn + "$")}
        cases = sum(hits.values())
        status = "ran" if cases > 0 else ("EMPTY" if hits else "MISSING")
        if status != "ran" and path in allow:
            status += "(allowed)"
        elif status == "MISSING":
            missing.append(path)
        elif status == "EMPTY":
            empty.append(path)
        rows.append(f"{path}\t{fqn}\t{status}\t{cases}")
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        f.write("path\tclass\tstatus\tcases\n" + "\n".join(rows) + "\n")
    ran = sum(1 for r in rows if "\tran\t" in r)
    print(f"integ-evidence: {len(expected)} test files, {ran} ran, {len(missing)} missing, {len(empty)} with 0 cases, "
          f"{len(suites)} result suites")
    for p in missing:
        print(f"  MISSING (no JUnit result: did it compile? was it filtered out?): {p}")
    for p in empty:
        print(f"  EMPTY (suite ran 0 tests): {p}")
    stale = [p for p in allow if p not in expected]
    for p in stale:
        print(f"  note: allowlist row no longer matches a test file: {p}")
    return 1 if missing or empty else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
