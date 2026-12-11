#!/usr/bin/env python3
"""Event evidence (trust pyramid, 2026-12-10): textshots per test class.

The playthrough runner prints one `TEXTSHOT` line next to every `QH-TRACE` line (each quest state
change): the npcs a client would show (resolved multinpc form + ops, or INVISIBLE), ground items,
the last chat lines, the tile and the before -> after value. This tool reads the JUnit XML, writes
one evidence file per test class (<out>/<Class>.txt: the class's TEXTSHOT lines in order) and an
index, and FAILS when a class traced state changes (QH-TRACE) but left no TEXTSHOT: the evidence
did not get recorded, so nothing proves what the player saw.

Usage: textshots.py <junit-xml-dir> [--out .data/integ/textshots] [--require-any]
  --require-any   also fail when no TEXTSHOT line exists at all (a focused run of a playthrough).
Prints TEXTSHOT-EVIDENCE classes=N lines=M missing=K.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET


def main(argv: list[str]) -> int:
    args = [a for a in argv if not a.startswith("--")]
    root = args[0] if args else "ci-xml"
    out = ".data/integ/textshots"
    if "--out" in argv:
        out = argv[argv.index("--out") + 1]
        args = [a for a in args if a != out]
    require_any = "--require-any" in argv
    os.makedirs(out, exist_ok=True)
    per_class: dict[str, list[str]] = {}
    traces: dict[str, int] = {}
    errors: list[str] = []
    for path in glob.glob(os.path.join(root, "**", "TEST-*.xml"), recursive=True):
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        name = suite.get("name", os.path.basename(path)).split(".")[-1]
        text = "\n".join((e.text or "") for e in suite.iter("system-out"))
        for case in suite.iter("testcase"):
            text += "\n" + "\n".join((e.text or "") for e in case.iter("system-out"))
        shots = [l for l in text.splitlines() if l.startswith("TEXTSHOT\t")]
        errors.extend(f"{name}: {l}" for l in text.splitlines() if l.startswith("TEXTSHOT-ERROR\t"))
        traces[name] = traces.get(name, 0) + sum(1 for l in text.splitlines() if l.startswith("QH-TRACE\t"))
        per_class.setdefault(name, []).extend(shots)
    missing = sorted(c for c, n in traces.items() if n > 0 and not per_class.get(c))
    total = 0
    with open(os.path.join(out, "index.tsv"), "w", encoding="utf-8", newline="\n") as idx:
        idx.write("class\tqh_traces\ttextshots\tinvisible_npcs\n")
        for cls in sorted(per_class):
            shots = per_class[cls]
            if not shots and not traces.get(cls):
                continue
            total += len(shots)
            inv = sum(l.count("=INVISIBLE") for l in shots)
            idx.write(f"{cls}\t{traces.get(cls, 0)}\t{len(shots)}\t{inv}\n")
            if shots:
                with open(os.path.join(out, f"{cls}.txt"), "w", encoding="utf-8", newline="\n") as f:
                    f.write("\n".join(shots) + "\n")
    print(f"TEXTSHOT-EVIDENCE classes={sum(1 for c in per_class if per_class[c])} lines={total} missing={len(missing)}")
    for c in missing:
        print(f"  NO TEXTSHOT: {c} traced {traces[c]} state change(s) but recorded no evidence")
    for e in errors[:20]:
        print(f"  TEXTSHOT-ERROR {e[:300]}")
    if errors:
        print(f"textshots: {len(errors)} evidence error(s): the evidence code threw (fix it; a playthrough isn't failed for it)")
    if missing or errors or (require_any and total == 0):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
