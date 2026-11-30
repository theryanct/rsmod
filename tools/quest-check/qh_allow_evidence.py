#!/usr/bin/env python3
"""Allowlist-creep guard (manager 2026-11-30): every qh_semantic_allow.tsv row must cite its evidence,
i.e. its note names a source: Quest Helper (QH), the OSRS Wiki, or the cache. Rows that predate the
rule are listed in qh_allow_grandfathered.tsv (quest, check, key) and only shrink: backfill a note or
drop the row, then remove its grandfathered line.

Fails on a row without an evidence word that is not grandfathered, and prints the row counts so the
LIVE report can show allow-row growth. Usage: python3 -I tools/quest-check/qh_allow_evidence.py
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ALLOW = os.path.join(HERE, "qh_semantic_allow.tsv")
GRANDFATHERED = os.path.join(HERE, "qh_allow_grandfathered.tsv")
EVIDENCE = re.compile(r"\b(qh|quest ?helper|wiki|cache)\b", re.I)


def rows(path):
    out = []
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                out.append(line.rstrip("\n").split("\t"))
    return out


def main():
    allow = rows(ALLOW)
    old = {tuple(r[:3]) for r in rows(GRANDFATHERED)}
    bad, stale = [], set(old)
    for r in allow:
        key = tuple(r[:3])
        stale.discard(key)
        note = r[3] if len(r) > 3 else ""
        if EVIDENCE.search(note) or key in old:
            continue
        bad.append(key)
    with_ev = sum(1 for r in allow if len(r) > 3 and EVIDENCE.search(r[3]))
    print(f"qh-allow-evidence: {len(allow)} allow rows ({with_ev} cite QH/Wiki/cache, "
          f"{len(old) - len(stale)} grandfathered), {len(bad)} new without evidence")
    for k in bad:
        print("  NO EVIDENCE (cite QH/Wiki/cache in the note): " + "\t".join(k))
    for k in sorted(stale):
        print("  note: grandfathered row no longer in the allowlist (remove it): " + "\t".join(k))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
