"""Boss elemental weakness: the Wiki infobox snapshot vs the cache enricher (rsmod-backlog#1477).

Every infobox in tools/bosses/wiki_snapshot/ that names an elemental weakness (type and percent,
per version) must match api/cache-enricher npcs.toml for each npc id the version lists:
`elemental_weakness_type` and `elemental_weakness_percent` in that npc's [[config]]. A boss added
with a weakness on its Wiki page and none in the enricher fails, so magic of that element can't
quietly miss its bonus.

Usage: python tools/bosses/weakness_check.py [repo root]   (exit 1 on a mismatch)
"""
import glob
import os
import re
import sys
import tomllib

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..", ".."))
SNAP = os.path.join(ROOT, "tools", "bosses", "wiki_snapshot")
TOML = os.path.join(ROOT, "api", "cache-enricher", "src", "main", "resources", "org", "rsmod", "api", "cache", "enricher", "npc", "npcs.toml")
NPC_SYM = os.path.join(ROOT, ".data", "symbols", "npc.sym")


def fields(text):
    """{key: value} of an infobox's |key = value lines."""
    return {k.strip().lower(): v.strip() for k, v in re.findall(r"^\|([^=\n]+?)[ \t]*=[ \t]*(.*)$", text, re.M)}


def weaknesses(box):
    """[(ids, type, percent)] per version: versioned keys (type1, id1...) or the plain ones."""
    out = []
    suffixes = sorted({m.group(1) for k in box for m in [re.match(r"elementalweaknesstype(\d*)$", k)] if m})
    for s in suffixes:
        kind = box.get("elementalweaknesstype" + s, "")
        pct = box.get("elementalweaknesspercent" + s, box.get("elementalweaknesspercent", ""))
        if not kind or kind.lower() == "none" or not pct.strip().isdigit():
            continue
        if s:
            ids = box.get("id" + s, "")
        else:
            ids = ",".join(v for k, v in box.items() if re.fullmatch(r"id\d*", k))
        id_list = sorted({int(i) for i in re.findall(r"\d+", ids)})
        out.append((id_list, kind.strip().title(), int(pct)))
    return out


def main():
    sym = {}
    for line in open(NPC_SYM, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2 and p[0].isdigit():
            sym[int(p[0])] = p[1]
    configs = {}
    for entry in tomllib.load(open(TOML, "rb")).get("config", []):
        if "npc" in entry:
            configs.setdefault(entry["npc"], {}).update(entry)
    problems, checked = [], 0
    for path in sorted(glob.glob(os.path.join(SNAP, "*.infobox"))):
        page = os.path.splitext(os.path.basename(path))[0]
        for ids, kind, pct in weaknesses(fields(open(path, encoding="utf-8").read())):
            for npc_id in ids:
                name = sym.get(npc_id)
                if name is None:
                    continue  # an id this cache doesn't have
                checked += 1
                got = configs.get(name, {})
                have = (str(got.get("elemental_weakness_type", "")).title(), got.get("elemental_weakness_percent"))
                if have != (kind, pct):
                    problems.append(f"{page}: {name} ({npc_id}) Wiki {kind} {pct}%, enricher {have[0] or '-'} {have[1] if have[1] is not None else '-'}")
    print(f"boss weakness check: {'ok' if not problems else 'FAIL'} npcs={checked} mismatches={len(problems)}")
    for p in problems:
        print("  " + p)
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
