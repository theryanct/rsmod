#!/usr/bin/env python3
"""Every test class runs in exactly one of the full run's parts (2026-12-19; ten since 12-24), compared by name with the test classes in
the source (one file can hold several). A class no part took would look green; one that two parts took lets one part's result hide the other's.

  ran_once.py list <results root> <out.tsv>      in a part: the classes it ran (module<TAB>class<TAB>tests that ran)
  ran_once.py check <folder> <number of parts>   in the report: one list per part, no class in two of them, and every test class in one
"""
import glob
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import base_checks  # noqa: E402
import integ_evidence  # noqa: E402
import verify_logic  # noqa: E402
from uses import TEST_RX  # noqa: E402


def ran(root):
    """{(module, class): tests that ran, so without the switched-off ones} of every result file."""
    return {k: cases - skipped for k, (cases, skipped, _) in base_checks.result_rows(root).items()}


# A class that starts its line is an outer one (ktfmt); abstract ones never run themselves.
CLASS_RX = re.compile(r"^((?:@\w+(?:\([^\n]*\))?\s+)*(?:(?:public|internal|private|open|final|abstract|sealed|data)\s+)*)(class|object|interface)\s+(\w+)", re.M)


def classes_of(text):
    """The outer classes of a test file that declare a test, in order."""
    heads = [m for m in CLASS_RX.finditer(text)]
    ends = [m.start() for m in heads[1:]] + [len(text)]
    return [m.group(3) for m, end in zip(heads, ends)
            if m.group(2) == "class" and not re.search(r"\b(abstract|sealed)\b", m.group(1)) and TEST_RX.search(text, m.end(), end)]


def expected(repo="."):
    """{(module, class)} of every integration test class, but for integ_evidence.py's listed exceptions. A test file in
    which no class is recognised counts under its own name, so it can't drop out unseen."""
    path, allow = os.path.join(repo, "tools/ci/integ_evidence_allow.tsv"), set()
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            allow = {x.split("\t")[0].strip() for x in f if x.strip() and not x.startswith("#")}
    out = set()
    for root in integ_evidence.ROOTS:
        for p in glob.glob(os.path.join(repo, root, "**", "src", "integration", "**", "*.kt"), recursive=True):
            p = os.path.relpath(p, repo).replace(os.sep, "/")
            with open(os.path.join(repo, p), encoding="utf-8", errors="replace") as f:
                text = f.read()
            if p in allow or "/build/" in p or not TEST_RX.search(text):
                continue
            pkg = integ_evidence.PKG_RX.search(text)
            names = classes_of(text) or [os.path.basename(p)[:-3]]
            out |= {(p.split("/src/")[0], (pkg.group(1) if pkg else "") + "." + n) for n in names}
    return out


def switched_off(parts):
    """Classes with a result in which no test ran, but for verify_logic.py's list."""
    return [f"{cls} ({module}) ran no test: switched off, or empty" for rows in parts.values() for (module, cls), n in sorted(rows.items())
            if not n and cls.split(".")[-1] not in verify_logic.SWITCHED_OFF]


def problems(parts, want, every=()):
    """parts: {name: the (module, class) of that part}; every: the classes that have to be in one of them."""
    bad = [f"{len(parts)} lists from {want} parts: {sorted(parts)}"] if len(parts) != want else []
    bad += [f"{name} lists no test class" for name, rows in sorted(parts.items()) if not rows]
    where = {}
    for name, rows in parts.items():
        for r in rows:
            where.setdefault(r, []).append(name)
    bad += [f"{cls} ({module}) ran in no part" for module, cls in sorted(set(every) - set(where))]
    bad += [f"{cls} ({module}) ran, but the search of the source doesn't see it: add its kind of test to TEST_RX in uses.py"
            for module, cls in sorted(set(where) - set(every)) if every]
    return bad + [f"{cls} ({module}) ran in {len(w)} parts: {', '.join(sorted(w))}" for (module, cls), w in sorted(where.items()) if len(w) > 1]


def main(argv):
    if argv[:1] == ["list"] and len(argv) == 3:
        rows = sorted(ran(argv[1]).items())
        os.makedirs(os.path.dirname(argv[2]) or ".", exist_ok=True)
        with open(argv[2], "w", encoding="utf-8", newline="\n") as f:
            f.writelines(f"{m}\t{c}\t{n}\n" for (m, c), n in rows)
        print(f"RAN-ONCE this part ran {len(rows)} classes")
        return 0
    if argv[:1] == ["check"] and len(argv) == 3:
        parts = {}
        for p in glob.glob(os.path.join(argv[1], "ran-part-*.tsv")):
            with open(p, encoding="utf-8") as f:
                parts[os.path.basename(p)[:-4]] = {(m, c): int(n) for m, c, n in (x.rstrip("\n").split("\t") for x in f if x.strip())}
        every = expected()
        bad = problems(parts, int(argv[2]), every) + switched_off(parts) + ([] if every else ["no test class found in the source"])
        for x in bad:
            print("::error::" + x)
        print(f"RAN-ONCE parts={len(parts)} classes={len(set().union(*parts.values()) if parts else ())} in the source={len(every)} problems={len(bad)}")
        return 1 if bad else 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
