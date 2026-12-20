#!/usr/bin/env python3
"""Writes tools/ci/test_times.tsv from a green full run's results: seconds per in-game test class (affected_tests.py's large-bundle
rule), how many QH-TRACE lines it left, and which quests it plays from start to finish (base_checks.py: what a picked
class must leave behind, and which quests a part of the suite can judge). By hand, when the numbers have drifted.

Usage: python3 -I tools/ci/test_times.py <results root> <run id>    (the run's junit-xml artifact, module paths kept)
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import full_runner  # noqa: E402


def rows(root):
    quests, force_ok = full_runner.quest_table(), full_runner.force_allowed()
    traced = full_runner.traces_by_file(root)
    out = {}
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                p = os.path.join(dp, fn)
                suite = ET.parse(p).getroot()
                module = re.sub(r"^junit-[^/]*/", "", os.path.relpath(dp, root).replace(os.sep, "/")).split("/build/")[0]
                key = (module, suite.get("name").split("$")[0])
                secs, traces, full = out.get(key, (0.0, 0, set()))
                lines = traced.get(p, [])
                done = {d for q, (d, _, comp) in quests.items() if full_runner.plays(lines, q, comp, d in force_ok)} if lines else set()
                out[key] = (secs + float(suite.get("time", 0)), traces + len(lines), full | done)
    return out


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    table = rows(argv[0])
    with open(os.path.join(HERE, "test_times.tsv"), "w", encoding="utf-8", newline="\n") as f:
        f.write(f"# Written by tools/ci/test_times.py from full run {argv[1]}. traces = QH-TRACE lines; full = quests it plays start to finish.\n"
                "# module<TAB>class<TAB>seconds<TAB>traces<TAB>full\n")
        for (m, c), (s, t, q) in sorted(table.items()):
            f.write(f"{m}\t{c}\t{s:.1f}\t{t}\t{','.join(sorted(q))}\n")
    print(f"{len(table)} classes, {sum(v[0] for v in table.values()) / 60:.1f} min, {sum(bool(v[1]) for v in table.values())} with traces, "
          f"{len(set().union(*(v[2] for v in table.values())))} quests played in full")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
