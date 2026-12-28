"""OSRS Wiki `aggressive = Yes` monsters -> world-spawns aggressive_npcs.tsv (runtime hunt modes).

Args: monsters.json npc.sym out.tsv [content_dir]

monsters.json comes from `fetch_wiki_spawns.py monsters.json "Infobox Monster"`.

The cache from OpenRS2 is the client cache: npc hunt mode / hunt range are server-only opcodes,
so every npc loads with huntMode = null and never hunts players. Each Infobox Monster version
whose `aggressive` field is Yes gets a row: `npc  style  page`, style `melee` or `ranged`
(ranged/magic-only attackers keep their distance). WikiAggression applies the rows at startup as
NpcHuntRules overrides (constant_melee / constant_ranged hunt modes: they skip players over 2x
the npc's combat level outside the Wilderness and keep hunting after a fight).

Ids whose names match SPECIAL_ID (quest, tutorial, instance copies, ...) are skipped, except one
that the world spawns (an `npc = '...'` line in content/**/src/main/resources/**/npcs*.toml) and
that the Wiki calls aggressive without a condition (rsmod-backlog#1360: the Sand Snake,
`hosidiusquest_snake`). Only plain numeric ids count: `hist308` / `override7852` are other npcs'
ids from the past or from another page (Mr Hyde's hist ids made the emblem trader aggressive).
"""
import json, pathlib, re, sys

SPECIAL_ID = re.compile(r"tut|quest|qip_|cutscene|_in_|instance|dummy|_cs_|_cs$|deadman|leagues|_dt_|pvpa|br_|poh_|nzone")
YES = re.compile(r"^\s*(yes|true)\b", re.I)
UNCONDITIONAL = re.compile(r"^\s*(yes|true)\s*$", re.I)
PLAIN_ID = re.compile(r"(?<![A-Za-z\d])\d+")
NPC_LINE = re.compile(r"""^\s*npc\s*=\s*['"]([^'"]+)['"]""", re.M)


def world_spawns(content):
    """Npc names spawned by the world: every npcs*.toml under a src/main/resources folder."""
    names = set()
    for f in pathlib.Path(content).rglob("npcs*.toml"):
        if "/src/main/resources/" in f.as_posix():
            names.update(NPC_LINE.findall(f.read_text(encoding="utf-8")))
    return names


def keep(name, aggressive, spawned):
    """A special id is kept only as an unconditionally aggressive world spawn."""
    return not SPECIAL_ID.search(name) or (name in spawned and bool(UNCONDITIONAL.match(aggressive)))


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


def strip(s):
    prev = None
    while prev != s:
        prev, s = s, re.sub(r"\{\{[^{}]*\}\}", "", s)
    return re.sub(r"<!--.*?-->|<ref[^>]*/>|<ref[^>]*>.*?</ref>", "", s, flags=re.S)


def fields(body):
    return {k.strip().lower(): v.strip() for k, v in re.findall(r"\|\s*([A-Za-z_ ]+?\d*)\s*=\s*([^|\n]*)", body)}


def style_of(text):
    # A typed melee ("Ranged melee") listed beside its plain style ("Ranged") is that attacker's up-close hit of the
    # same type, so it is left out (Drake: rsmod-backlog#1631, as tools/combat/npc_attacks_to_tsv.py).
    styles = [re.sub(r"[\[\]]", "", p).strip().lower() for p in text.split(",")]
    plain = set(styles)
    kept = [p for p in styles if not ((m := re.match(r"^(ranged|magic)(al)? melee$", p)) and m.group(1) in plain)]
    s = " ".join(kept)
    melee = re.search(r"melee|stab|slash|crush", s)
    return "melee" if melee or not re.search(r"ranged|magic|range", s) else "ranged"


def main(argv):
    pages = json.load(open(argv[0], encoding="utf-8"))
    sym = {}
    for line in open(argv[1], encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2 and p[0].isdigit(): sym[int(p[0])] = p[1]
    spawned = world_spawns(argv[3] if len(argv) > 3 else "content")
    if not spawned:
        sys.exit("no world spawns found: run from the repo root, or pass content_dir")
    rows, seen = [], set()
    for title, text in sorted(pages.items()):
        for body in templates(text, "Infobox Monster"):
            f = fields(strip(body))
            idxs = sorted({int(m) for k in f for m in re.findall(r"^(?:id|version|aggressive)(\d+)$", k)}) or [0]
            for n in idxs:
                s = str(n) if n else ""
                aggressive = f.get("aggressive" + s, f.get("aggressive", ""))
                if not YES.match(aggressive): continue
                style = style_of(f.get("attack style" + s, f.get("attack style", "")))
                for npc_id in (int(x) for x in PLAIN_ID.findall(f.get("id" + s, f.get("id", "")) or "")):
                    name = sym.get(npc_id)
                    if not name or not keep(name, aggressive, spawned) or name in seen: continue
                    seen.add(name)
                    rows.append((name, style, title))
    with open(argv[2], "w", encoding="utf-8", newline="\n") as out:
        out.write("# OSRS Wiki aggressive monsters (Infobox Monster `aggressive = Yes`), generated by\n")
        out.write("# tools/wiki-spawns/wiki_aggression.py. Applied at startup by WikiAggression as runtime\n")
        out.write("# hunt modes (melee -> constant_melee, ranged -> constant_ranged). Columns: npc, style, page.\n")
        for row in sorted(rows):
            out.write("\t".join(row) + "\n")
    print("aggressive npc types", len(rows), file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1:])
