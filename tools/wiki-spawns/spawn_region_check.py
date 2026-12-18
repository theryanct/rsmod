"""Flag world spawns whose OSRS Wiki pin does not belong to the map square it lands on.

Args: pages.json [--allow allowlist.txt] [--table out_regions.tsv] spawns.toml [spawns.toml ...]

pages.json comes from `fetch_wiki_spawns.py pages.json LocLine` (the same dump the LocLine
generator reads). Every LocLine pin is indexed by tile; a [[spawn]] whose coords match a pin is
(or, when the Wiki pins moved since the
import, the pins within NEAR tiles) is checked against the square's region table, built from all pins on that 64x64 square:

- relocated map: the pin is on a Wiki map that draws a far-away area at made-up coordinates
  (RELOCATED_MAPS, e.g. mapID 25 draws the Waterbirth sub-levels and the Dagannoth Kings lair over
  the Goblin Cave, Clock Tower Dungeon, Ardougne Sewers, Witchaven Dungeon...). Instance maps
  (mapID >= 10000) are reported the same way.
- region mismatch: the square is owned (most pins) by a location on another Wiki map, and the
  pin's own location text shares no place word with any location on that square from that map.

`--table` writes the region-name table (square -> owning location, map ids, pin counts).
Exit 1 when a flagged spawn is not in the allowlist (lines `npc coords`, `#` comments).
The generators import `relocated_pin` from here so new imports skip these pins.
"""
import json, os, re, sys
from collections import Counter, defaultdict

# Wiki maps that draw some of their areas away from the real tiles. Each entry lists the boxes
# (x0, z0, x1, z1, plane) where the map's pins ARE real; anything else on that map is relocated.
RELOCATED_MAPS = {
    # Waterbirth Island Dungeon: only the entrance hall / southern path (level 1) is drawn at real
    # tiles. The sub-levels (real: ~1790-1990, 4350-4420, planes 0-3) and the Dagannoth Kings lair
    # (real: 2900,4449) are drawn at x 2560-2750, z 9600-10050 over the Goblin Cave and Ardougne's
    # dungeons, which is how dagannoths ended up in the Dwarf Cannon goblin cave.
    25: [(2420, 10100, 2560, 10180, 0)],
}
# Wiki maps drawn at a fixed offset from their real tiles: pins are translated, not skipped.
# The Warrens (mapID 32): the map's store icons are at 1761,10145 / 1776,10146, its Wiki pins 64 east.
MAP_OFFSETS = {32: (-64, 0)}


# spawn_spread.tsv: npc<TAB>coords<TAB>new coords or DROP<TAB>area<TAB>reason. Both importers apply it
# when they write, so a regen keeps it. "spread within Wiki area, tile chosen by rule": two
# always-visible npcs on one Wiki area pin (a {{Map}} square of radius r, or a bare pin: 2 tiles)
# stacked on its centre; one moves to the nearest free walkable tile to the centre, clear of every
# other npc's footprint and reachable from the centre on foot (Chebyshev distance, ties by x then
# z). SpawnSpreadRuleTest recomputes each move on the real map.
SPREAD_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "spawn_spread.tsv")
_spread = None


def spread_coords(npc, coords):
    """coords after spawn_spread.tsv: the moved tile, None for a dropped spawn, else unchanged."""
    global _spread
    if _spread is None:
        _spread = {}
        for line in open(SPREAD_FILE, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            if len(p) >= 3 and not line.startswith("#"): _spread[(p[0], p[1])] = None if p[2] == "DROP" else p[2]
    return _spread.get((npc, coords), coords)


def translate_pin(map_id, x, z):
    """(x, z) of a pin on `map_id` in real world tiles (MAP_OFFSETS), else unchanged."""
    dx, dz = MAP_OFFSETS.get(map_id, (0, 0)) if map_id is not None else (0, 0)
    return x + dx, z + dz


# Wiki maps whose pins are real tiles of the main world (surface, default and generic dungeons).
INSTANCE_MAP_MIN = 10000
STOP = {"dungeon", "cave", "caves", "island", "area", "the", "and", "of", "level", "levels", "north",
        "south", "east", "west", "upstairs", "downstairs", "basement", "floor", "room", "near",
        "inside", "outside", "entrance", "hall", "path", "sub", "lair", "tunnel", "tunnels"}


def templates(text, name):
    start = 0
    while (i := text.find("{{" + name, start)) >= 0:
        depth, j = 0, i
        while j < len(text):
            if text.startswith("{{", j): depth += 1; j += 2
            elif text.startswith("}}", j):
                depth -= 1; j += 2
                if depth == 0: break
            else: j += 1
        yield text[i + 2 + len(name):j - 2]
        start = j


def clean_location(s):
    prev = None
    while prev != s:
        prev, s = s, re.sub(r"\{\{[^{}]*\}\}", "", s)
    s = re.sub(r"<ref[^>]*/>|<ref[^>]*>.*?</ref>|<!--.*?-->", "", s, flags=re.S)
    s = re.sub(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]", r"\1", s)
    return re.sub(r"[\[\]{}]", "", s).strip()


def place_words(location):
    """Lowercase place words of a location ('[[Goblin Cave]] (Dwarf Cannon)' -> {goblin, dwarf, cannon})."""
    return {w for w in re.findall(r"[a-z']+", location.lower()) if len(w) >= 3 and w not in STOP}


# Wiki mapIDs >= INSTANCE_MAP_MIN are instances (their pins are often template tiles), except these
# ordinary underground maps whose pins are real world tiles. Add ids case by case, checking the
# regenerated toml's diff only adds that map's rows (wiki_npcs_to_toml.py reads this set too).
INSTANCE_MAP_ALLOW = {
    10053,  # Elemental Workshop (fire/air/water/earth elementals, 2711-2738 x 9874-9894).
    10141,  # Smoke Dungeon (fire elementals, real tiles under the Kharidian Desert).
    10001,  # Abandoned Mine (Level 2) (pins sit within 6 tiles of an existing spawn).
    10003,  # Abandoned Mine (Level 4) (pins sit within 6 tiles of an existing spawn).
    10021,  # Barrows (tunnels) (pins sit within 6 tiles of an existing spawn).
    10026,  # Brine Rat Cavern (pins sit within 6 tiles of an existing spawn).
    10041,  # Desert Mining Camp (Underground) (pins sit within 6 tiles of an existing spawn).
    10102,  # Lizardman Temple, beneath Molch (pins sit within 6 tiles of an existing spawn).
    10117,  # The Hollows (pins sit within 6 tiles of an existing spawn).
    10123,  # Ogre Enclave (pins sit within 6 tiles of an existing spawn).
    10125,  # Under Paterdomus (Priest in Peril) (pins sit within 6 tiles of an existing spawn).
    10139,  # Shadow Dungeon (pins sit within 6 tiles of an existing spawn).
    10140,  # Skavid Caves (pins sit within 6 tiles of an existing spawn).
    10147,  # Temple of Ikov (dungeon) (pins sit within 6 tiles of an existing spawn).
    10152,  # Kendal's Lair north of the Mountain Camp (pins sit within 6 tiles of an existing spawn).
    10164,  # End of the Underground Pass (dungeon) (pins sit within 6 tiles of an existing spawn).
    10165,  # Underground Pass (dungeon) (pins sit within 6 tiles of an existing spawn).
    10166,  # Underground Pass (dungeon) (pins sit within 6 tiles of an existing spawn).
    10173,  # Viyeldi caves (pins sit within 6 tiles of an existing spawn).
    10174,  # Shaman Caves (pins sit within 6 tiles of an existing spawn).
    10175,  # Water Ravine Dungeon (pins sit within 6 tiles of an existing spawn).
    10176,  # Waterfall Dungeon (pins sit within 6 tiles of an existing spawn).
    10177,  # Waterfall Dungeon (Flooded during quest) (pins sit within 6 tiles of an existing spawn).
}
# Instance maps left out (2026-12-13 triage of npc_spawns_*skipped.tsv), by why:
#  - quest, cutscene or "during X" maps: 10011 (Dragon Slayer II), 10029 (Cabin Fever), 10042/10043
#    (The Dig Site), 10068/10078/10162 (Song of the Elves), 10087/10090 (King's Ransom), 10092
#    (Icthlarin's Little Helper), 10103 (Recipe for Disaster), 10121 (instanced Karamja), 10149
#    (Temple Trekking), 10151 (Monkey Madness II), 10155 (Waterfall Quest), 10160/10181 (cutscenes),
#    10179 (The Slug Menace npcs);
#  - minigames, dreams and realms: 10019 (Barbarian Assault), 10048/10049 (Dream World), 10062/10063
#    (Fisher Realm), 10064 (Fishing Trawler), 10104 (Mage Training Arena), 10128 (Puro-Puro);
#  - boss maps: 10006 (Abyssal Nexus: the Abyssal Sire), 10030 (Cerberus);
#  - quest-version npcs only: 10004 (Abandoned Mine floor 3: the Haunted Mine possessed pickaxe);
#  - Wiki pins on tiles the real map blocks (WikiInstanceMapSpawnsTest, CI run 49108201730):
#    10079/10080/10081 (Ancient Pyramid mummies), 10089 (Killerwatt plane), 10110 (Mogre Camp);
#  - every pin in a square an area or quest module owns (allowing adds no spawn): 10008, 10071,
#    10073, 10082, 10085, 10133, 10142, 10154, 10156, 10157;
#  - mixed or unsure: 10122 (Observatory Dungeon: chest-triggered spiders), 10161/10163 (Underground
#    Pass: quest knights and Kalrag), 10105 (Hunter maniacal monkeys: the trap mechanic is not built),
#    10018 (Ape Atoll banana plantation cave), 10168 (Ungael laboratory), 10039 (Death Altar ghost),
#    10056 (balloon crash shark), 10074 (H.A.M. store room), 10077, 10086, 10114, 10119, 10135, 10169
#    (no source here that the npc is a permanent world spawn).

# Dungeon maps allowed on 2026-12-13, each citing the Wiki page that keeps it open after its quest.
# "Pins on walkable tiles" is WikiInstanceMapSpawnsTest's check of every spawn they bring.
# wiki_npcs_to_toml.py gives each of these maps its own id rotation, skips ids borrowed from other
# places or quest states, and writes their spawns to their own file (npcs_members_dungeons.toml), so
# adding a map here never changes an id picked on a page's other maps.
INSTANCE_MAP_OWN_FILE = {
    10000,  # Abandoned Mine (Level 1): Wiki 'Abandoned Mine', a permanent mine; 3 of 9 pins within 6 tiles of an existing spawn.
    10007,  # the Abyssal Area: Wiki 'Abyssal Area', fairy ring ALR once Fairytale II is started; pins on walkable tiles.
    10014,  # Ape Atoll Dungeon: Wiki, mobs stay after Monkey Madness II; 10 of 76 pins within 6 tiles of an existing spawn.
    10023,  # Temple of Ikov (dungeon), the Boots of Lightness room: the dungeon (10147) is allowed above; pins on walkable tiles.
    10036,  # Crash Site Cavern: Wiki, 'remains accessible after completing the quest' (gorillas); pins on walkable tiles.
    10045,  # Dorgesh-Kaan South Dungeon: Wiki, entry after Death to the Dorgeshuun; 5 of 49 pins within 6 tiles of an existing spawn.
    10055,  # Enchanted Valley: Wiki, reached by fairy ring BKQ; 2 of 2 pins within 6 tiles of an existing spawn.
    10058,  # Evil Chicken's Lair: Wiki, 'accessible during and after' Freeing Sir Amik Varze; pins on walkable tiles.
    10083,  # Jatizso mine: Wiki, open once The Fremennik Isles is started; 4 of 10 pins within 6 tiles of an existing spawn.
    10084,  # Jiggig: Wiki, the dungeon 'can only be entered during and after' Zogre Flesh Eaters; 6 of 36 pins within 6 tiles of an existing spawn.
    10093,  # Kruk's Dungeon: Wiki, a hunter and maniacal monkey training area after Monkey Madness II; pins on walkable tiles.
    10097,  # Lighthouse: Wiki 'Dagannoth', in the Lighthouse basement after Horror from the Deep; pins on walkable tiles.
    10099,  # Lithkren Vault: Wiki, the adamant and rune dragons after Dragon Slayer II; pins on walkable tiles.
    10106,  # Meiyerditch Laboratories: Wiki, the full laboratory after Sins of the Father; 6 of 21 pins within 6 tiles of an existing spawn.
    10113,  # Mourner Tunnels and Temple of Light: Wiki, slayer-ring access after Mourning's End Part II, shadows stay after it; 4 of 23 pins within 6 tiles of an existing spawn.
    10148,  # Temple of Marimbo Dungeon: Wiki, the monkey zombie areas; 13 of 63 pins within 6 tiles of an existing spawn.
}
INSTANCE_MAP_ALLOW |= INSTANCE_MAP_OWN_FILE


def relocated_pin(map_id, x, z, plane):
    """Reason string when a pin on `map_id` is not at a real tile, else None."""
    if map_id is None: return None
    if map_id >= INSTANCE_MAP_MIN and map_id not in INSTANCE_MAP_ALLOW: return "instance map %d" % map_id
    boxes = RELOCATED_MAPS.get(map_id)
    if boxes is None: return None
    for x0, z0, x1, z1, pl in boxes:
        if x0 <= x <= x1 and z0 <= z <= z1 and pl == plane: return None
    return "relocated wiki map %d" % map_id


def locline_pins(pages):
    """-> list of (title, map_id, location, plane, x, z) over every LocLine pin."""
    out = []
    for title, text in pages.items():
        for body in templates(text, "LocLine"):
            m = re.search(r"\|\s*location\s*=([^\n|]*)", body)
            location = clean_location(m.group(1)) if m else ""
            m = re.search(r"\|\s*mapid\s*=\s*(-?\d+)", body, re.I)
            map_id = int(m.group(1)) if m else None
            m = re.search(r"\|\s*plane\s*=\s*(\d+)", body, re.I)
            plane = int(m.group(1)) if m else 0
            for x, z in re.findall(r"x:\s*(\d+)(?:\.\d+)?\s*,\s*y:\s*(\d+)", body):
                out.append((title, map_id, location, plane, int(x), int(z)))
    return out


def map_key(map_id):
    return 0 if map_id in (None, -1, 0) else map_id


def region_table(pins):
    """-> {(plane, mx, mz): {map_key: Counter(location -> pins)}}"""
    table = defaultdict(lambda: defaultdict(Counter))
    for _, map_id, location, plane, x, z in pins:
        if relocated_pin(map_id, x, z, plane): continue
        table[(plane, x >> 6, z >> 6)][map_key(map_id)][location] += 1
    return table


def mismatch(table, map_id, location, plane, x, z):
    sq = table.get((plane, x >> 6, z >> 6))
    if not sq: return None
    totals = {k: sum(c.values()) for k, c in sq.items()}
    owner = max(totals, key=lambda k: (totals[k], k == 0))
    mine = map_key(map_id)
    if owner == mine or totals[owner] <= totals.get(mine, 0): return None
    words = place_words(location)
    if any(words & place_words(loc) for loc in sq[owner]): return None
    return "region mismatch: square owned by '%s' (map %s)" % (sq[owner].most_common(1)[0][0], owner)


NEAR = 4


def near_keys(plane, x, z):
    return {(plane, (x + dx) >> 6, (z + dz) >> 6) for dx in (-NEAR, NEAR) for dz in (-NEAR, NEAR)}


def spawns(paths):
    for path in paths:
        text = open(path, encoding="utf-8").read()
        for npc, coords in re.findall(r"npc = '([^']+)'\ncoords = '([^']+)'", text):
            yield path, npc, coords


def main(argv):
    allow_path = table_path = None
    args = []
    it = iter(argv)
    for a in it:
        if a == "--allow": allow_path = next(it)
        elif a == "--table": table_path = next(it)
        else: args.append(a)
    pages = json.load(open(args[0], encoding="utf-8"))
    allow = set()
    if allow_path and os.path.exists(allow_path):
        for line in open(allow_path, encoding="utf-8"):
            line = line.split("#")[0].strip()
            if line: allow.add(tuple(line.split()[:2]))
    pins = locline_pins(pages)
    table = region_table(pins)
    if table_path:
        with open(table_path, "w", encoding="utf-8", newline="\n") as f:
            f.write("square\tregion\tmapid\tpins\tother\n")
            for (pl, mx, mz), sq in sorted(table.items()):
                totals = {k: sum(c.values()) for k, c in sq.items()}
                owner = max(totals, key=lambda k: (totals[k], k == 0))
                other = "; ".join("%s:%s" % (k, c.most_common(1)[0][0]) for k, c in sq.items() if k != owner)
                f.write("%d_%d_%d\t%s\t%s\t%d\t%s\n" % (pl, mx, mz, sq[owner].most_common(1)[0][0], owner,
                                                    totals[owner], other))
    by_tile = defaultdict(list)
    for title, map_id, location, plane, x, z in pins:
        by_tile["%d_%d_%d_%d_%d" % (plane, x >> 6, z >> 6, x & 63, z & 63)].append((title, map_id, location, plane, x, z))
    by_square = defaultdict(list)
    for pin in pins:
        by_square[(pin[3], pin[4] >> 6, pin[5] >> 6)].append(pin)
    flagged = allowed = checked = 0
    for path, npc, coords in spawns(args[1:]):
        src = by_tile.get(coords)
        exact = bool(src)
        if not src:
            # Wiki pins drift between dumps: a spawn with no exact pin is flagged only when every
            # real-world pin within NEAR tiles is on a relocated map (instance pins never spawned).
            pl, mx, mz, lx, lz = map(int, coords.split("_"))
            x, z = mx * 64 + lx, mz * 64 + lz
            src = [p for k in near_keys(pl, x, z) for p in by_square.get(k, ())
                   if abs(p[4] - x) <= NEAR and abs(p[5] - z) <= NEAR
                   and (p[1] is None or p[1] < INSTANCE_MAP_MIN)]
            if not src: continue
        checked += 1
        reasons = []
        for title, map_id, location, plane, x, z in src:
            r = relocated_pin(map_id, x, z, plane)
            if r is None and exact: r = mismatch(table, map_id, location, plane, x, z)
            if r: reasons.append("%s [%s @ %s]" % (r, title, location))
        # A tile also pinned by a pin that passes is fine (another page put an npc there for real).
        if not reasons or len(reasons) < len(src): continue
        if (npc, coords) in allow: allowed += 1; continue
        flagged += 1
        print("%s\t%s\t%s\t%s" % (os.path.basename(path), npc, coords, reasons[0]))
    print("spawn_region_check: checked %d, flagged %d, allowlisted %d" % (checked, flagged, allowed),
          file=sys.stderr)
    return 1 if flagged else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
