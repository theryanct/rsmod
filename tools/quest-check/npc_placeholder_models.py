#!/usr/bin/env python3
"""Spawned npcs must be visible: no npc stands in the world on the empty placeholder model (cache only).

OSRS builds some npcs as invisible stand-ins: their only body model is the empty placeholder
(model 25362), and a multinpc base on it shows a real child only while a varbit/varp says so. A
spawn of such an npc with no multinpc child that has a real model can never be seen: the player
cannot click what the quest asks for (2026-12-06: vm_archaeologist1-6_npc_dummy; b138 Chancy / Da
Vinci). A multinpc base whose children include a real model is fine (hidden until revealed).

In scope: every npc spawned by a content/**.toml [[spawn]] block (world spawns, quest spawns) and
every npc quest/diary code spawns at runtime (`Npc(npcTypes[X.y], ...)` / spawnNpc(X.y ...)).
  invisible   own models are all placeholder (or none) and no multinpc child has a real model.
Ratchet: tools/quest-check/npc_placeholder_models_baseline.tsv grandfathers current hits (shrink
only: a new hit fails; a fixed one must be removed from the baseline).

Usage: python3 -I tools/quest-check/npc_placeholder_models.py [--cache DIR] [--symbols DIR] [--write-baseline]
Writes .data/quest-check/npc_placeholder_models.tsv. Exit 1 on a new hit or a stale baseline row.
"""
import argparse
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402
import cache_dump  # noqa: E402

PLACEHOLDER = {25362}
BASELINE = os.path.join(ROOT, "tools", "quest-check", "npc_placeholder_models_baseline.tsv")
OUT = os.path.join(ROOT, ".data", "quest-check", "npc_placeholder_models.tsv")
RUNTIME_RX = re.compile(r"(?:Npc\(\s*npcTypes\[|spawnNpc\(\s*)(?:\w+\.)?(\w+)")
FIND_RX = re.compile(r'\bval\s+(\w+)\s*(?::\s*\w+\s*)?=\s*find\("([a-z0-9_]+)"')


def read_sym(path):
    out = {}
    for line in open(path, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) == 2 and p[0].isdigit():
            out[int(p[0])] = p[1]
    return out


def scope():
    """npc sym -> where (first toml spawn file or kt runtime spawn)."""
    where = {}
    for dp, dns, fns in os.walk(os.path.join(ROOT, "content")):
        dns[:] = [d for d in dns if d not in ("build", "integration", "test")]
        for f in fns:
            p = os.path.join(dp, f)
            rel = os.path.relpath(p, ROOT).replace(os.sep, "/")
            if f.endswith(".toml"):
                t = open(p, encoding="utf-8").read()
                if "[[spawn]]" in t:
                    for n in re.findall(r"^npc\s*=\s*'([^']+)'", t, re.M):
                        where.setdefault(n, rel)
            elif f.endswith(".kt"):
                t = open(p, encoding="utf-8").read()
                refs = dict(FIND_RX.findall(t))
                for m in RUNTIME_RX.finditer(t):
                    n = refs.get(m.group(1))
                    if n:
                        where.setdefault(n, f"{rel}:{t.count(chr(10), 0, m.start()) + 1} (runtime)")
    return where


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.path.join(ROOT, ".data", "cache", "vanilla"))
    ap.add_argument("--symbols", default=os.path.join(ROOT, ".data", "symbols"))
    ap.add_argument("--write-baseline", action="store_true")
    a = ap.parse_args()

    names = read_sym(os.path.join(a.symbols, "npc.sym"))
    ids = {v: k for k, v in names.items()}
    c = Cache(a.cache)
    models, multi = {}, {}
    for nid, d in c.group_files(cache_dump.CONFIG, cache_dump.NPC_GROUP).items():
        info = {}
        try:
            cache_dump.decode_npc(d, info)
        except Exception as e:
            print(f"npc {nid}: {e}", file=sys.stderr)
            continue
        models[nid] = info["models"]
        multi[nid] = [k for k in info["multi"] if k not in (-1, 65535)]

    def real(nid):
        m = models.get(nid, [])
        return any(x not in PLACEHOLDER for x in m)

    hits = {}
    where = scope()
    for n, w in sorted(where.items()):
        nid = ids.get(n)
        if nid is None or nid not in models:
            continue
        if real(nid) or any(real(k) for k in multi[nid]):
            continue
        hits[n] = (models[nid], [names.get(k, str(k)) for k in multi[nid]], w)

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("npc\tmodels\tmultinpc\tspawned_at\n")
        for n, (m, k, w) in hits.items():
            f.write(f"{n}\t{m}\t{','.join(k)}\t{w}\n")
    if a.write_baseline:
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as f:
            f.write("# npc\tspawned_at (shrink-only; tools/quest-check/npc_placeholder_models.py)\n")
            for n, (_, _, w) in hits.items():
                f.write(f"{n}\t{w}\n")
    base = set()
    if os.path.exists(BASELINE):
        for line in open(BASELINE, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                base.add(line.split("\t")[0].strip())
    new = sorted(set(hits) - base)
    gone = sorted(base - set(hits))
    for n in new:
        m, k, w = hits[n]
        print(f"  NEW {n}: invisible (models={m}, multinpc={k or '-'}) spawned at {w}")
    for n in gone:
        print(f"  FIXED {n}: visible or no longer spawned; remove it from {os.path.relpath(BASELINE, ROOT)}")
    print(f"npc-placeholder-models: scope={len(where)} invisible={len(hits)} baseline={len(base)} "
          f"new={len(new)} fixed_not_removed={len(gone)}")
    return 1 if (new or gone) else 0


if __name__ == "__main__":
    sys.exit(main())
