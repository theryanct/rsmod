#!/usr/bin/env python3
"""Every test class runs in exactly one of the full run's six parts (2026-12-19), compared by name with the test files in
the source. A class no part took would look green; one that two parts took lets one part's result hide the other's.

  ran_once.py list <results root> <out.tsv>      in a part: the classes it ran (module<TAB>class)
  ran_once.py check <folder> <number of parts>   in the report: one list per part, no class in two of them, and every test file in one
"""
import glob
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import integ_evidence  # noqa: E402


def ran(root):
    """{(module, class)} with a result file; nested classes count as their outer class."""
    out = set()
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                out.add((os.path.relpath(dp, root).replace(os.sep, "/").split("/build/")[0], fn[len("TEST-"):-len(".xml")].split("$")[0]))
    return out


def expected(repo="."):
    """{(module, class)} of every integration test file, but for integ_evidence.py's listed exceptions."""
    path, allow = os.path.join(repo, "tools/ci/integ_evidence_allow.tsv"), set()
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            allow = {x.split("\t")[0].strip() for x in f if x.strip() and not x.startswith("#")}
    return {(p.split("/src/")[0], cls) for p, cls in integ_evidence.source_tests(repo).items() if p not in allow}


def problems(parts, want, every=()):
    """parts: {name: {(module, class)}}; every: the classes that have to be in one of them."""
    bad = [f"{len(parts)} lists from {want} parts: {sorted(parts)}"] if len(parts) != want else []
    bad += [f"{name} lists no test class" for name, rows in sorted(parts.items()) if not rows]
    where = {}
    for name, rows in parts.items():
        for r in rows:
            where.setdefault(r, []).append(name)
    bad += [f"{cls} ({module}) ran in no part" for module, cls in sorted(set(every) - set(where))]
    return bad + [f"{cls} ({module}) ran in {len(w)} parts: {', '.join(sorted(w))}" for (module, cls), w in sorted(where.items()) if len(w) > 1]


def main(argv):
    if argv[:1] == ["list"] and len(argv) == 3:
        rows = sorted(ran(argv[1]))
        os.makedirs(os.path.dirname(argv[2]) or ".", exist_ok=True)
        with open(argv[2], "w", encoding="utf-8", newline="\n") as f:
            f.writelines(f"{m}\t{c}\n" for m, c in rows)
        print(f"RAN-ONCE this part ran {len(rows)} classes")
        return 0
    if argv[:1] == ["check"] and len(argv) == 3:
        parts = {}
        for p in glob.glob(os.path.join(argv[1], "ran-part-*.tsv")):
            with open(p, encoding="utf-8") as f:
                parts[os.path.basename(p)[:-4]] = {tuple(x.rstrip("\n").split("\t")) for x in f if x.strip()}
        every = expected()
        bad = problems(parts, int(argv[2]), every) + ([] if every else ["no test file found in the source"])
        for x in bad:
            print("::error::" + x)
        print(f"RAN-ONCE parts={len(parts)} classes={len(set().union(*parts.values()) if parts else ())} test files={len(every)} problems={len(bad)}")
        return 1 if bad else 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
