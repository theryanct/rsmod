"""OSRS Wiki infobox_monster -> api/combat npc_attacks.tsv (ranged and magic npcs).

Args: out.tsv log.tsv   (fetches the bucket itself; needs network)

Only npcs whose Wiki attack styles are all ranged or all magic are included (mixed melee/magic
npcs keep their melee attack). A typed melee ("Ranged melee", "Magical melee") listed beside its
plain style ("Ranged", "Magic") is that attacker's up-close hit of the same type, so it is left out
(Drake, Guardian Drake, Bloodthirsty Drake: rsmod-backlog#1631); a typed melee alone (dust devils,
bloodveld) is still melee. Max hit is the first numeric max hit; speed is the Wiki attack speed in
ticks (default 4).

Output (tab separated):  attack <npc internal name> <ranged|magic> <max hit> <speed>
"""
import json, os, re, sys, time, urllib.parse, urllib.request

API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}
SYM_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".data", "symbols", "npc.sym")

MELEE = re.compile(r"melee|stab|slash|crush", re.I)
TYPED_MELEE = re.compile(r"^(ranged|magic)(al)? melee$", re.I)


def drop_typed_melee(styles):
    """Leave out a typed melee style whose plain style is also listed (see the module doc)."""
    plain = {s.strip().lower() for s in styles}
    return [s for s in styles if not ((m := TYPED_MELEE.match(s.strip())) and m.group(1).lower() in plain)]


def style_of(styles):
    """'ranged' or 'magic' for an all-ranged or all-magic attacker, 'skip' for both, None for melee."""
    styles = drop_typed_melee(styles)
    text = " ".join(styles)
    if not styles or MELEE.search(text):
        return None
    ranged, magic = re.search(r"ranged", text, re.I), re.search(r"magic", text, re.I)
    if bool(ranged) == bool(magic):
        return "skip"
    return "ranged" if ranged else "magic"


def fetch():
    rows, offset = [], 0
    while True:
        q = (f"bucket('infobox_monster').select('page_name','id','attack_style','max_hit','attack_speed')"
             f".limit(500).offset({offset}).run()")
        url = API + "?" + urllib.parse.urlencode({"action": "bucket", "format": "json", "query": q})
        batch = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60)).get("bucket", [])
        rows += batch
        if len(batch) < 500:
            return rows
        offset += 500
        time.sleep(0.5)


def main(argv):
    out_path, log_path = argv[1], argv[2]
    rows = fetch()
    sym = {}
    for line in open(SYM_PATH, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) == 2 and p[0].isdigit():
            sym[int(p[0])] = p[1]

    out, log = {}, []
    for row in rows:
        styles = [s for s in (row.get("attack_style") or []) if isinstance(s, str)]
        style = style_of(styles)
        if style is None:
            continue
        if style == "skip":
            log.append(f"skip\t{row.get('page_name')}\t{' '.join(drop_typed_melee(styles))}")
            continue
        max_hit = next((int(m) for h in (row.get("max_hit") or []) for m in re.findall(r"\d+", str(h))), None)
        if max_hit is None:
            log.append(f"nomax\t{row.get('page_name')}\t{row.get('max_hit')}")
            continue
        speed = row.get("attack_speed")
        speed = int(speed) if str(speed).isdigit() else 4
        for raw in row.get("id") or []:
            if str(raw).isdigit() and int(raw) in sym:
                out.setdefault(sym[int(raw)], (style, max_hit, speed))

    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Generated from OSRS Wiki infobox_monster by tools/combat/npc_attacks_to_tsv.py\n")
        f.write("# attack <npc> <ranged|magic> <max hit> <speed ticks>\n")
        for name, (style, max_hit, speed) in sorted(out.items()):
            f.write(f"attack\t{name}\t{style}\t{max_hit}\t{speed}\n")
    open(log_path, "w", encoding="utf-8", newline="\n").write("\n".join(log) + "\n")
    print("npcs", len(out), "log", len(log), "rows", len(rows))


if __name__ == "__main__":
    main(sys.argv)
