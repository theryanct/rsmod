#!/usr/bin/env python3
"""Flag imported world ground-item spawns that duplicate a quest's own way of handing out an item.

The world spawn import (content/areas/misc/world-spawns/.../objs.toml, from OSRS Wiki
ItemSpawnLine data) also placed quest items the quests give through a loc op, which shows two
"Take" options where only the quest's one progresses the quest (Ryan, 2026-11-29: Gilob's remains
in Dwarf Cannon). Rules, each world spawn is a hit when:

  quest-item  its obj is referenced by quest code (`find("...")` in an ObjReferences object under
              content/quests) and is not Grand Exchange tradeable (cache obj op 65). Genuine Wiki
              spawns a quest relies on (no quest code path gives the item) go in the allowlist.
  loc-twin    within 2 tiles (same level) of a map loc referenced by quest code (the loc itself or
              a multiloc child) with a "Take" op whose name matches the obj's name.
  quest-dupe  the same obj is spawned within 2 tiles by content/quests objs.toml (the quest module
              owns that spawn).

quest-item and loc-twin need the cache (<data>/cache/vanilla + <data>/symbols; <data> is --data,
else $RSMOD_DATA, else <repo_root>/.data); without it the run fails, unless --no-cache asks for
quest-dupe only. Allowlist: tools/quest-check/ground_spawn_quest_items_allow.tsv
  obj<TAB>reason            (allows every spawn of the obj), or
  obj<TAB>coords<TAB>reason (one spawn, coords as in the toml).

Usage: python -I tools/quest-check/ground_spawn_quest_items.py [--no-cache] [--data DIR] [repo_root]
Exit 1 when there are hits (each printed as rule, obj, coords, detail) or the cache is missing, else 0.
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
args = sys.argv[1:]
NO_CACHE = "--no-cache" in args  # explicit: run quest-dupe only (fixtures); never a silent skip
args = [a for a in args if a != "--no-cache"]
data_dir = None
if args[:1] == ["--data"]:
    data_dir = args[1]
    args = args[2:]
ROOT = os.path.abspath(args[0] if args else os.path.join(HERE, "..", ".."))
if data_dir is None:
    data_dir = os.environ.get("RSMOD_DATA") or os.path.join(ROOT, ".data")

WORLD = os.path.join(ROOT, "content/areas/misc/world-spawns/src/main/resources/org/rsmod/content/areas/misc/worldspawns/objs.toml")
QUEST_SPAWNS = os.path.join(ROOT, "content/quests/src/main/resources/org/rsmod/content/quests/objs.toml")
QUEST_SRC = os.path.join(ROOT, "content/quests/src/main/kotlin")
ALLOW = os.path.join(HERE, "ground_spawn_quest_items_allow.tsv")
RADIUS = 2


def spawns(path):
    out = []
    block = {}
    for line in open(path, encoding="utf-8").read().split("\n") + ["[[spawn]]"]:
        line = line.strip()
        if line == "[[spawn]]":
            if "obj" in block and "coords" in block:
                lv, mx, mz, lx, lz = map(int, block["coords"].split("_"))
                out.append((block["obj"], mx * 64 + lx, mz * 64 + lz, lv, block["coords"]))
            block = {}
            continue
        m = re.match(r"(\w+)\s*=\s*'([^']*)'", line)
        if m:
            block[m.group(1)] = m.group(2)
    return out


def quest_refs(kind):
    names = set()
    rx = re.compile(r"object\s+\w+\s*:\s*%sReferences\(\)\s*\{(.*?)\n\}" % kind, re.S)
    for d, _, files in os.walk(QUEST_SRC):
        for f in files:
            if f.endswith(".kt"):
                text = open(os.path.join(d, f), encoding="utf-8").read()
                for m in rx.finditer(text):
                    names.update(re.findall(r'find\("([^"]+)"', m.group(1)))
    return names


def load_allow():
    whole, single = {}, {}
    if os.path.exists(ALLOW):
        for line in open(ALLOW, encoding="utf-8"):
            if not line.strip() or line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) >= 3 and re.fullmatch(r"\d+_\d+_\d+_\d+_\d+", cols[1]):
                single[(cols[0], cols[1])] = cols[2]
            else:
                whole[cols[0]] = cols[1] if len(cols) > 1 else ""
    return whole, single


def norm(name):
    return re.sub(r"[^a-z ]", "", re.sub(r"<[^>]*>", "", name or "").lower()).strip()


class CacheData:
    """Obj/loc names + ops from the config archive and map locs, via tools/cache-check/opwalk."""

    def __init__(self, data):
        sys.path.insert(0, os.path.join(HERE, "..", "cache-check"))
        import opwalk

        self.w = opwalk
        self.cache = opwalk.Cache(os.path.join(data, "cache", "vanilla"))
        self.obj_ids = {n: i for i, n in self.syms(data, "obj").items()}
        self.loc_names = self.syms(data, "loc")
        self.objs = self.configs("obj")
        self.locs = self.configs("loc")
        self.map_files = self.cache.index(5)
        self.squares = {}

    @staticmethod
    def syms(data, kind):
        out = {}
        for line in open(os.path.join(data, "symbols", kind + ".sym"), encoding="utf-8"):
            cols = line.rstrip("\n").split("\t")
            if len(cols) >= 2 and cols[0].isdigit():
                out[int(cols[0])] = cols[1]
        return out

    def configs(self, kind):
        w = self.w
        gid = w.GROUPS[kind]
        records = self.cache.group_files(2, gid, self.cache.index(2)[gid])
        out = {}
        for fid, data in records.items():
            b = w.Buf(data)
            info = {"ops": [], "trade": False, "multi": []}
            try:
                while True:
                    op = b.u8()
                    if op == 0:
                        break
                    if op == 2:
                        info["name"] = b.string().decode("latin1")
                    elif kind == "loc" and 30 <= op < 35:
                        info["ops"].append(b.string().decode("latin1"))
                    elif kind == "loc" and op in (77, 92, 97, 98):
                        b.u16(); b.u16()
                        if op == 92: b.u16()
                        if op == 98: b.u24()
                        read = b.u16 if op in (77, 92) else b.u24
                        info["multi"] = [read() for _ in range(b.u8() + 1)]
                    else:
                        if kind == "obj" and op == 65:
                            info["trade"] = True
                        w.WALKERS[kind](op, b)
            except Exception:  # noqa: BLE001 - a bad record only loses that record's fields
                pass
            out[fid] = info
        return out

    def obj(self, name):
        return self.objs.get(self.obj_ids.get(name, -1), {})

    def locs_near(self, x, z, level):
        found = []
        for mx in {(x - RADIUS) >> 6, (x + RADIUS) >> 6}:
            for mz in {(z - RADIUS) >> 6, (z + RADIUS) >> 6}:
                for lid, lx, lz, lv in self.square(mx, mz):
                    if lv == level and abs(lx - x) <= RADIUS and abs(lz - z) <= RADIUS:
                        found.append((lid, lx, lz))
        return found

    def square(self, mx, mz):
        key = (mx, mz)
        if key in self.squares:
            return self.squares[key]
        gid = (mx << 8) | mz
        out = []
        ids = self.map_files.get(gid)
        if ids and 1 in ids:
            files = self.cache.group_files(5, gid, ids)
            links = self.bridges(files.get(0)) if 0 in files else set()
            b = self.w.Buf(files[1])
            lid = -1
            while True:
                off = self.bigsmart(b)
                if off == 0:
                    break
                lid += off
                pos = 0
                while True:
                    po = b.smart_u16()
                    if po == 0:
                        break
                    pos += po - 1
                    lz, lx, lv = pos & 63, (pos >> 6) & 63, pos >> 12
                    b.u8()
                    if (lx, lz) in links and lv > 0:
                        lv -= 1
                    out.append((lid, mx * 64 + lx, mz * 64 + lz, lv))
        self.squares[key] = out
        return out

    @staticmethod
    def bigsmart(b):
        total, v = 0, b.smart_u16()
        while v == 32767:
            total += 32767
            v = b.smart_u16()
        return total + v

    def bridges(self, terrain):
        """Tiles whose level-1 settings flag a bridge (their locs render one level down)."""
        # Byte-indexed (Buf.u16 per opcode was 13.8 M method calls, ~15 s a run); same reads in the same
        # order, and a read past the end stops the parse exactly as Buf's struct/IndexError did.
        links = set()
        d, i = terrain, 0
        try:
            for lv in range(4):
                for x in range(64):
                    for z in range(64):
                        while True:
                            op = (d[i] << 8) | d[i + 1]
                            i += 2
                            if op == 0:
                                break
                            if op == 1:
                                d[i]
                                i += 1
                                break
                            if op <= 49:
                                d[i + 1]
                                i += 2
                            elif op <= 81 and lv == 1 and ((op - 49) & 2):
                                links.add((x, z))
        except Exception:  # noqa: BLE001  (as before: any bad terrain only loses its bridges)
            pass
        return links


def main():
    world = spawns(WORLD)
    quest_spawns = spawns(QUEST_SPAWNS) if os.path.exists(QUEST_SPAWNS) else []
    allow_obj, allow_one = load_allow()
    q_objs, q_locs = quest_refs("Obj"), quest_refs("Loc")
    hits = []

    for obj, x, z, lv, coords in world:
        for qobj, qx, qz, qlv, qc in quest_spawns:
            if qobj == obj and qlv == lv and abs(qx - x) <= RADIUS and abs(qz - z) <= RADIUS:
                hits.append(("quest-dupe", obj, coords, f"content/quests objs.toml spawns it at {qc}"))
                break

    cache, cache_error = None, None
    if not NO_CACHE:
        try:
            cache = CacheData(data_dir)
        except (OSError, KeyError, ValueError, ImportError) as e:
            cache_error = f"cache or symbols unreadable under {data_dir} ({type(e).__name__}: {e})"

    if cache:
        q_loc_ids = {i for i, n in cache.loc_names.items() if n in q_locs}
        for obj, x, z, lv, coords in world:
            info = cache.obj(obj)
            if obj in q_objs and info and not info.get("trade"):
                hits.append(("quest-item", obj, coords, f"quest-referenced, untradeable ({info.get('name')})"))
            oname = norm(info.get("name"))
            if not oname:
                continue
            for lid, lx, lz in cache.locs_near(x, z, lv):
                loc = cache.locs.get(lid, {})
                family = [lid] + [c for c in loc.get("multi", []) if c not in (65535, 0xFFFFFF)]
                twin = next(
                    (
                        c for c in family
                        if (c in q_loc_ids or lid in q_loc_ids)
                        and any(op and op.lower() == "take" for op in cache.locs.get(c, {}).get("ops", []))
                        and similar(oname, norm(cache.locs.get(c, {}).get("name")))
                    ),
                    None,
                )
                if twin is not None:
                    name = cache.loc_names.get(twin, twin)
                    hits.append(("loc-twin", obj, coords, f"quest loc {name} 'Take' at ({lx},{lz},{lv})"))
                    break

    shown = 0
    seen = set()
    for rule, obj, coords, detail in hits:
        if obj in allow_obj or (obj, coords) in allow_one or (rule, obj, coords) in seen:
            continue
        seen.add((rule, obj, coords))
        print(f"{rule}\t{obj}\t{coords}\t{detail}")
        shown += 1
    if cache_error:
        print(f"ground-spawn-quest-items FAIL {cache_error}: quest-item/loc-twin cannot run "
              "(set RSMOD_DATA, or pass --no-cache to run quest-dupe only)")
    rules = "quest-dupe" if NO_CACHE else "quest-dupe,quest-item,loc-twin"
    print(f"ground-spawn-quest-items: {shown} hits ({len(world)} world spawns) rules={rules}"
          + (" CACHE-MISSING" if cache_error else ""))
    return 1 if shown or cache_error else 0


def similar(a, b):
    if not a or not b:
        return False
    stop = {"of", "the", "a"}
    wa, wb = set(a.split()) - stop, set(b.split()) - stop
    return a == b or (wa and wa <= wb) or (wb and wb <= wa)


if __name__ == "__main__":
    sys.exit(main())
