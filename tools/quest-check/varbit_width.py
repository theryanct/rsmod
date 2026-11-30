#!/usr/bin/env python3
"""Static varbit-width check (2026-11-30: The Golem wrote 4 into a 2-bit varbit, masked, quest stalled).

Finds constant writes to player varbits in content/ and api/ Kotlin:
  setVarbit(Refs.prop, V)  setVar(Refs.prop, V)  VarPlayerIntMapSetter.set(x, Refs.prop, V)
  vars[Refs.prop] = V      x.vars[Refs.prop] = V
where V is an integer literal or a `const val` of the same file, and Refs.prop is a
`val prop = find("name")` inside an `object Refs : VarBitReferences()`. The width comes from the
cache varbit config (config archive 2, group 14: lsb..msb) of the id .data/symbols/varbit.sym
gives that name. Fails on a value that does not fit, unless listed in varbit_width_allow.tsv.

Usage: python3 -I tools/quest-check/varbit_width.py [--cache .data/cache/vanilla]
Runtime half: VarBitOverflowException (integration tests fail on any overflow that runs).
"""
import argparse
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402

CONFIG, VARBIT_GROUP = 2, 14
SYM = os.path.join(ROOT, ".data", "symbols", "varbit.sym")
ALLOW = os.path.join(ROOT, "tools", "quest-check", "varbit_width_allow.tsv")

OBJ_RX = re.compile(r"object\s+(\w+)\s*:\s*VarBitReferences\(\)\s*\{(.*?)\n\}", re.S)
FIND_RX = re.compile(r"\bval\s+(\w+)\s*=\s*find\(\s*\"([^\"]+)\"")
CONST_RX = re.compile(r"\bconst\s+val\s+(\w+)\s*(?::\s*Int)?\s*=\s*(-?\d+)\b")
REF = r"([A-Z]\w*)\.(\w+)"
VAL = r"(-?\d+|[A-Z][A-Z0-9_]*)"
WRITE_RXS = [
    re.compile(r"\bsetVarbit\(\s*" + REF + r"\s*,\s*" + VAL + r"\s*\)"),
    re.compile(r"\bsetVar\(\s*" + REF + r"\s*,\s*" + VAL + r"\s*\)"),
    re.compile(r"VarPlayerIntMapSetter\.set\(\s*[\w.]+\s*,\s*" + REF + r"\s*,\s*" + VAL + r"\s*\)"),
    re.compile(r"\bvars\[\s*" + REF + r"\s*\]\s*=\s*" + VAL + r"\b"),
]


def widths(cache_dir):
    c = Cache(cache_dir)
    out = {}
    for vid, d in c.group_files(CONFIG, VARBIT_GROUP).items():
        p = 0
        while p < len(d):
            op = d[p]; p += 1
            if op == 0:
                break
            if op == 1:
                lsb, msb = d[p + 2], d[p + 3]
                out[vid] = msb - lsb + 1
                p += 4
            else:
                break
    return out


def sym_ids():
    ids = {}
    for line in open(SYM, encoding="utf-8"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) >= 2 and parts[0].isdigit():
            ids[parts[1]] = int(parts[0])
    return ids


def kt_files():
    for top in ("content", "api"):
        for dp, dns, fns in os.walk(os.path.join(ROOT, top)):
            dns[:] = [d for d in dns if d not in ("build", "test", "integration")]
            for fn in fns:
                if fn.endswith(".kt"):
                    yield os.path.join(dp, fn)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.path.join(ROOT, ".data", "cache", "vanilla"))
    a = ap.parse_args()
    width = widths(a.cache)
    ids = sym_ids()
    allow = set()
    if os.path.exists(ALLOW):
        for line in open(ALLOW, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                allow.add(tuple(line.split("\t")[:2]))
    texts = {p: open(p, encoding="utf-8", errors="replace").read() for p in kt_files()}
    refs = {}
    for text in texts.values():
        for obj, body in OBJ_RX.findall(text):
            for prop, name in FIND_RX.findall(body):
                refs[f"{obj}.{prop}"] = name
    writes = hits = unresolved = 0
    for path, text in sorted(texts.items()):
        consts = dict(CONST_RX.findall(text))
        rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
        for rx in WRITE_RXS:
            for m in rx.finditer(text):
                ref = f"{m.group(1)}.{m.group(2)}"
                raw = m.group(3)
                value = int(raw) if raw.lstrip("-").isdigit() else (int(consts[raw]) if raw in consts else None)
                name = refs.get(ref)
                if value is None or name is None:
                    continue
                vid = ids.get(name)
                bits = width.get(vid) if vid is not None else None
                if bits is None:
                    unresolved += 1
                    continue
                writes += 1
                if 0 <= value <= (1 << bits) - 1:
                    continue
                line = text.count("\n", 0, m.start()) + 1
                key = (f"{rel}:{line}", name)
                tag = "allowed" if (rel, name) in allow or key in allow else "OVERFLOW"
                if tag == "OVERFLOW":
                    hits += 1
                print(f"  {tag} {rel}:{line}: {ref} ({name}, {bits} bit, max {(1 << bits) - 1}) = {raw} ({value})")
    print(f"varbit-width: {len(refs)} varbit refs, {writes} constant writes checked, {hits} overflow(s), "
          f"{unresolved} unresolved (no sym id / cache width)")
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main())
