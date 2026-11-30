#!/usr/bin/env python3
"""Swallowed script errors per test class (REPORT-ONLY, 2026-11-30). The script-error recovery logs
SCRIPT_ERROR and keeps the test running, so a test can pass while a script throws. This counts the
SCRIPT_ERROR lines in each class's JUnit XML output (stdout/stderr) and the queue entries dropped for
want of a handler (UNHANDLED-QUEUE / NPC_QUEUE_UNHANDLED), so the blast radius is visible before
these become a gate.

Writes .data/integ/script-errors.tsv (class, script_errors, unhandled_queues, first message) and
prints SCRIPT-ERRORS classes=<n with any> errors=<total> unhandled=<total>. Always exits 0.
Usage: python3 -I tools/ci/script_errors.py [results root, default .]
"""
import html
import os
import re
import sys

SUITE_RX = re.compile(r'<testsuite\b[^>]*\bname="([^"]+)"')
ERR_RX = re.compile(r"SCRIPT_ERROR[^\n<]*")
UNH_RX = re.compile(r"(?:UNHANDLED-QUEUE|NPC_QUEUE_UNHANDLED)[^\n<]*")


def main(argv):
    root = argv[0] if argv else "."
    rows = []
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if not (fn.startswith("TEST-") and fn.endswith(".xml")):
                continue
            text = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read()
            m = SUITE_RX.search(text)
            name = m.group(1) if m else fn[5:-4]
            text = html.unescape(text)
            errs = ERR_RX.findall(text)
            unh = UNH_RX.findall(text)
            if errs or unh:
                first = (errs or unh)[0].strip()[:200].replace("\t", " ")
                rows.append((name, len(errs), len(unh), first))
    rows.sort(key=lambda r: (-r[1], -r[2], r[0]))
    out = os.path.join(".data", "integ", "script-errors.tsv")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        f.write("class\tscript_errors\tunhandled_queues\tfirst\n")
        for r in rows:
            f.write(f"{r[0]}\t{r[1]}\t{r[2]}\t{r[3]}\n")
    print(f"SCRIPT-ERRORS classes={len(rows)} errors={sum(r[1] for r in rows)} "
          f"unhandled={sum(r[2] for r in rows)} (report-only; see script-errors.tsv)")
    for r in rows[:15]:
        print(f"  {r[1]:4d} err {r[2]:3d} unh  {r[0].split('.')[-1]}: {r[3][:120]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
